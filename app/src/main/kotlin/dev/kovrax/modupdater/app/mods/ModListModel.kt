package dev.kovrax.modupdater.app.mods

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kovrax.modupdater.app.instances.isSupported
import dev.kovrax.modupdater.core.backup.BackupResult
import dev.kovrax.modupdater.core.backup.RollbackReport
import dev.kovrax.modupdater.core.backup.Snapshot
import dev.kovrax.modupdater.core.check.ChannelChoice
import dev.kovrax.modupdater.core.game.Relaunch
import dev.kovrax.modupdater.core.game.RunningGame
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.InstanceCheckResult
import dev.kovrax.modupdater.core.check.ModCheck
import dev.kovrax.modupdater.core.conflict.Conflict
import dev.kovrax.modupdater.core.mod.LooseVersion
import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.identify.SourceLink
import dev.kovrax.modupdater.core.identify.SourceLinkParse
import dev.kovrax.modupdater.core.identify.UserChoices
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
import kotlinx.coroutines.delay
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
    /** For [CheckStatus.INCOMPATIBLE]: the MC version the installed jar needs. */
    val needsMinecraft: String? = null,
    /** Why there's no update / what the mod did instead ("Moved on to MC 26.3"), shown after the versions. */
    val note: RowNote? = null,
    /** MC version the user chose "Keep" on for this no-fit jar: shown calmly, sorted with up to date. */
    val keptFor: String? = null,
    /** The user linked a source for this mod by hand. */
    val linked: Boolean = false,
) {
    val kept: Boolean get() = keptFor != null

    /** [note], or the calm "Kept" note for a kept row. */
    val shownNote: RowNote? get() = keptFor?.let { RowNote("Kept — no $it build", warn = false) } ?: note

    /** Where the row sorts: a kept mod goes with the up-to-date ones. */
    val sortOrder: Int get() = if (kept) CheckStatus.UP_TO_DATE.sortOrder() else status.sortOrder()
}

/** What the user can do on a row when no version fits. */
enum class RowAction { KEEP, UNDO_KEEP, LINK, UNLINK }

/**
 * Keep: no-fit rows (not for a jar that crashes the game). Link a source: no-fit, incompatible with
 * no fix, unknown. Unlink: rows the user linked. Undo: kept rows.
 */
fun rowActions(row: ModRow): List<RowAction> {
    if (row.kept) return listOfNotNull(RowAction.UNDO_KEEP, RowAction.UNLINK.takeIf { row.linked })
    val stuck = row.status == CheckStatus.NO_COMPATIBLE_VERSION || row.status == CheckStatus.UNKNOWN ||
        (row.status == CheckStatus.INCOMPATIBLE && row.latest == null)
    return buildList {
        if (row.status == CheckStatus.NO_COMPATIBLE_VERSION) add(RowAction.KEEP)
        if (stuck && !row.linked) add(RowAction.LINK)
        if (row.linked) add(RowAction.UNLINK)
    }
}

/** Marks kept / linked rows from [choices] for an instance on [mc], resorted. */
fun List<ModRow>.withChoices(choices: UserChoices, mc: String?): List<ModRow> = map { row ->
    val kept = mc != null && row.status == CheckStatus.NO_COMPATIBLE_VERSION && choices.isKept(row.modId, row.installed, mc)
    row.copy(keptFor = if (kept) mc else null, linked = choices.isLinked(row.modId))
}.sortedWith(compareBy<ModRow>({ it.sortOrder }, { it.name.lowercase() }))

/** [warn] = draw in the warn colour (the user may need to act), else secondary text. */
data class RowNote(val text: String, val warn: Boolean)

/**
 * The note under a mod's versions, from the check status and [ModCheck.newestMinecraft]:
 * no build for this MC (moved on / not caught up / nothing anywhere), or newer builds only for another MC.
 */
