package dev.kovrax.modupdater.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.kovrax.modupdater.app.instances.InstancesModel
import dev.kovrax.modupdater.app.instances.InstancesState
import dev.kovrax.modupdater.app.instances.Sidebar
import dev.kovrax.modupdater.app.instances.isSupported
import dev.kovrax.modupdater.app.instances.summary
import dev.kovrax.modupdater.core.AppInfo
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.InstanceScanner

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = AppInfo.DISPLAY_NAME,
        state = rememberWindowState(size = DpSize(1100.dp, 720.dp)),
    ) {
        val scope = rememberCoroutineScope()
        val model = remember { InstancesModel(scope, scan = { InstanceScanner.forThisMachine().scan() }) }
        LaunchedEffect(Unit) { model.refresh() }
        AppTheme {
            MainScreen(model.state, model.selected, onSelect = model::select, onRefresh = model::refresh)
        }
    }
}

@Composable
internal fun MainScreen(
    state: InstancesState,
    selected: Instance?,
    onSelect: (Instance) -> Unit,
    onRefresh: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Row {
            Sidebar(state, selected, onSelect, onRefresh)
            Box(Modifier.weight(1f).fillMaxSize().padding(32.dp)) {
                if (selected != null) InstanceDetail(selected) else NothingSelected(state)
            }
        }
    }
}

/** Header for the selected instance. The mod list goes under it in the next task. */
@Composable
private fun InstanceDetail(instance: Instance) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(instance.name, style = MaterialTheme.typography.headlineMedium)
        Text(
            "${instance.launcher.displayName} · ${instance.summary()}",
            style = MaterialTheme.typography.bodyMedium,
            color = AppTheme.colors.textSecondary,
        )
        Text(instance.modsDir.toString(), style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
        Spacer(Modifier.height(16.dp))
        if (!instance.isSupported) {
            Text(
                "Only Fabric and Quilt instances can be updated.",
                style = MaterialTheme.typography.bodyMedium,
                color = AppTheme.colors.warn,
            )
        }
    }
}

@Composable
private fun NothingSelected(state: InstancesState) {
    if (state !is InstancesState.Loaded) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Pick an instance on the left.", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
    }
}
