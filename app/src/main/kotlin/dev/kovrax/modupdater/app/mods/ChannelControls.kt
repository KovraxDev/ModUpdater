package dev.kovrax.modupdater.app.mods

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.kovrax.modupdater.app.AppTheme
import dev.kovrax.modupdater.app.Design
import dev.kovrax.modupdater.core.source.Channel

fun Channel.label(): String = when (this) {
    Channel.STABLE -> "Stable"
    Channel.BETA -> "Beta"
}

/** Global Stable | Beta switch for the header. */
@Composable
fun ChannelSwitch(selected: Channel, onSelect: (Channel) -> Unit, enabled: Boolean = true, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(8.dp)
    Row(
        modifier
            .background(MaterialTheme.colorScheme.surfaceContainerHigh, shape)
            .padding(3.dp)
            .alpha(if (enabled) 1f else 0.5f),
    ) {
        Channel.entries.forEach { channel ->
            val on = channel == selected
            val bg by animateColorAsState(
                if (on) MaterialTheme.colorScheme.primary else Color.Transparent,
                animationSpec = Design.motion(),
            )
            Text(
                channel.label(),
                style = MaterialTheme.typography.labelMedium,
                color = if (on) MaterialTheme.colorScheme.onPrimary else AppTheme.colors.textSecondary,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(bg)
                    .clickable(enabled = enabled && !on) { onSelect(channel) }
                    .padding(horizontal = 14.dp, vertical = 5.dp),
            )
        }
    }
}

/**
 * Per-mod channel: hidden until the row is hovered, always shown (accent outline) when the mod
 * is pinned to its own channel. Click opens Follow global / Always Stable / Always Beta.
 */
@Composable
internal fun ChannelChip(row: ModRow, defaultChannel: Channel, rowHovered: Boolean, onChange: (Channel?) -> Unit) {
    var open by remember { mutableStateOf(false) }
    val visible = row.pinned != null || rowHovered || open
    val shape = RoundedCornerShape(6.dp)
    val accent = MaterialTheme.colorScheme.primary
    Box(Modifier.width(ChipWidth), contentAlignment = Alignment.Center) {
        Text(
            (row.pinned ?: row.channel).label(),
            style = MaterialTheme.typography.labelSmall,
            color = if (row.pinned != null) accent else AppTheme.colors.textSecondary,
            modifier = Modifier
                .alpha(if (visible) 1f else 0f)
                .clip(shape)
                .then(if (row.pinned != null) Modifier.border(1.dp, accent, shape) else Modifier)
                .clickable(enabled = visible) { open = true }
                .padding(horizontal = 8.dp, vertical = 3.dp),
        )
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            fun pick(channel: Channel?) {
                open = false
                if (channel != row.pinned) onChange(channel)
            }
            MenuItem("Follow global (${defaultChannel.label()})", row.pinned == null) { pick(null) }
            Channel.entries.forEach { ch -> MenuItem("Always ${ch.label()}", row.pinned == ch) { pick(ch) } }
        }
    }
}

private val ChipWidth = 64.dp

@Composable
private fun MenuItem(text: String, checked: Boolean, onClick: () -> Unit) {
    DropdownMenuItem(
        text = {
            Text(
                (if (checked) "✓  " else "     ") + text,
                style = MaterialTheme.typography.bodyMedium,
                color = if (checked) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        },
        onClick = onClick,
    )
}
