package dev.kovrax.modupdater.app.mods

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kovrax.modupdater.app.instances.isSupported
import dev.kovrax.modupdater.core.check.ChannelChoice
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.InstanceCheckResult
import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.SourceError
import dev.kovrax.modupdater.core.source.SourceKind
import dev.kovrax.modupdater.core.update.PlannedUpdate
import dev.kovrax.modupdater.core.update.UpdateProgress
import dev.kovrax.modupdater.core.update.UpdateReport
import dev.kovrax.modupdater.core.update.planUpdates
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.nio.file.Path

/** One line of the mod list, ready to draw. */
data class ModRow(
    val name: String,
    val modId: String,
    val jar: Path,
    /** Icon path inside [jar], if the mod has one. */
    val iconPath: String?,
    val installed: String,
    /** Newest fitting version, when a source had one. */
    val latest: String?,
    /** Where the update comes from, or where the mod was found. Null = no source known. */
    val source: SourceKind?,
    val status: CheckStatus,
    val errors: List<SourceError>,
    /** Channel this mod was checked on. */
    val channel: Channel = Channel.STABLE,
    /** The mod's own channel, when it doesn't follow the global one. */
    val pinned: Channel? = null,
)

sealed interface ModListState {
    data object Idle : ModListState
    data object Loading : ModListState
    data class NotSupported(val instance: Instance) : ModListState
    data class Skipped(val reason: String) : ModListState
    /** [refreshing] = a new check (e.g. after a channel change) is running; old rows stay visible. */
    data class Loaded(
        val rows: List<ModRow>,
        val unreadable: Int,
        val refreshing: Boolean = false,
        /** What "Update all" would do. */
        val updates: List<PlannedUpdate> = emptyList(),
    ) : ModListState {
        val counts: Map<CheckStatus, Int> get() = rows.groupingBy { it.status }.eachCount()
    }
    data class Failed(val message: String) : ModListState
}

/** Most urgent first: updates, failures, no fit, unknown, up to date. */
fun CheckStatus.sortOrder(): Int = when (this) {
    CheckStatus.UPDATE_AVAILABLE -> 0
    CheckStatus.FAILED -> 1
    CheckStatus.NO_COMPATIBLE_VERSION -> 2
    CheckStatus.UNKNOWN -> 3
    CheckStatus.UP_TO_DATE -> 4
}

/** Turns a core check result into rows, sorted by status then name. */
fun InstanceCheckResult.toRows(channels: ChannelChoice = ChannelChoice.STABLE): List<ModRow> {
    val identification = identified.associate { it.mod.path to it.identification }
    return report.mods.map { check ->
        val meta = check.mod.metadata
        val found = (identification[check.mod.path] as? Identification.Identified)?.sources
        ModRow(
            name = meta.displayName,
            modId = meta.id,
            jar = check.mod.path,
            iconPath = meta.icon,
            installed = check.currentVersion,
            latest = check.latest?.versionNumber,
            source = check.latest?.source ?: when {
                found?.github != null -> SourceKind.GITHUB
                found?.modrinth != null -> SourceKind.MODRINTH
                found?.curseforge != null -> SourceKind.CURSEFORGE
                else -> null
            },
            status = check.status,
            errors = check.errors,
            channel = check.channel,
            pinned = channels.overrides[meta.id],
        )
    }.sortedWith(compareBy<ModRow>({ it.status.sortOrder() }, { it.name.lowercase() }))
}

/**
 * Checks the selected instance and keeps results per instance and channel choice, so switching
 * back and forth doesn't hit the network again. [refresh] forces a new check. Channel choices
 * are global (one default, overrides by mod id across all instances) and live for the app
 * session only until there's a settings store.
 */
class ModListModel(
    private val scope: CoroutineScope,
    private val check: suspend (Instance, ChannelChoice) -> InstanceCheckResult,
    private val io: CoroutineDispatcher = Dispatchers.IO,
    private val update: suspend (Instance, List<PlannedUpdate>, (UpdateProgress) -> Unit) -> UpdateReport =
        { _, _, _ -> error("updating not wired") },
) {
    /** The running or last "Update all" for the shown instance. */
    var run: UpdateRun by mutableStateOf(UpdateRun.None)
        private set

    var state: ModListState by mutableStateOf(ModListState.Idle)
        private set

    var channels: ChannelChoice by mutableStateOf(ChannelChoice.STABLE)
        private set

    private val cache = mutableMapOf<Pair<Path, ChannelChoice>, ModListState>()
    private var current: Instance? = null
    /** Game folder whose results [state] shows, so a recheck of the same instance keeps its rows on screen. */
    private var shownFor: Path? = null
    private var job: Job? = null

    fun show(instance: Instance?, force: Boolean = false) {
        if (run is UpdateRun.Running) return
        job?.cancel()
        if (instance?.gameDir != current?.gameDir) run = UpdateRun.None
        current = instance
        if (instance == null || !instance.isSupported) shownFor = null
        if (instance == null) {
            state = ModListState.Idle
            return
        }
        if (!instance.isSupported) {
            state = ModListState.NotSupported(instance)
            return
        }
        val choice = channels
        val key = instance.gameDir to choice
        if (!force) cache[key]?.let { state = it; shownFor = instance.gameDir; return }
        val shown = state
        state = if (shown is ModListState.Loaded && shownFor == instance.gameDir) shown.copy(refreshing = true) else ModListState.Loading
        job = scope.launch {
            val result = try {
                val r = withContext(io) { check(instance, choice) }
                r.report.skippedReason?.let { ModListState.Skipped(it) }
                    ?: ModListState.Loaded(r.toRows(choice), r.readFailures.size, updates = planUpdates(r.report.mods))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModListState.Failed(e.message ?: e::class.simpleName ?: "Check failed")
            }
            if (result !is ModListState.Failed) cache[key] = result
            shownFor = instance.gameDir
            state = result
        }
    }

    fun refresh() = show(current, force = true)

    /**
     * Applies every planned update of the shown instance, then checks it again. Only call after
     * the user confirmed. Nothing else (switching instance, rechecking) starts while it runs.
     */
    fun updateAll() {
        val instance = current ?: return
        val loaded = state as? ModListState.Loaded ?: return
        if (run is UpdateRun.Running || loaded.refreshing || loaded.updates.isEmpty()) return
        val updates = loaded.updates
        run = UpdateRun.Running(null, updates.size)
        job = scope.launch {
            run = try {
                UpdateRun.Done(withContext(io) { update(instance, updates) { p -> run = UpdateRun.Running(p, updates.size) } })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                UpdateRun.Failed(e.message ?: e::class.simpleName ?: "Update failed")
            }
            cache.keys.removeAll { it.first == instance.gameDir }
            job = null // don't let show() cancel this coroutine
            show(instance, force = true)
        }
    }

    fun dismissRun() {
        if (run !is UpdateRun.Running) run = UpdateRun.None
    }

    fun setDefaultChannel(channel: Channel) = choose(channels.copy(default = channel))

    /** Pins [modId] to [channel], or makes it follow the global channel again when null. */
    fun setModChannel(modId: String, channel: Channel?) = choose(channels.withOverride(modId, channel))

    private fun choose(choice: ChannelChoice) {
        if (choice == channels || run is UpdateRun.Running) return
        channels = choice
        show(current)
    }
}

sealed interface UpdateRun {
    data object None : UpdateRun
    /** [progress] is null until the first step reports. */
    data class Running(val progress: UpdateProgress?, val total: Int) : UpdateRun
    data class Done(val report: UpdateReport) : UpdateRun
    data class Failed(val message: String) : UpdateRun
}