fun minecraftNote(check: ModCheck, mc: String?): RowNote? {
    if (mc == null) return null
    val newest = check.newestMinecraft
    val newer = newest?.let { n -> LooseVersion.parse(n)?.let { a -> LooseVersion.parse(mc)?.let { b -> a > b } } }
    return when (check.status) {
        CheckStatus.NO_COMPATIBLE_VERSION, CheckStatus.INCOMPATIBLE -> when {
            check.status == CheckStatus.INCOMPATIBLE && check.latest != null -> null
            newest != null && newer == true -> RowNote("Moved on to MC $newest — no $mc build", warn = true)
            newest != null -> RowNote("No $mc build yet — newest is for $newest", warn = true)
            else -> RowNote("No $mc build on Modrinth or GitHub", warn = true)
        }
        CheckStatus.UP_TO_DATE ->
            if (newest != null && newer == true) RowNote("Newer builds are for MC $newest only", warn = false) else null
        else -> null
    }
}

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
        /** Problems between mods in the folder now. Wrong-MC jars are left out — their rows say so. */
        val conflicts: List<Conflict> = emptyList(),
    ) : ModListState {
        /** Per status, kept rows left out (they're in [kept]). */
        val counts: Map<CheckStatus, Int> get() = rows.filterNot { it.kept }.groupingBy { it.status }.eachCount()
        val kept: Int get() = rows.count { it.kept }
    }
    data class Failed(val message: String) : ModListState
}

/** Most urgent first: incompatible (game won't start), updates, failures, no fit, unknown, up to date. */
fun CheckStatus.sortOrder(): Int = when (this) {
    CheckStatus.INCOMPATIBLE -> 0
    CheckStatus.UPDATE_AVAILABLE -> 1
    CheckStatus.FAILED -> 2
    CheckStatus.NO_COMPATIBLE_VERSION -> 3
    CheckStatus.UNKNOWN -> 4
    CheckStatus.UP_TO_DATE -> 5
}

/** Turns a core check result into rows, sorted by status then name; kept/linked marked from [choices]. */
fun InstanceCheckResult.toRows(channels: ChannelChoice = ChannelChoice.STABLE, choices: UserChoices? = null): List<ModRow> {
    val rows = baseRows(channels)
    return if (choices == null) rows else rows.withChoices(choices, report.instance.minecraftVersion)
}

