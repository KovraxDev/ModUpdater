package dev.kovrax.modupdater.app.instances

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.Launcher
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.instance.ScanProblem
import dev.kovrax.modupdater.core.instance.ScanResult
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the sidebar shows. */
sealed interface InstancesState {
    data object Loading : InstancesState

    data class Loaded(val groups: List<LauncherGroup>, val problems: List<ScanProblem>) : InstancesState {
        val isEmpty: Boolean get() = groups.isEmpty()
        val all: List<Instance> get() = groups.flatMap { it.instances }
    }

    data class Failed(val message: String) : InstancesState
}

data class LauncherGroup(val launcher: Launcher, val instances: List<Instance>)

/** Fabric and Quilt instances can be updated; Forge/NeoForge/vanilla are listed but greyed out. */
val Instance.isSupported: Boolean
    get() = loader == ModLoader.FABRIC || loader == ModLoader.QUILT || loader == ModLoader.UNKNOWN

/** Groups by launcher (enum order), names A–Z inside each group. Launchers with no instances are left out. */
fun groupByLauncher(instances: List<Instance>): List<LauncherGroup> =
    instances.groupBy { it.launcher }
        .toSortedMap(compareBy { it.ordinal })
        .map { (launcher, list) ->
            LauncherGroup(launcher, list.sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.name }))
        }

/** "26.1.2 · Fabric 0.18.4", "26.1.2 · Forge", "Unknown version". */
fun Instance.summary(): String {
    val mc = minecraftVersion ?: "Unknown version"
    val loaderName = when (loader) {
        ModLoader.FABRIC -> "Fabric"
        ModLoader.QUILT -> "Quilt"
        ModLoader.FORGE -> "Forge"
        ModLoader.NEOFORGE -> "NeoForge"
        ModLoader.NONE -> "Vanilla"
        ModLoader.UNKNOWN -> return mc
    }
    return "$mc · " + listOfNotNull(loaderName, loaderVersion).joinToString(" ")
}

/**
 * Loads instances off the UI thread and remembers the selection. A plain class holding Compose
 * state, so tests drive it without a window.
 */
class InstancesModel(
    private val scope: CoroutineScope,
    private val scan: () -> ScanResult,
    private val io: CoroutineDispatcher = Dispatchers.IO,
) {
    var state: InstancesState by mutableStateOf(InstancesState.Loading)
        private set

    var selected: Instance? by mutableStateOf(null)
        private set

    private var job: Job? = null

    /** Scans again. Keeps the selected instance (matched by game folder) if it's still there. */
    fun refresh() {
        job?.cancel()
        state = InstancesState.Loading
        job = scope.launch {
            val result = runCatching { withContext(io) { scan() } }
            val newState = result.fold(
                onSuccess = { InstancesState.Loaded(groupByLauncher(it.instances), it.problems) },
                onFailure = { InstancesState.Failed(it.message ?: it::class.simpleName ?: "Scan failed") },
            )
            val all = (newState as? InstancesState.Loaded)?.all.orEmpty()
            selected = all.firstOrNull { it.gameDir == selected?.gameDir }
                ?: all.firstOrNull { it.isSupported }
                ?: all.firstOrNull()
            state = newState
        }
    }

    fun select(instance: Instance) {
        selected = instance
    }
}
