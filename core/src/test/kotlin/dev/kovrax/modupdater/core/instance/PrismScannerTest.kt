package dev.kovrax.modupdater.core.instance

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class PrismScannerTest {
    @TempDir
    lateinit var tmp: Path

    private val root get() = tmp.resolve("PrismLauncher")

    private fun instance(
        dir: String,
        cfg: String = "InstanceType=OneSix\nname=$dir\n",
        pack: String? = fabricPack("26.2", "0.19.5"),
        gameFolder: String = "minecraft",
        instancesDir: Path = root.resolve("instances"),
    ): Path {
        val d = instancesDir.resolve(dir).createDirectories()
        d.resolve("instance.cfg").writeText(cfg)
        pack?.let { d.resolve("mmc-pack.json").writeText(it) }
        d.resolve(gameFolder).resolve("mods").createDirectories()
        return d
    }

    private fun fabricPack(mc: String, loader: String) =
        """
        { "formatVersion": 1, "components": [
          { "uid": "org.lwjgl3", "version": "3.4.1" },
          { "uid": "net.minecraft", "version": "$mc" },
          { "uid": "net.fabricmc.intermediary", "version": "$mc" },
          { "uid": "net.fabricmc.fabric-loader", "version": "$loader" }
        ] }
        """

    @Test
    fun `reads name, versions and mods folder`() {
        val d = instance("26.2", cfg = "[General]\nInstanceType=OneSix\nname=Skyblock 26.2\n")
        val result = PrismScanner(root).scan()

        val i = result.instances.single()
        assertEquals(Launcher.PRISM, i.launcher)
        assertEquals("Skyblock 26.2", i.name)
        assertEquals("26.2", i.minecraftVersion)
        assertEquals(ModLoader.FABRIC, i.loader)
        assertEquals("0.19.5", i.loaderVersion)
        assertEquals(d.resolve("minecraft").resolve("mods"), i.modsDir)
        assertTrue(result.problems.isEmpty())
    }

    @Test
    fun `prefers dot-minecraft when it exists`() {
        val d = instance("old", gameFolder = ".minecraft")
        assertEquals(d.resolve(".minecraft"), PrismScanner(root).scan().instances.single().gameDir)
    }

    @Test
    fun `vanilla and forge instances are tagged, sorted by folder name`() {
        instance("b-vanilla", pack = """{ "components": [ { "uid": "net.minecraft", "version": "26.2" } ] }""")
        instance("a-forge", pack = """{ "components": [ { "uid": "net.minecraft", "version": "1.20.1" }, { "uid": "net.minecraftforge", "version": "47.2.0" } ] }""")
        val loaders = PrismScanner(root).scan().instances.map { it.name to it.loader }
        assertEquals(listOf("a-forge" to ModLoader.FORGE, "b-vanilla" to ModLoader.NONE), loaders)
    }

    @Test
    fun `missing name falls back to folder, missing pack is unknown`() {
        instance("NoName", cfg = "InstanceType=OneSix\n", pack = null)
        val i = PrismScanner(root).scan().instances.single()
        assertEquals("NoName", i.name)
        assertEquals(ModLoader.UNKNOWN, i.loader)
    }

    @Test
    fun `broken pack file is a problem but instance is still listed`() {
        instance("bad", pack = "{ nope")
        val result = PrismScanner(root).scan()
        assertEquals(1, result.instances.size)
        assertEquals(1, result.problems.size)
    }

    @Test
    fun `honours custom InstanceDir and skips folders without instance cfg`() {
        root.createDirectories()
        root.resolve("prismlauncher.cfg").writeText("InstanceDir=my-instances\n")
        instance("one", instancesDir = root.resolve("my-instances"))
        root.resolve("my-instances").resolve("_LAUNCHER_TEMP").createDirectories()
        root.resolve("my-instances").resolve("instgroups.json").writeText("{}")

        assertEquals(listOf("one"), PrismScanner(root).scan().instances.map { it.name })
    }

    @Test
    fun `no prism folder means no instances`() {
        assertEquals(ScanResult.EMPTY, PrismScanner(root).scan())
    }

    @Test
    fun `MultiMC uses the same layout with its own config file`() {
        val mmc = tmp.resolve("MultiMC")
        mmc.createDirectories()
        mmc.resolve("multimc.cfg").writeText("InstanceDir=inst\n")
        instance("m", instancesDir = mmc.resolve("inst"))
        val i = InstanceScanner.multiMc(mmc).scan().instances.single()
        assertEquals(Launcher.MULTIMC, i.launcher)
        assertEquals(ModLoader.FABRIC, i.loader)
    }
}
