package dev.kovrax.modupdater.app

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.kovrax.modupdater.core.AppInfo

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = AppInfo.DISPLAY_NAME,
        state = rememberWindowState(size = DpSize(1100.dp, 720.dp)),
    ) {
        AppTheme { PlaceholderScreen() }
    }
}

/** Temporary screen that shows the theme off until the real layout lands. */
@Composable
internal fun PlaceholderScreen() {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.padding(32.dp)) {
            Column(Modifier.widthIn(max = 640.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text(AppInfo.DISPLAY_NAME, style = MaterialTheme.typography.headlineMedium)
                Text(
                    "Version ${AppInfo.VERSION} · theme preview",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppTheme.colors.textSecondary,
                )
                Spacer(Modifier.height(8.dp))
                SampleCard("Skyblocker", "5.4.0 → 5.5.1", "Update available", AppTheme.colors.warn)
                SampleCard("Firmament", "41.2.0", "Up to date", AppTheme.colors.good)
                SampleCard("Odin", "0.4.1", "No compatible version", AppTheme.colors.bad)
                Spacer(Modifier.height(8.dp))
                Button(onClick = {}) { Text("Update all") }
            }
        }
    }
}

@Composable
private fun SampleCard(name: String, versions: String, status: String, statusColor: Color) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val color by animateColorAsState(
        if (hovered) MaterialTheme.colorScheme.surfaceContainerHigh else MaterialTheme.colorScheme.surface,
        animationSpec = Design.motion(),
    )
    Surface(
        shape = Design.CardShape,
        color = color,
        modifier = Modifier.fillMaxWidth().hoverable(interaction),
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(name, style = MaterialTheme.typography.titleMedium)
                Text(versions, style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
            }
            Box(Modifier.size(8.dp).background(statusColor, CircleShape))
            Spacer(Modifier.size(8.dp))
            Text(status, style = MaterialTheme.typography.labelMedium, color = statusColor)
        }
    }
}
