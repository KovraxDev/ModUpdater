package dev.kovrax.modupdater.app.instances

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.kovrax.modupdater.app.AppTheme
import dev.kovrax.modupdater.app.Design
import dev.kovrax.modupdater.core.AppInfo
import dev.kovrax.modupdater.core.instance.Instance

val SidebarWidth = 272.dp

/** Left column: app name, refresh, and every instance grouped by launcher. */
@Composable
fun Sidebar(
    state: InstancesState,
    selected: Instance?,
    onSelect: (Instance) -> Unit,
    onRefresh: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(color = MaterialTheme.colorScheme.surface, modifier = modifier.width(SidebarWidth).fillMaxHeight()) {
        Column {
            Row(
                Modifier.fillMaxWidth().padding(start = 20.dp, end = 8.dp, top = 16.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(AppInfo.DISPLAY_NAME, style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                TextButton(onClick = onRefresh, enabled = state !is InstancesState.Loading) { Text("Refresh") }
            }
            when (state) {
                InstancesState.Loading -> Centered {
                    CircularProgressIndicator(Modifier.size(24.dp), strokeWidth = 2.dp)
                }
                is InstancesState.Failed -> Centered {
                    Message("Couldn't scan for instances", state.message, AppTheme.colors.bad)
                }
                is InstancesState.Loaded ->
                    if (state.isEmpty) {
                        Centered { Message("No instances found", "Install a launcher, then press Refresh.", null) }
                    } else {
                        InstanceList(state, selected, onSelect)
                    }
            }
        }
    }
}

@Composable
private fun InstanceList(state: InstancesState.Loaded, selected: Instance?, onSelect: (Instance) -> Unit) {
    LazyColumn(
        contentPadding = PaddingValues(start = 10.dp, end = 10.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        state.groups.forEach { group ->
            item(key = "header-${group.launcher}") {
                Text(
                    group.launcher.displayName.uppercase(),
                    style = MaterialTheme.typography.labelSmall,
                    color = AppTheme.colors.textSecondary,
                    modifier = Modifier.padding(start = 10.dp, top = 14.dp, bottom = 4.dp),
                )
            }
            items(group.instances, key = { it.gameDir.toString() }) { instance ->
                InstanceRow(instance, selected = instance.gameDir == selected?.gameDir, onClick = { onSelect(instance) })
            }
        }
        if (state.problems.isNotEmpty()) {
            item(key = "problems") {
                val n = state.problems.size
                Text(
                    if (n == 1) "1 folder couldn't be read" else "$n folders couldn't be read",
                    style = MaterialTheme.typography.bodySmall,
                    color = AppTheme.colors.warn,
                    modifier = Modifier.padding(start = 10.dp, top = 14.dp),
                )
            }
        }
    }
}

@Composable
private fun InstanceRow(instance: Instance, selected: Boolean, onClick: () -> Unit) {
    val interaction = remember { MutableInteractionSource() }
    val hovered by interaction.collectIsHoveredAsState()
    val background by animateColorAsState(
        when {
            selected -> MaterialTheme.colorScheme.primary
            hovered -> MaterialTheme.colorScheme.surfaceContainerHigh
            else -> Color.Transparent
        },
        animationSpec = Design.motion(),
    )
    val secondary = if (selected) MaterialTheme.colorScheme.onPrimary.copy(alpha = 0.75f) else AppTheme.colors.textSecondary
    Column(
        Modifier
            .fillMaxWidth()
            .background(background, RoundedCornerShape(8.dp))
            .hoverable(interaction)
            .clickable(interactionSource = interaction, indication = null, onClick = onClick)
            .alpha(if (instance.isSupported) 1f else 0.5f)
            .padding(horizontal = 10.dp, vertical = 8.dp),
    ) {
        Text(instance.name, style = MaterialTheme.typography.titleSmall, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            if (instance.isSupported) instance.summary() else "${instance.summary()} · not supported",
            style = MaterialTheme.typography.bodySmall,
            color = secondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize().padding(20.dp), contentAlignment = Alignment.Center) { content() }
}

@Composable
private fun Message(title: String, body: String, accent: Color?) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = accent ?: MaterialTheme.colorScheme.onSurface)
        Text(body, style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary, textAlign = TextAlign.Center)
    }
}
