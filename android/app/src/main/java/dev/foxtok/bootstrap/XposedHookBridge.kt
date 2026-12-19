package dev.foxtok.bootstrap

import de.robv.android.xposed.XC_MethodHook
import de.robv.android.xposed.XposedBridge
import java.lang.reflect.Method
import java.util.concurrent.CopyOnWriteArrayList

/** Owns all runtime hooks so rollback can remove them even after a partial install. */
class XposedHookBridge(private val failed: () -> Unit) : HookBridge, AutoCloseable {
    private val handles = CopyOnWriteArrayList<XC_MethodHook.Unhook>()
    @Volatile private var closed = false

    @Synchronized
    override fun hook(method: Method, interceptor: HookBridge.Interceptor): HookBridge.Handle {
        check(!closed)
        val before =
            interceptor.javaClass
                .getMethod("before", HookBridge.Invocation::class.java)
                .declaringClass != HookBridge.Interceptor::class.java
        val after =
            interceptor.javaClass
                .getMethod("after", HookBridge.Invocation::class.java)
                .declaringClass != HookBridge.Interceptor::class.java
        val callback =
            object : XC_MethodHook() {
                private fun invoke(param: MethodHookParam, before: Boolean) {
                    if (closed) return
                    try {
                        val arguments = param.args.copyOf()
                        var resultSet = false
                        var resultValue: Any? = null
                        val call =
                            object : HookBridge.Invocation {
                                override fun getMethod() = method

                                override fun getReceiver(): Any? = param.thisObject

                                override fun getArguments(): Array<Any?> = arguments

                                override fun getResult(): Any? = param.result

                                override fun getThrowable(): Throwable? = param.throwable

                                override fun returnWith(result: Any?) {
                                    resultSet = true
                                    resultValue = result
                                }
                            }
                        if (before) interceptor.before(call) else interceptor.after(call)
                        // LSPatch forwards the original array to the target. Commit changes
                        // only after a successful interceptor, preserving that array's identity.
                        if (before) arguments.copyInto(param.args)
                        if (resultSet) param.result = resultValue
                    } catch (_: Throwable) {
                        // A bad patch must not turn a valid host call into a crash or leak
                        // arguments.
                        close()
                        failed()
                    }
                }

                override fun beforeHookedMethod(param: MethodHookParam) {
                    if (before) invoke(param, true)
                }

                override fun afterHookedMethod(param: MethodHookParam) {
                    if (after) invoke(param, false)
                }
            }
        val handle = XposedBridge.hookMethod(method, callback)
        if (closed) handle.unhook() else handles.add(handle)
        return HookBridge.Handle {
            handles.remove(handle)
            handle.unhook()
        }
    }

    @Synchronized
    override fun close() {
        closed = true
        handles.forEach { it.unhook() }
        handles.clear()
    }
}
