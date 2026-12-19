@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package dev.foxtok.app

import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal val Eclipse =
    darkColorScheme(
        primary = Color(0xFFA9B7FF),
        onPrimary = Color(0xFF19234B),
        primaryContainer = Color(0xFF283052),
        onPrimaryContainer = Color(0xFFDDE2FF),
        secondary = Color(0xFFBCC4DF),
        onSecondary = Color(0xFF252D43),
        secondaryContainer = Color(0xFF283052),
        onSecondaryContainer = Color(0xFFDDE2FF),
        tertiary = Color(0xFF92D9B8),
        background = Color(0xFF0C0D12),
        onBackground = Color(0xFFECEEF4),
        surface = Color(0xFF15171E),
        onSurface = Color(0xFFECEEF4),
        surfaceVariant = Color(0xFF1E212B),
        onSurfaceVariant = Color(0xFF9299AD),
        surfaceContainerLowest = Color(0xFF0C0D12),
        surfaceContainerLow = Color(0xFF15171E),
        surfaceContainer = Color(0xFF1A1D26),
        surfaceContainerHigh = Color(0xFF1E212B),
        surfaceContainerHighest = Color(0xFF282D3A),
        outline = Color(0xFF626A80),
        outlineVariant = Color(0xFF2A2E3A),
        error = Color(0xFFFFB4AB),
    )

internal enum class Glyph {
    Player,
    Comment,
    Home,
    Settings,
    Download,
    Shield,
    Moon,
    Sun,
    Phone,
    Arrow,
    Search,
    Info,
    Check,
}

private fun vector(g: Glyph): ImageVector =
    ImageVector.Builder(g.name, 24.dp, 24.dp, 24f, 24f)
        .apply {
            path(
                stroke = androidx.compose.ui.graphics.SolidColor(Color.White),
                strokeLineWidth = 1.7f,
                strokeLineCap = androidx.compose.ui.graphics.StrokeCap.Round,
                strokeLineJoin = androidx.compose.ui.graphics.StrokeJoin.Round,
            ) {
                when (g) {
                    Glyph.Home -> {
                        moveTo(3f, 10f)
                        lineTo(12f, 3f)
                        lineTo(21f, 10f)
                        lineTo(21f, 21f)
                        lineTo(15f, 21f)
                        lineTo(15f, 14f)
                        lineTo(9f, 14f)
                        lineTo(9f, 21f)
                        lineTo(3f, 21f)
                        close()
                    }
                    Glyph.Settings -> {
                        moveTo(4f, 6f)
                        lineTo(20f, 6f)
                        moveTo(4f, 12f)
                        lineTo(20f, 12f)
                        moveTo(4f, 18f)
                        lineTo(20f, 18f)
                        moveTo(9f, 3f)
                        lineTo(9f, 9f)
                        moveTo(16f, 9f)
                        lineTo(16f, 15f)
                        moveTo(9f, 15f)
                        lineTo(9f, 21f)
                    }
                    Glyph.Download -> {
                        moveTo(12f, 3f)
                        lineTo(12f, 15f)
                        moveTo(7f, 10f)
                        lineTo(12f, 15f)
                        lineTo(17f, 10f)
                        moveTo(4f, 17f)
                        lineTo(4f, 21f)
                        lineTo(20f, 21f)
                        lineTo(20f, 17f)
                    }
                    Glyph.Shield -> {
                        moveTo(12f, 3f)
                        lineTo(20f, 6f)
                        lineTo(20f, 12f)
                        curveTo(20f, 17f, 12f, 21f, 12f, 21f)
                        curveTo(12f, 21f, 4f, 17f, 4f, 12f)
                        lineTo(4f, 6f)
                        close()
                        moveTo(8f, 12f)
                        lineTo(11f, 15f)
                        lineTo(16f, 9f)
                    }
                    Glyph.Moon -> {
                        moveTo(20f, 14f)
                        curveTo(10f, 18f, 6f, 10f, 10f, 3f)
                        curveTo(1f, 5f, 2f, 19f, 10f, 21f)
                        curveTo(15f, 22f, 19f, 18f, 20f, 14f)
                    }
                    Glyph.Sun -> {
                        moveTo(12f, 7f)
                        curveTo(19f, 7f, 19f, 17f, 12f, 17f)
                        curveTo(5f, 17f, 5f, 7f, 12f, 7f)
                        moveTo(12f, 2f)
                        lineTo(12f, 4f)
                        moveTo(12f, 20f)
                        lineTo(12f, 22f)
                        moveTo(2f, 12f)
                        lineTo(4f, 12f)
                        moveTo(20f, 12f)
                        lineTo(22f, 12f)
                    }
                    Glyph.Comment -> {
                        moveTo(6f, 4f)
                        lineTo(18f, 4f)
                        curveTo(20f, 4f, 21f, 5f, 21f, 7f)
                        lineTo(21f, 14f)
                        curveTo(21f, 16f, 20f, 17f, 18f, 17f)
                        lineTo(11f, 17f)
                        lineTo(6f, 21f)
                        lineTo(6f, 17f)
                        curveTo(4f, 17f, 3f, 16f, 3f, 14f)
                        lineTo(3f, 7f)
                        curveTo(3f, 5f, 4f, 4f, 6f, 4f)
                        moveTo(7f, 9f)
                        lineTo(17f, 9f)
                        moveTo(7f, 12f)
                        lineTo(13f, 12f)
                    }
                    Glyph.Player -> {
                        moveTo(3f, 5f)
                        lineTo(21f, 5f)
                        lineTo(21f, 19f)
                        lineTo(3f, 19f)
                        close()
                        moveTo(10f, 9f)
                        lineTo(15f, 12f)
                        lineTo(10f, 15f)
                        close()
                    }
                    Glyph.Phone -> {
                        moveTo(7f, 2f)
                        lineTo(17f, 2f)
                        lineTo(17f, 22f)
                        lineTo(7f, 22f)
                        close()
                        moveTo(10f, 18f)
                        lineTo(14f, 18f)
                    }
                    Glyph.Arrow -> {
                        moveTo(5f, 12f)
                        lineTo(19f, 12f)
                        moveTo(14f, 7f)
                        lineTo(19f, 12f)
                        lineTo(14f, 17f)
                    }
                    Glyph.Search -> {
                        moveTo(16f, 10f)
                        curveTo(16f, 18f, 4f, 18f, 4f, 10f)
                        curveTo(4f, 2f, 16f, 2f, 16f, 10f)
                        moveTo(15f, 15f)
                        lineTo(21f, 21f)
                    }
                    Glyph.Info -> {
                        moveTo(12f, 3f)
                        curveTo(24f, 3f, 24f, 21f, 12f, 21f)
                        curveTo(0f, 21f, 0f, 3f, 12f, 3f)
                        moveTo(12f, 11f)
                        lineTo(12f, 17f)
                        moveTo(12f, 7f)
                        lineTo(12f, 7.1f)
                    }
                    Glyph.Check -> {
                        moveTo(5f, 12f)
                        lineTo(10f, 17f)
                        lineTo(20f, 6f)
                    }
                }
            }
        }
        .build()

