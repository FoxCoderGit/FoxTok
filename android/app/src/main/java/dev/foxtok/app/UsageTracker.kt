package dev.foxtok.app

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import dev.foxtok.bootstrap.EmbeddedEnvironment
import java.time.Instant
import java.time.ZoneOffset
import java.util.concurrent.Executors
import org.json.JSONArray
import org.json.JSONObject

/** Lives only in :foxtok. No account, video, URL, or individual session history. */
object UsageTracker {
    private val main = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val sources = mutableMapOf<IBinder, Long>()
    private val deaths = mutableMapOf<IBinder, IBinder.DeathRecipient>()
    private var lastElapsed = SystemClock.elapsedRealtime()
    private var appContext: Context? = null
    private var scheduled = false
    private var screenRegistered = false
    private var screenAllowed = false

    private fun readScreen(c: Context): Boolean =
        c.getSystemService(PowerManager::class.java).isInteractive &&
            !c.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    private fun trackScreen(c: Context) {
        if (screenRegistered) return
        screenAllowed = readScreen(c)
        androidx.core.content.ContextCompat.registerReceiver(
            c,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    synchronized(this@UsageTracker) {
                        accrue(c)
                        screenAllowed = readScreen(c)
                        queueSend(c)
                    }
                }
            },
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_USER_PRESENT)
            },
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        screenRegistered = true
    }

    private fun permitted(c: Context): Boolean {
        val p = c.getSharedPreferences("foxtok", 0)
        return p.getBoolean("analytics", false) &&
            p.getInt("consentVersion", 1) >= 2 &&
            !p.getBoolean("erasePending", false)
    }

    @Synchronized
    fun foreground(c: Context): Boolean =
        permitted(c) &&
            sources.values.any { SystemClock.elapsedRealtime() - it <= 45000 } &&
            c.getSystemService(PowerManager::class.java).isInteractive &&
            !c.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    @Synchronized
    fun event(c: Context, source: IBinder, active: Boolean) {
        appContext = c.applicationContext?.let { EmbeddedEnvironment.wrap(it) } ?: c
        trackScreen(appContext!!)
        accrue(c)
        if (active && permitted(c)) {
            if (!sources.containsKey(source)) {
                try {
                    val death = IBinder.DeathRecipient { event(c, source, false) }
                    source.linkToDeath(death, 0)
                    deaths[source] = death
                } catch (_: android.os.RemoteException) {
                    return
                }
            }
            sources[source] = SystemClock.elapsedRealtime()
        } else remove(source)
        queueSend(c)
        schedule()
    }

    @Synchronized
    fun reset(c: Context) {
        sources.keys.toList().forEach { remove(it) }
        lastElapsed = SystemClock.elapsedRealtime()
        val p = c.getSharedPreferences("foxtok", 0)
        val edit = p.edit()
        p.all.keys.filter { it.startsWith("usage:") }.forEach { edit.remove(it) }
        check(edit.commit())
    }

    @Synchronized
    fun payload(c: Context): JSONArray {
        accrue(c)
        if (!permitted(c)) return JSONArray()
        val p = c.getSharedPreferences("foxtok", 0)
        return JSONArray().apply {
            p.all.keys
                .filter { it.startsWith("usage:") }
                .sorted()
                .forEach { key ->
                    put(
                        JSONObject()
                            .put("day", key.removePrefix("usage:"))
                            .put("totalMs", p.getLong(key, 0)),
                    )
                }
        }
    }

    private fun accrue(c: Context) {
        val now = SystemClock.elapsedRealtime()
        val previous = lastElapsed
        lastElapsed = now
        if (!permitted(c)) {
            sources.keys.toList().forEach { remove(it) }
            return
        }
        val hasActive = sources.values.any { now - it <= 45000 }
        if (!hasActive || !screenAllowed) return
        val duration = (now - previous).coerceIn(0, 45000)
        val end = System.currentTimeMillis()
        var start = end - duration
        val p = c.getSharedPreferences("foxtok", 0)
        val edit = p.edit()
        while (start < end) {
            val date = Instant.ofEpochMilli(start).atZone(ZoneOffset.UTC).toLocalDate()
            val boundary = date.plusDays(1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
            val stop = minOf(end, boundary)
            val key = "usage:$date"
            edit.putLong(key, (p.getLong(key, 0) + stop - start).coerceAtMost(86400000))
            start = stop
        }
        val firstDay =
            Instant.ofEpochMilli(end).atZone(ZoneOffset.UTC).toLocalDate().minusDays(89).toString()
        p.all.keys
            .filter { it.startsWith("usage:") && it.removePrefix("usage:") < firstDay }
            .forEach { edit.remove(it) }
        check(edit.commit())
    }

    private fun schedule() {
        if (scheduled || sources.isEmpty()) return
        scheduled = true
        main.postDelayed(
            {
                synchronized(this) {
                    scheduled = false
                    val c = appContext ?: return@postDelayed
                    accrue(c)
                    sources
                        .filterValues { SystemClock.elapsedRealtime() - it > 45000 }
                        .keys
                        .toList()
                        .forEach { remove(it) }
                    queueSend(c)
                    schedule()
                }
            },
            30000,
        )
    }

    private fun remove(source: IBinder) {
        sources.remove(source)
        deaths.remove(source)?.let { source.unlinkToDeath(it, 0) }
    }

    private fun queueSend(c: Context) {
        if (!permitted(c)) return
        // Coalesce rapid Activity transitions and never make a network call on Binder/UI threads.
        main.removeCallbacks(send)
        main.postDelayed(send, 750)
    }

    private val send = Runnable {
        val c = appContext ?: return@Runnable
        worker.execute {
            try {
                UpdateClient(c).syncTelemetry()
            } catch (_: Exception) {}
        }
    }
}

/** One ephemeral process token; binder death ends the interval when the host crashes. */
object UsageReporter {
    private val source = Binder()
    private val handler = Handler(Looper.getMainLooper())
    private var active = false
    private var context: Context? = null
    private val heartbeat =
        object : Runnable {
            override fun run() {
                if (!active) return
                report()
                handler.postDelayed(this, 30000)
            }
        }

    fun setForeground(c: Context, value: Boolean) {
        context = c
        active = value
        handler.removeCallbacks(heartbeat)
        report()
        if (active) handler.postDelayed(heartbeat, 30000)
    }

    private fun report() {
        try {
            context
                ?.contentResolver
                ?.call(
                    android.net.Uri.parse("content://${EmbeddedEnvironment.AUTHORITY}"),
                    "usage",
                    null,
                    Bundle().apply {
                        putBinder("source", source)
                        putBoolean("foreground", active)
                    },
                )
        } catch (_: Exception) {}
    }
}
