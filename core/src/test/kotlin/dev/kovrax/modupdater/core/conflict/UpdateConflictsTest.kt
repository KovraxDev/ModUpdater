package dev.kovrax.modupdater.core.conflict

import dev.kovrax.modupdater.core.mod.FabricModMetadata
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class UpdateConflictsTest {
    private fun mod(
        id: String,
        version: String,
        file: String = "$id-$version.jar",
        depends: Map<String, List<String>> = emptyMap(),
        breaks: Map<String, List<String>> = emptyMap(),
    ) = CheckedMod(
        file,
        FabricModMetadata(
            id = id, version = version, name = id, description = null, authors = emptyList(),
            homepage = null, sources = null, issues = null, depends = depends, breaks = breaks,
        ),
    )

    private fun hold(current: List<CheckedMod>, vararg changes: PlannedChange) =
        UpdateConflicts.holdBack(current, changes.toList(), "26.2", "0.20.1")

    @Test
    fun `safe updates are all kept`() {
        val api = mod("fabric-api", "0.120.0")
        val sb = mod("skyblocker", "5.0.0", depends = mapOf("fabric-api" to listOf(">=0.110.0")))
        val newSb = mod("skyblocker", "5.1.0", depends = mapOf("fabric-api" to listOf(">=0.115.0")))
        assertEquals(emptyMap(), hold(listOf(api, sb), PlannedChange(sb, newSb)))
    }

    @Test
    fun `update needing a newer dependency is held back, the dependency update rescues it`() {
        val api = mod("fabric-api", "0.120.0")
        val sb = mod("skyblocker", "5.0.0")
        val newSb = mod("skyblocker", "5.1.0", depends = mapOf("fabric-api" to listOf(">=0.130.0")))
        val newApi = mod("fabric-api", "0.131.0")

        val alone = hold(listOf(api, sb), PlannedChange(sb, newSb))
        assertIs<Conflict.WrongDependencyVersion>(alone.getValue(0))

        assertEquals(emptyMap(), hold(listOf(api, sb), PlannedChange(sb, newSb), PlannedChange(api, newApi)))
    }

    @Test
    fun `dependency update that breaks an unchanged mod is held back, not the mod`() {
        val api = mod("fabric-api", "0.120.0")
        val old = mod("oldmod", "1.0", depends = mapOf("fabric-api" to listOf("<0.125")))
        val other = mod("other", "1.0")
        val newApi = mod("fabric-api", "0.130.0")
        val newOther = mod("other", "1.1")
        val held = hold(listOf(api, old, other), PlannedChange(api, newApi), PlannedChange(other, newOther))
        assertEquals(setOf(0), held.keys)
    }

    @Test
    fun `new jar that breaks an installed mod is held back`() {
        val sodium = mod("sodium", "0.6.0")
        val iris = mod("iris", "1.8.0")
        val newIris = mod("iris", "1.9.0", breaks = mapOf("sodium" to listOf("<0.7")))
        val held = hold(listOf(sodium, iris), PlannedChange(iris, newIris))
        assertIs<Conflict.Incompatible>(held.getValue(0))
    }

    @Test
    fun `a conflict already there before the update holds nothing back`() {
        val sb = mod("skyblocker", "5.0.0", depends = mapOf("missinglib" to listOf("*")))
        val newSb = mod("skyblocker", "5.1.0", depends = mapOf("missinglib" to listOf("*")))
        val api = mod("fabric-api", "0.100.0")
        val wants = mod("wants", "1.0", depends = mapOf("fabric-api" to listOf(">=0.200")))
        val newApi = mod("fabric-api", "0.110.0")
        // Same missing dep under a new file name; a still-too-old dep with a different "found" version.
        assertEquals(emptyMap(), hold(listOf(sb, api, wants), PlannedChange(sb, newSb), PlannedChange(api, newApi)))
    }
}
