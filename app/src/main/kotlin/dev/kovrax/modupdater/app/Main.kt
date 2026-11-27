package dev.kovrax.modupdater.app

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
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
import dev.kovrax.modupdater.app.mods.ChannelSwitch
import dev.kovrax.modupdater.app.mods.ModList
import dev.kovrax.modupdater.app.mods.ModListModel
import dev.kovrax.modupdater.app.mods.ModListState
import dev.kovrax.modupdater.app.mods.UpdatePanel
import dev.kovrax.modupdater.app.mods.UpdateRun
import dev.kovrax.modupdater.core.update.Updater
import dev.kovrax.modupdater.app.mods.countsLine
import dev.kovrax.modupdater.core.AppInfo
import dev.kovrax.modupdater.core.check.ChannelChoice
import dev.kovrax.modupdater.core.check.InstanceChecker
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.InstanceScanner
import dev.kovrax.modupdater.core.source.Channel

fun main() = application {
    Window(
        onCloseRequest = ::exitApplication,
        title = AppInfo.DISPLAY_NAME,
        state = rememberWindowState(size = DpSize(1100.dp, 720.dp)),
    ) {
        val scope = rememberCoroutineScope()
        val model = remember { InstancesModel(scope, scan = { InstanceScanner.forThisMachine().scan() }) }
        val mods = remember {
            val checker = InstanceChecker.create(githubToken = System.getenv("GITHUB_TOKEN")?.takeIf { it.isNotBlank() })
            val updater = Updater()
            ModListModel(
                scope,
                check = { instance, channels -> checker.check(instance, channels) },
                update = { instance, updates, onProgress -> updater.apply(instance.modsDir, updates, onProgress) },
            )
        }
        LaunchedEffect(Unit) { model.refresh() }
        LaunchedEffect(model.selected) { mods.show(model.selected) }
        AppTheme {
            MainScreen(
                model.state, model.selected, mods.state,
                onSelect = { if (mods.run !is UpdateRun.Running) model.select(it) }, onRefresh = model::refresh, onCheckAgain = mods::refresh,
                channels = mods.channels, onDefaultChannel = mods::setDefaultChannel, onModChannel = mods::setModChannel,
                updateRun = mods.run, onUpdateAll = mods::updateAll, onDismissRun = mods::dismissRun,
            )
        }
    }
}

@Composable
internal fun MainScreen(
    state: InstancesState,
    selected: Instance?,
    modState: ModListState,
    onSelect: (Instance) -> Unit,
    onRefresh: () -> Unit,
    onCheckAgain: () -> Unit,
    channels: ChannelChoice = ChannelChoice.STABLE,
    onDefaultChannel: (Channel) -> Unit = {},
    onModChannel: (String, Channel?) -> Unit = { _, _ -> },
    updateRun: UpdateRun = UpdateRun.None,
    onUpdateAll: () -> Unit = {},
    onDismissRun: () -> Unit = {},
    startConfirming: Boolean = false,
) {
    Surface(color = MaterialTheme.colorScheme.background, modifier = Modifier.fillMaxSize()) {
        Row {
            Sidebar(state, selected, onSelect, onRefresh)
            Box(Modifier.weight(1f).fillMaxSize().padding(start = 32.dp, end = 32.dp, top = 28.dp)) {
                if (selected != null) {
                    InstanceDetail(
                        selected, modState, onCheckAgain, channels, onDefaultChannel, onModChannel,
                        updateRun, onUpdateAll, onDismissRun, startConfirming,
                    )
                } else NothingSelected(state)
            }
        }
    }
}

/** Header for the selected instance, then its mods. */
@Composable
private fun InstanceDetail(
    instance: Instance,
    modState: ModListState,
    onCheckAgain: () -> Unit,
    channels: ChannelChoice,
    onDefaultChannel: (Channel) -> Unit,
    onModChannel: (String, Channel?) -> Unit,
    updateRun: UpdateRun,
    onUpdateAll: () -> Unit,
    onDismissRun: () -> Unit,
    startConfirming: Boolean,
) {
    var confirming by remember(instance.gameDir) { mutableStateOf(startConfirming) }
    val updateCount = (modState as? ModListState.Loaded)?.updates?.size ?: 0
    Column {
        Row(verticalAlignment = Alignment.Top) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(instance.name, style = MaterialTheme.typography.headlineMedium)
                Text(
                    "${instance.launcher.displayName} · ${instance.summary()}",
                    style = MaterialTheme.typography.bodyMedium,
                    color = AppTheme.colors.textSecondary,
                )
                if (modState is ModListState.Loaded && modState.rows.isNotEmpty()) {
                    Text(modState.countsLine(), style = MaterialTheme.typography.bodySmall, color = AppTheme.colors.textSecondary)
                }
            }
            if (instance.isSupported) {
                val busy = modState is ModListState.Loading || (modState as? ModListState.Loaded)?.refreshing == true ||
                    updateRun is UpdateRun.Running
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    ChannelSwitch(channels.default, onDefaultChannel, enabled = !busy)
                    TextButton(onClick = onCheckAgain, enabled = !busy) { Text("Check again") }
                    if (updateCount > 0) {
                        Button(onClick = { onDismissRun(); confirming = true }, enabled = !busy && !confirming) { Text("Update all ($updateCount)") }
                    }
                }
            }
        }
        Spacer(Modifier.height(20.dp))
        UpdatePanel(
            updateRun, confirming && updateCount > 0, updateCount,
            onConfirm = { confirming = false; onUpdateAll() },
            onCancel = { confirming = false },
            onDismiss = onDismissRun,
            modifier = Modifier.padding(bottom = 12.dp),
        )
        ModList(modState, defaultChannel = channels.default, onModChannel = onModChannel)
    }
}

@Composable
private fun NothingSelected(state: InstancesState) {
    if (state !is InstancesState.Loaded) return
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text("Pick an instance on the left.", style = MaterialTheme.typography.bodyMedium, color = AppTheme.colors.textSecondary)
    }
}