@Composable
internal fun Symbol(
    g: Glyph,
    modifier: Modifier = Modifier,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    Icon(vector(g), null, modifier.size(22.dp), tint = tint)
}

@Composable
internal fun SectionLabel(text: String) {
    Text(
        text,
        fontSize = 10.sp,
        letterSpacing = 1.5.sp,
        color = MaterialTheme.colorScheme.primary,
        fontWeight = FontWeight.SemiBold,
    )
}

@Composable
internal fun SettingToggle(
    title: String,
    description: String,
    glyph: Glyph,
    checked: Boolean,
    enabled: Boolean = true,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(
                value = checked,
                enabled = enabled,
                role = Role.Switch,
                onValueChange = onChange,
            )
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Symbol(glyph)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Switch(
            checked = checked,
            onCheckedChange = null,
            enabled = enabled,
            thumbContent = {
                if (checked)
                    Symbol(Glyph.Check, Modifier.size(14.dp), MaterialTheme.colorScheme.primary)
            },
        )
    }
}

@Composable
internal fun SettingAction(
    title: String,
    value: String,
    glyph: Glyph,
    enabled: Boolean = true,
    onClick: () -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = enabled) { onClick() }
            .padding(vertical = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Symbol(glyph)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Text(
                value,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Symbol(Glyph.Arrow)
    }
}

@Composable
internal fun ThemeSelector(value: String, onSelect: (String) -> Unit) {
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        listOf("eclipse" to "Eclipse", "monet" to "Monet", "amoled" to "AMOLED").forEach {
            (id, title) ->
            FilterChip(
                selected = value == id,
                onClick = { onSelect(id) },
                label = { Text(title, fontSize = 12.sp) },
                leadingIcon = {
                    if (value == id)
                        Symbol(Glyph.Check, Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
                },
            )
        }
    }
}

@Composable
internal fun InfoLine(label: String, value: String) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = 11.dp),
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Text(
            label,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(value, Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
    }
    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
}
