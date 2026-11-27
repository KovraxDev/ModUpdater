package dev.kovrax.modupdater.app.mods

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kovrax.modupdater.app.instances.isSupported
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.InstanceCheckResult
import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.SourceError
import dev.kovrax.modupdater.core.source.SourceKind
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
)

sealed interface ModListState {
    data object Idle : ModListState
    data object Loading : ModListState
    data class NotSupported(val instance: Instance) : ModListState
    data class Skipped(val reason: String) : ModListState
    data class Loaded(val rows: List<ModRow>, val unreadable: Int) : ModListState {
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
fun InstanceCheckResult.toRows(): List<ModRow> {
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
        )
    }.sortedWith(compareBy<ModRow>({ it.status.sortOrder() }, { it.name.lowercase() }))
}

/**
 * Checks the selected instance and keeps results per instance, so switching back and forth
 * doesn't hit the network again. [refresh] forces a new check.
 */
class ModListModel(
    private val scope: CoroutineScope,
    private val check: suspend (Instance, Channel) -> InstanceCheckResult,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    var state: ModListState by mutableStateOf(ModListState.Idle)
        private set

    private val cache = mutableMapOf<Path, ModListState>()
    private var current: Instance? = null
    private var job: Job? = null

    fun show(instance: Instance?, force: Boolean = false) {
        job?.cancel()
        current = instance
        if (instance == null) {
            state = ModListState.Idle
            return
        }
        if (!instance.isSupported) {
            state = ModListState.NotSupported(instance)
            return
        }
        if (!force) cache[instance.gameDir]?.let { state = it; return }
        state = ModListState.Loading
        job = scope.launch {
            val result = try {
                val r = withContext(io) { check(instance, Channel.STABLE) }
                r.report.skippedReason?.let { ModListState.Skipped(it) }
                    ?: ModListState.Loaded(r.toRows(), r.readFailures.size)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ModListState.Failed(e.message ?: e::class.simpleName ?: "Check failed")
            }
            if (result !is ModListState.Failed) cache[instance.gameDir] = result
            state = result
        }
    }

    fun refresh() = show(current, force = true)
}
