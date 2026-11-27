package dev.kovrax.modupdater.core.game

import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.Launcher
import dev.kovrax.modupdater.core.instance.ModLoader
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class RunningGamesTest {
    private fun instance(launcher: Launcher, gameDir: String) =
        Instance(launcher, "x", Path.of(gameDir), Path.of(gameDir, "mods"), "26.2", ModLoader.FABRIC, "0.20.1")

    private val prism = instance(Launcher.PRISM, """C:\Users\me\AppData\Roaming\PrismLauncher\instances\26.2\minecraft""")

    /** Shape of a real Prism launch (2026-11-27), shortened. */
    private val prismCmd = """C:\Users\me\AppData\Roaming\PrismLauncher\java\java-runtime-epsilon\bin\javaw.exe  -Xmx6000m """ +
        "-Djava.library.path=C:/Users/me/AppData/Roaming/PrismLauncher/instances/26.2/natives " +
        "-cp C:/Users/me/AppData/Local/Programs/PrismLauncher/jars/NewLaunch.jar;C:/Users/me/AppData/Roaming/PrismLauncher/libraries/x.jar " +
        "org.prismlauncher.EntryPoint"

    @Test
    fun `Prism game is found by its natives folder, and can be relaunched`() {
        val games = RunningGames.find(prism, listOf(JavaProcess(9080, prismCmd), JavaProcess(1, "java -cp gradle.jar Gradle")))
        assertEquals(listOf(9080L), games.map { it.process.pid })
        assertEquals(
            listOf("""C:\Users\me\AppData\Local\Programs\PrismLauncher\prismlauncher.exe""".replace('\\', java.io.File.separatorChar), "-l", "26.2"),
            games.single().relaunch?.command?.let { listOf(it[0].replace('/', java.io.File.separatorChar)) + it.drop(1) },
        )
    }

    @Test
    fun `a similarly named instance does not match`() {
        val other = instance(Launcher.PRISM, """C:\Users\me\AppData\Roaming\PrismLauncher\instances\26.2-test\minecraft""")
        assertFalse(RunningGames.matches(other, prismCmd))
        val prefix = instance(Launcher.PRISM, """C:\Users\me\AppData\Roaming\PrismLauncher\instances\26\minecraft""")
        assertFalse(RunningGames.matches(prefix, prismCmd))
    }

    @Test
    fun `gameDir launchers match --gameDir, quoted or not, any slash or case`() {
        val modrinth = instance(Launcher.MODRINTH, """C:\Users\me\AppData\Roaming\ModrinthApp\profiles\skyblock fiyr""")
        val cmd = """javaw.exe -cp a.jar net.fabricmc.loader.impl.launch.knot.KnotClient --username Me --gameDir "c:/users/me/appdata/roaming/modrinthapp/profiles/skyblock fiyr" --assetsDir x"""
        assertTrue(RunningGames.matches(modrinth, cmd))
        assertNull(RunningGames.find(modrinth, listOf(JavaProcess(5, cmd))).single().relaunch, "no CLI launch for Modrinth App")

        val vanilla = instance(Launcher.VANILLA, """C:\Users\me\AppData\Roaming\.minecraft""")
        assertTrue(RunningGames.matches(vanilla, """javaw.exe Main --gameDir C:\Users\me\AppData\Roaming\.minecraft --version fabric"""))
        assertFalse(RunningGames.matches(vanilla, """javaw.exe Main --gameDir C:\Users\me\AppData\Roaming\.minecraft-old --version x"""))
    }

    @Test
    fun `CIM json parses one, many or no processes`() {
        assertEquals(listOf(JavaProcess(1, "a")), WindowsGameProcesses.parse("""{"ProcessId":1,"CommandLine":"a"}"""))
        assertEquals(2, WindowsGameProcesses.parse("""[{"ProcessId":1,"CommandLine":"a"},{"ProcessId":2,"CommandLine":"b"}]""").size)
        assertEquals(emptyList(), WindowsGameProcesses.parse(""))
        assertEquals(1, WindowsGameProcesses.parse("#< CLIXML\r\n[{\"ProcessId\":1,\"CommandLine\":\"a\"}]").size, "PowerShell junk before the JSON")
        assertEquals(emptyList(), WindowsGameProcesses.parse("""{"ProcessId":3,"CommandLine":null}"""))
    }
}
