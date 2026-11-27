package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.identify.Identification
import dev.kovrax.modupdater.core.identify.KnownMod
import dev.kovrax.modupdater.core.identify.KnownMods
import dev.kovrax.modupdater.core.identify.ModIdentifier
import dev.kovrax.modupdater.core.identify.ModSources
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.Launcher
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.FileHashes
import dev.kovrax.modupdater.core.mod.ModFile
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.ReleaseType
import dev.kovrax.modupdater.core.source.SourceKind
import dev.kovrax.modupdater.core.source.SourceResult
import dev.kovrax.modupdater.core.source.UpdateQuery
import dev.kovrax.modupdater.core.source.UpdateSource
import kotlinx.coroutines.test.runTest
import java.nio.file.Path
import java.time.Instant
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class InstanceCheckerTest {
    private val instance = Instance(
        Launcher.PRISM, "Test", Path.of("game"), Path.of("game", "mods"), "26.2", ModLoader.FABRIC, "0.20.1",
    )

    private fun mod(id: String, version: String) = ModFile(
        Path.of("game", "mods", "$id.jar"),
        FabricModMetadata(id, version, null, null, emptyList(), null, null, null, emptyMap(), emptyMap()),
        FileHashes("sha1-$id", "sha512-$id"),
        1,
    )

    private val github = object : UpdateSource {
        override val kind = SourceKind.GITHUB
        override suspend fun latest(projectId: String, query: UpdateQuery): SourceResult<ModVersion?> = SourceResult.Ok(
            ModVersion(
                SourceKind.GITHUB, projectId, "v2", "2.0.0", "2.0.0", ReleaseType.RELEASE, Instant.EPOCH,
                listOf("26.2"), listOf("fabric"), null, emptyList(), emptyList(),
            ),
        )
    }

    @Test
    fun `reads, identifies and checks, keeping read failures`() = runTest {
        val good = mod("skyblocker", "1.0.0")
        val broken = ModReadResult.Failed(Path.of("game", "mods", "broken.jar"), "Not a valid jar")
        val known = KnownMods.of(listOf(KnownMod("skyblocker", sources = ModSources(github = "o/skyblocker"))))
        var readFrom: Path? = null
        val checker = InstanceChecker(
            identifier = ModIdentifier(known),
            checker = UpdateChecker(github, modrinth = null),
            knownListProblems = listOf("entry 3: missing modId"),
            readFolder = { readFrom = it; listOf(ModReadResult.Success(good), broken) },
        )

        val result = checker.check(instance, Channel.STABLE)

        assertEquals(instance.modsDir, readFrom)
        assertEquals(listOf(broken), result.readFailures)
        assertEquals(listOf("entry 3: missing modId"), result.knownListProblems)
        assertIs<Identification.Identified>(result.identified.single().identification)
        val check = result.report.mods.single()
        assertEquals(CheckStatus.UPDATE_AVAILABLE, check.status)
        assertEquals("2.0.0", check.latest?.versionNumber)
    }
}
