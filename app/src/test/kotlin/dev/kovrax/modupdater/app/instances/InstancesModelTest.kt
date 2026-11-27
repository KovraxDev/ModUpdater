package dev.kovrax.modupdater.app.instances

import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.Launcher
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.instance.ScanProblem
import dev.kovrax.modupdater.core.instance.ScanResult
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlin.io.path.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull

internal fun instance(
    name: String,
    launcher: Launcher = Launcher.PRISM,
    loader: ModLoader = ModLoader.FABRIC,
    mc: String? = "26.1.2",
    loaderVersion: String? = "0.18.4",
) = Instance(launcher, name, Path("/games/$launcher/$name"), Path("/games/$launcher/$name/mods"), mc, loader, loaderVersion)

class InstancesModelTest {
    private fun model(scope: TestScope, scan: () -> ScanResult) =
        InstancesModel(scope, scan, io = StandardTestDispatcher(scope.testScheduler))

    @Test
    fun `starts loading, then shows grouped instances and selects the first supported one`() = runTest {
        val forge = instance("A forge pack", loader = ModLoader.FORGE)
        val fabric = instance("Skyblock")
        val m = model(this) { ScanResult(listOf(forge, fabric)) }
        m.refresh()
        assertIs<InstancesState.Loading>(m.state)
        advanceUntilIdle()
        val loaded = assertIs<InstancesState.Loaded>(m.state)
        assertEquals(listOf(forge, fabric), loaded.all)
        assertEquals(fabric, m.selected)
    }

    @Test
    fun `refresh keeps the selection when the instance is still there`() = runTest {
        val a = instance("A")
        val b = instance("B")
        val m = model(this) { ScanResult(listOf(a, b)) }
        m.refresh(); advanceUntilIdle()
        m.select(b)
        m.refresh(); advanceUntilIdle()
        assertEquals(b, m.selected)
    }

    @Test
    fun `a gone instance falls back to the first one`() = runTest {
        val a = instance("A")
        val b = instance("B")
        var list = listOf(a, b)
        val m = model(this) { ScanResult(list) }
        m.refresh(); advanceUntilIdle()
        m.select(b)
        list = listOf(a)
        m.refresh(); advanceUntilIdle()
        assertEquals(a, m.selected)
    }

    @Test
    fun `scan exception becomes Failed, not a crash`() = runTest {
        val m = model(this) { error("disk on fire") }
        m.refresh(); advanceUntilIdle()
        assertEquals(InstancesState.Failed("disk on fire"), m.state)
        assertNull(m.selected)
    }

    @Test
    fun `problems are passed through`() = runTest {
        val p = ScanProblem(Path("/x"), "bad json")
        val m = model(this) { ScanResult(emptyList(), listOf(p)) }
        m.refresh(); advanceUntilIdle()
        val loaded = assertIs<InstancesState.Loaded>(m.state)
        assertEquals(listOf(p), loaded.problems)
        assertEquals(true, loaded.isEmpty)
    }
}

class InstanceGroupingTest {
    @Test
    fun `groups follow launcher order and sort names ignoring case`() {
        val groups = groupByLauncher(
            listOf(
                instance("zeta", Launcher.MODRINTH),
                instance("Beta", Launcher.PRISM),
                instance("alpha", Launcher.PRISM),
                instance(".minecraft", Launcher.VANILLA),
            ),
        )
        assertEquals(listOf(Launcher.VANILLA, Launcher.PRISM, Launcher.MODRINTH), groups.map { it.launcher })
        assertEquals(listOf("alpha", "Beta"), groups[1].instances.map { it.name })
    }

    @Test
    fun `summary text`() {
        assertEquals("26.1.2 · Fabric 0.18.4", instance("a").summary())
        assertEquals("26.1.2 · Forge", instance("a", loader = ModLoader.FORGE, loaderVersion = null).summary())
        assertEquals("Unknown version", instance("a", loader = ModLoader.UNKNOWN, mc = null).summary())
    }

    @Test
    fun `only fabric, quilt and unknown are supported`() {
        assertEquals(
            setOf(ModLoader.FABRIC, ModLoader.QUILT, ModLoader.UNKNOWN),
            ModLoader.entries.filter { instance("a", loader = it).isSupported }.toSet(),
        )
    }
}