private fun InstanceCheckResult.baseRows(channels: ChannelChoice): List<ModRow> {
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
            needsMinecraft = check.needsMinecraft,
            note = minecraftNote(check, report.instance.minecraftVersion),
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
    /** Newest snapshot of this instance that hasn't been rolled back. Runs on [io]. */
    private val latestBackup: (Instance) -> Snapshot? = { null },
    private val rollback: (Snapshot) -> BackupResult<RollbackReport> = { error("rollback not wired") },
    /** Minecraft processes running for this instance. Runs on [io]. */
    private val findGames: (Instance) -> List<RunningGame> = { emptyList() },
    /** Asks the game to close (never a force kill) and waits; true when it exited. Runs on [io]. */
    private val closeGame: (RunningGame) -> Boolean = { false },
    private val launch: (Relaunch) -> Boolean = { false },
    private val pollMillis: Long = 2_000,
    /** Links and "keep" choices; the checker reads the same object's links. Memory-only by default (tests). */
    private val choices: UserChoices = UserChoices(null),
) {
    /** How to start the game again after an update/rollback that found it running; null = can't. */
    var relaunch: Relaunch? by mutableStateOf(null)
        private set

    /** The running or last update / rollback for the shown instance. */
    var run: UpdateRun by mutableStateOf(UpdateRun.None)
        private set

    /** What "Roll back last update" would undo for the shown instance; null = nothing to undo. */
    var lastBackup: Snapshot? by mutableStateOf(null)
        private set

    var state: ModListState by mutableStateOf(ModListState.Idle)
        private set

    var channels: ChannelChoice by mutableStateOf(ChannelChoice.STABLE)
        private set

    private val cache = mutableMapOf<Pair<Path, ChannelChoice>, ModListState>()
    /** MC version per cached game folder, to re-mark kept rows in the cache. */
    private val mcByDir = mutableMapOf<Path, String?>()
    private var current: Instance? = null
    /** Game folder whose results [state] shows, so a recheck of the same instance keeps its rows on screen. */
    private var shownFor: Path? = null
    private var job: Job? = null

    private var backupJob: Job? = null

    private fun loadBackup(instance: Instance?) {
        backupJob?.cancel()
        if (instance == null || !instance.isSupported) {
            lastBackup = null
            return
        }
        backupJob = scope.launch {
            val found = try {
                withContext(io) { latestBackup(instance) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (current?.gameDir == instance.gameDir) lastBackup = found
        }
    }

    fun show(instance: Instance?, force: Boolean = false) {
        if (run.busy) return
        job?.cancel()
        if (instance?.gameDir != current?.gameDir) {
            run = UpdateRun.None
            relaunch = null
            lastBackup = null
            loadBackup(instance)
        }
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
                    ?: ModListState.Loaded(
                        r.toRows(choice, choices), r.readFailures.size,
                        updates = planUpdates(r.report.mods),
                        conflicts = r.conflicts.filterNot { it is Conflict.WrongMinecraft },
                    )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModListState.Failed(e.message ?: e::class.simpleName ?: "Check failed")
            }
            if (result !is ModListState.Failed) cache[key] = result
            mcByDir[instance.gameDir] = instance.minecraftVersion
            shownFor = instance.gameDir
            state = result
        }
    }

    fun refresh() = show(current, force = true)

    /** "Keep": accept the installed jar of a no-fit mod on this MC version; the row stops warning. */
    fun keep(row: ModRow) {
        val mc = current?.minecraftVersion ?: return
        choices.keep(row.modId, row.installed, mc)
        reapplyChoices()
    }

    fun undoKeep(row: ModRow) {
        val mc = current?.minecraftVersion ?: return
        choices.unkeep(row.modId, mc)
        reapplyChoices()
    }

    /**
     * "Link a source": saves the pasted Modrinth/GitHub link for this mod id (all instances) and
     * checks again. Returns a message for the user when the link can't be used, else null.
     */
    fun linkSource(row: ModRow, text: String): String? {
        if (run.busy) return "Wait until the update has finished"
        return when (val p = SourceLink.parse(text)) {
            is SourceLinkParse.Invalid -> p.reason
            is SourceLinkParse.Ok -> {
                choices.link(row.modId, p.sources)
                recheckAll()
                null
            }
        }
    }

    fun unlink(row: ModRow) {
        if (run.busy) return
        choices.unlink(row.modId)
        recheckAll()
    }

    /** Links are global by mod id: every cached instance may change, so drop them all. */
    private fun recheckAll() {
        cache.clear()
        refresh()
    }

    /** Re-marks kept rows on screen and in the cache (no new check needed). */
    private fun reapplyChoices() {
        val mc = current?.minecraftVersion
        (state as? ModListState.Loaded)?.let { state = it.copy(rows = it.rows.withChoices(choices, mc)) }
        cache.replaceAll { (dir, _), s ->
            if (s is ModListState.Loaded) s.copy(rows = s.rows.withChoices(choices, mcByDir[dir])) else s
        }
    }

    /**
     * Applies every planned update of the shown instance, then checks it again. Only call after
     * the user confirmed. If Minecraft is running for the instance, waits (see [closeRunningGame]).
     */
    fun updateAll() = gated(PendingConfirm.UPDATE)

    /** Undoes [lastBackup]: removes the jars it added and puts the old ones back, then checks again. */
    fun rollBack() = gated(PendingConfirm.ROLLBACK)

    private fun ready(action: PendingConfirm): Boolean = when (action) {
        PendingConfirm.UPDATE -> (state as? ModListState.Loaded)?.let { !it.refreshing && it.updates.isNotEmpty() } == true
        PendingConfirm.ROLLBACK -> lastBackup != null
    }

    /** Checks for a running game first; with none, goes straight on. */
    private fun gated(action: PendingConfirm) {
        val instance = current ?: return
        if (run.busy || !ready(action)) return
        relaunch = null
        run = UpdateRun.CheckingGame
        job = scope.launch {
            val games = gamesOf(instance)
            if (games.isNotEmpty()) {
                relaunch = games.firstNotNullOfOrNull { it.relaunch }
                run = UpdateRun.GameRunning(action, games)
                waitUntilClosed(instance)
            }
            proceed(action, instance)
        }
    }

    private suspend fun gamesOf(instance: Instance): List<RunningGame> = try {
        withContext(io) { findGames(instance) }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }

    /** Polls until the game is gone — closed by us or by the user. */
    private suspend fun waitUntilClosed(instance: Instance) {
        while (gamesOf(instance).isNotEmpty()) delay(pollMillis)
    }

    /** Closes the running game like clicking X, then carries on with the waiting update/rollback. */
    fun closeRunningGame() {
        val waiting = run as? UpdateRun.GameRunning ?: return
        if (waiting.closing) return
        val instance = current ?: return
        job?.cancel()
        run = waiting.copy(closing = true, note = null)
        job = scope.launch {
            val closed = try {
                withContext(io) { waiting.games.map { closeGame(it) }.all { it } }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
            if (!closed || gamesOf(instance).isNotEmpty()) {
                run = waiting.copy(closing = false, note = "Minecraft didn't close. Close it yourself; this continues on its own.")
                waitUntilClosed(instance)
            }
            proceed(waiting.action, instance)
        }
    }

    /** Starts the game again (Prism/MultiMC). */
    fun relaunchGame() {
        val r = relaunch ?: return
        relaunch = null
        scope.launch {
            try {
                withContext(io) { launch(r) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                Unit
            }
        }
    }

    private suspend fun proceed(action: PendingConfirm, instance: Instance) {
        if (!ready(action)) {
            run = UpdateRun.None
            return
        }
        when (action) {
            PendingConfirm.UPDATE -> doUpdate(instance, (state as ModListState.Loaded).updates)
            PendingConfirm.ROLLBACK -> doRollback(lastBackup!!)
        }
        afterChange(instance)
    }

    private suspend fun doUpdate(instance: Instance, updates: List<PlannedUpdate>) {
        run = UpdateRun.Running(null, updates.size)
        run = try {
            UpdateRun.Done(withContext(io) { update(instance, updates) { p -> run = UpdateRun.Running(p, updates.size) } })
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UpdateRun.Failed(e.message ?: e::class.simpleName ?: "Update failed")
        }
    }

    private suspend fun doRollback(snapshot: Snapshot) {
        run = UpdateRun.RollingBack
        run = try {
            when (val r = withContext(io) { rollback(snapshot) }) {
                is BackupResult.Ok -> UpdateRun.RolledBack(r.value)
                is BackupResult.Failed -> UpdateRun.Failed("Roll back failed: ${r.reason}")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            UpdateRun.Failed("Roll back failed: ${e.message ?: e::class.simpleName}")
        }
    }

    /** `mods/` changed: forget cached checks, find the new last backup, check again. */
    private fun afterChange(instance: Instance) {
        cache.keys.removeAll { it.first == instance.gameDir }
        job = null // don't let show() cancel the coroutine calling this
        loadBackup(instance)
        show(instance, force = true)
    }

    /** Hides a finished result, or cancels waiting for the game to close. */
    fun dismissRun() {
        val r = run
        if (r is UpdateRun.GameRunning && !r.closing) {
            job?.cancel()
            run = UpdateRun.None
            relaunch = null
        } else if (!r.busy) {
            run = UpdateRun.None
            relaunch = null
        }
    }

    fun setDefaultChannel(channel: Channel) = choose(channels.copy(default = channel))

    /** Pins [modId] to [channel], or makes it follow the global channel again when null. */
    fun setModChannel(modId: String, channel: Channel?) = choose(channels.withOverride(modId, channel))

    private fun choose(choice: ChannelChoice) {
        if (choice == channels || run.busy) return
        channels = choice
        show(current)
    }
}

/** An update or rollback of the shown instance: running, or its outcome until dismissed. */
sealed interface UpdateRun {
    data object None : UpdateRun
    /** [progress] is null until the first step reports. */
    data class Running(val progress: UpdateProgress?, val total: Int) : UpdateRun
    data object RollingBack : UpdateRun
    /** Looking for a running Minecraft before changing `mods/`. */
    data object CheckingGame : UpdateRun
    /** Minecraft is running for this instance; [action] waits until it's closed. */
    data class GameRunning(
        val action: PendingConfirm,
        val games: List<RunningGame>,
        val closing: Boolean = false,
        val note: String? = null,
    ) : UpdateRun
    data class Done(val report: UpdateReport) : UpdateRun
    data class RolledBack(val report: RollbackReport) : UpdateRun
    data class Failed(val message: String) : UpdateRun

    /** True while `mods/` is being changed: nothing else may start. */
    val busy: Boolean get() = this is Running || this == RollingBack || this == CheckingGame || this is GameRunning
}
