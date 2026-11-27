package dev.kovrax.modupdater.core.instance

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Files
import java.nio.file.Path
import java.sql.DriverManager
import kotlin.io.path.createDirectories
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class OtherLaunchersTest {
    @TempDir
    lateinit var tmp: Path

    // ---------- Modrinth App ----------

    private fun modrinthDb(dir: Path, vararg sql: String) {
        dir.createDirectories()
        DriverManager.getConnection("jdbc:sqlite:${dir.resolve("app.db").toAbsolutePath()}").use { c ->
            c.createStatement().use { st -> sql.forEach(st::execute) }
        }
    }

    private val newSchema = arrayOf(
        "CREATE TABLE settings (custom_dir TEXT NULL)",
        "CREATE TABLE instances (id TEXT, path TEXT, applied_content_set_id TEXT, name TEXT)",
        "CREATE TABLE instance_content_sets (id TEXT, instance_id TEXT, game_version TEXT, loader TEXT, loader_version TEXT)",
    )

    @Test
    fun `modrinth new schema`() {
        val dir = tmp.resolve("ModrinthApp")
        modrinthDb(
            dir, *newSchema,
            "INSERT INTO settings VALUES (NULL)",
            "INSERT INTO instances VALUES ('i1', 'Skyblock', 'c1', 'Skyblock')",
            "INSERT INTO instance_content_sets VALUES ('c1', 'i1', '26.2', 'fabric', '0.20.1')",
            "INSERT INTO instances VALUES ('i2', 'Plain', 'c2', 'A plain one')",
            "INSERT INTO instance_content_sets VALUES ('c2', 'i2', '26.2', 'vanilla', NULL)",
        )
        val before = Files.readAllBytes(dir.resolve("app.db"))

        val result = ModrinthScanner(dir).scan()

        assertTrue(result.problems.isEmpty(), result.problems.toString())
        val (plain, sb) = result.instances
        assertEquals("A plain one", plain.name)
        assertEquals(ModLoader.NONE, plain.loader)
        assertEquals(Launcher.MODRINTH, sb.launcher)
        assertEquals("26.2", sb.minecraftVersion)
        assertEquals(ModLoader.FABRIC, sb.loader)
        assertEquals("0.20.1", sb.loaderVersion)
        assertEquals(dir.resolve("profiles").resolve("Skyblock").resolve("mods"), sb.modsDir)
        assertTrue(before.contentEquals(Files.readAllBytes(dir.resolve("app.db"))), "app.db must not change")
    }

    @Test
    fun `modrinth legacy schema and custom dir`() {
        val dir = tmp.resolve("ModrinthApp")
        val custom = tmp.resolve("elsewhere")
        modrinthDb(
            dir,
            "CREATE TABLE settings (custom_dir TEXT NULL)",
            "CREATE TABLE profiles (path TEXT, name TEXT, game_version TEXT, mod_loader TEXT, mod_loader_version TEXT)",
            "INSERT INTO settings VALUES ('${custom.toAbsolutePath().toString().replace("'", "''")}')",
            "INSERT INTO profiles VALUES ('old', 'Old', '1.21.11', 'quilt', '0.29.0')",
        )
        val i = ModrinthScanner(dir).scan().instances.single()
        assertEquals(ModLoader.QUILT, i.loader)
        assertEquals(custom.toAbsolutePath().resolve("profiles").resolve("old"), i.gameDir)
    }

    @Test
    fun `modrinth unreadable db is a problem`() {
        val dir = tmp.resolve("ModrinthApp").createDirectories()
        dir.resolve("app.db").writeText("not sqlite")
        val result = ModrinthScanner(dir).scan()
        assertTrue(result.instances.isEmpty())
        assertEquals(1, result.problems.size)
    }

    // ---------- CurseForge ----------

    private fun cfInstance(name: String, json: String): Path {
        val d = tmp.resolve("Instances").resolve(name).createDirectories()
        d.resolve("minecraftinstance.json").writeText(json)
        return d
    }

    @Test
    fun `curseforge fabric and vanilla instances`() {
        val d = cfInstance(
            "SB",
            """{ "name": "Skyblock Pack", "gameVersion": "1.21.4",
                 "baseModLoader": { "name": "fabric-0.16.10-1.21.4", "forgeVersion": "0.16.10", "minecraftVersion": "1.21.4", "type": 4 },
                 "installedAddons": [] }""",
        )
        cfInstance("Van", """{ "name": "Vanilla", "gameVersion": "26.2", "baseModLoader": null }""")

        val result = CurseForgeScanner(tmp.resolve("Instances")).scan()

        val (sb, van) = result.instances
        assertEquals("Skyblock Pack", sb.name)
        assertEquals(ModLoader.FABRIC, sb.loader)
        assertEquals("0.16.10", sb.loaderVersion)
        assertEquals("1.21.4", sb.minecraftVersion)
        assertEquals(d.resolve("mods"), sb.modsDir)
        assertEquals(ModLoader.NONE, van.loader)
        assertEquals("26.2", van.minecraftVersion)
    }

    @Test
    fun `curseforge neoforge and broken file`() {
        cfInstance("Neo", """{ "name": "N", "baseModLoader": { "name": "neoforge-21.1.80", "forgeVersion": "21.1.80", "minecraftVersion": "1.21.1" } }""")
        cfInstance("Bad", "{ oops")
        val result = CurseForgeScanner(tmp.resolve("Instances")).scan()
        assertEquals(ModLoader.NEOFORGE, result.instances.single().loader)
        assertEquals(1, result.problems.size)
    }

    // ---------- ATLauncher ----------

    @Test
    fun `atlauncher instances`() {
        val root = tmp.resolve("ATLauncher")
        val d = root.resolve("instances").resolve("SkyblockPack").createDirectories()
        d.resolve("instance.json").writeText(
            """{ "id": "26.2", "launcher": { "name": "Skyblock Pack", "loaderVersion": { "version": "0.20.1", "rawVersion": "0.20.1", "type": "Fabric" } } }""",
        )
        val v = root.resolve("instances").resolve("Vanilla").createDirectories()
        v.resolve("instance.json").writeText("""{ "id": "1.21.11", "launcher": { "name": "Vanilla" } }""")
        root.resolve("instances").resolve("junk").createDirectories()

        val (sb, van) = AtLauncherScanner(root).scan().instances
        assertEquals("Skyblock Pack", sb.name)
        assertEquals(ModLoader.FABRIC, sb.loader)
        assertEquals("0.20.1", sb.loaderVersion)
        assertEquals("26.2", sb.minecraftVersion)
        assertEquals(d.resolve("mods"), sb.modsDir)
        assertEquals(ModLoader.NONE, van.loader)
    }

    // ---------- All together ----------

    @Test
    fun `forThisMachine finds every launcher at its default path`() {
        val appData = tmp.resolve("AppData")
        val home = tmp.resolve("home")
        appData.resolve(".minecraft").resolve("mods").createDirectories()
        appData.resolve("PrismLauncher").resolve("instances").resolve("p").createDirectories()
            .resolve("instance.cfg").writeText("name=p\n")
        modrinthDb(
            appData.resolve("ModrinthApp"), *newSchema,
            "INSERT INTO instances VALUES ('i1', 'm', 'c1', 'm')",
            "INSERT INTO instance_content_sets VALUES ('c1', 'i1', '26.2', 'fabric', '0.20.1')",
        )
        home.resolve("curseforge/minecraft/Instances/c").createDirectories()
            .resolve("minecraftinstance.json").writeText("""{ "name": "c" }""")
        appData.resolve("ATLauncher/instances/a").createDirectories()
            .resolve("instance.json").writeText("""{ "id": "26.2" }""")

        val result = InstanceScanner.forThisMachine(appData, home, appData.resolve("ModrinthApp")).scan()

        assertTrue(result.problems.isEmpty(), result.problems.toString())
        assertEquals(
            listOf(Launcher.VANILLA, Launcher.PRISM, Launcher.MODRINTH, Launcher.CURSEFORGE, Launcher.ATLAUNCHER),
            result.instances.map { it.launcher },
        )
    }

    @Test
    fun `loader names from launchers`() {
        assertEquals(ModLoader.FABRIC, ModLoader.fromName("Fabric"))
        assertEquals(ModLoader.FABRIC, ModLoader.fromName("legacyfabric"))
        assertEquals(ModLoader.NEOFORGE, ModLoader.fromName("NeoForge"))
        assertEquals(ModLoader.NONE, ModLoader.fromName("vanilla"))
        assertEquals(ModLoader.UNKNOWN, ModLoader.fromName(null))
        assertEquals(ModLoader.UNKNOWN, ModLoader.fromName("paper"))
    }
}
