package dev.kovrax.modupdater.core.game

import dev.kovrax.modupdater.core.CoreJson
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.Launcher
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.TimeUnit
import kotlin.io.path.Path
import kotlin.io.path.isRegularFile
import kotlin.io.path.name

/** A running Java process and its full command line. */
data class JavaProcess(val pid: Long, val commandLine: String)

/** How to start an instance again after we closed it; null when the launcher has no such command. */
data class Relaunch(val command: List<String>)

/** Minecraft running for one instance. */
data class RunningGame(val process: JavaProcess, val relaunch: Relaunch?)

/** The OS side: list Java processes, ask one to close, wait for it. Faked in tests. */
interface GameProcesses {
    fun javaProcesses(): List<JavaProcess>

    /** Asks the window to close, like clicking X — never a force kill. True when the request was sent. */
    fun requestClose(pid: Long): Boolean

    /** True when [pid] has exited within [timeout]. */
    fun awaitExit(pid: Long, timeout: Duration): Boolean

    fun start(relaunch: Relaunch): Boolean
}

/**
 * Finds Minecraft running for an instance by its command line. Launchers put the instance folder on
 * it: `--gameDir <dir>` (vanilla, Modrinth App, CurseForge, ATLauncher) or, for Prism/MultiMC (which
 * pass the game dir on stdin), `-Djava.library.path=<instance>/natives`. Verified on a real Prism
 * launch 2026-11-27.
 */
object RunningGames {
    fun find(instance: Instance, processes: List<JavaProcess>): List<RunningGame> =
        processes.filter { matches(instance, it.commandLine) }.map { RunningGame(it, relaunchFor(instance, it.commandLine)) }

    internal fun matches(instance: Instance, commandLine: String): Boolean {
        val cmd = norm(commandLine)
        return folders(instance).any { dir ->
            var i = cmd.indexOf(dir)
            while (i >= 0) {
                val after = cmd.getOrNull(i + dir.length)
                if (after == null || after == '/' || after == '"' || after == '\'' || after.isWhitespace()) return@any true
                i = cmd.indexOf(dir, i + 1)
            }
            false
        }
    }

    /** The game dir, plus the instance root for launchers that keep the game in `<instance>/minecraft`. */
    private fun folders(instance: Instance): List<String> {
        val game = instance.gameDir.toAbsolutePath().normalize()
        val dirs = mutableListOf(game)
        if (instance.launcher == Launcher.PRISM || instance.launcher == Launcher.MULTIMC) game.parent?.let(dirs::add)
        return dirs.map { norm(it.toString()).trimEnd('/') }
    }

    private fun norm(s: String) = s.replace('\\', '/').lowercase()

    /**
     * Prism and MultiMC can start one instance from the command line (`-l <instance folder name>`);
     * the launcher's folder is on the game's classpath (`<launcher>/jars/NewLaunch.jar`). Other
     * launchers have no supported way, so the user starts the game themselves.
     */
    internal fun relaunchFor(instance: Instance, commandLine: String): Relaunch? {
        val exeName = when (instance.launcher) {
            Launcher.PRISM -> "prismlauncher.exe"
            Launcher.MULTIMC -> "MultiMC.exe"
            else -> return null
        }
        val id = instance.gameDir.toAbsolutePath().normalize().parent?.name ?: return null
        val jar = Regex("""([^;"\s]+)[/\\]jars[/\\]NewLaunch\.jar""", RegexOption.IGNORE_CASE).find(commandLine) ?: return null
        val exe = Path(jar.groupValues[1]).resolve(exeName)
        return Relaunch(listOf(exe.toString(), "-l", id))
    }
}

/** Windows: process list from CIM (Java's own `ProcessHandle` has no arguments on Windows), close via `taskkill` without `/F`. */
class WindowsGameProcesses : GameProcesses {
    override fun javaProcesses(): List<JavaProcess> {
        val script = "\$ProgressPreference = 'SilentlyContinue';[Console]::OutputEncoding = [Text.Encoding]::UTF8; " +
            "Get-CimInstance Win32_Process -Filter \"Name like 'java%'\" | " +
            "Select-Object ProcessId,CommandLine | ConvertTo-Json -Compress"
        // -EncodedCommand: Java's Windows argument quoting mangles the embedded quotes of a plain -Command.
        val encoded = java.util.Base64.getEncoder().encodeToString(script.toByteArray(Charsets.UTF_16LE))
        val text = run(listOf("powershell.exe", "-NoProfile", "-NonInteractive", "-EncodedCommand", encoded), Duration.ofSeconds(15))
            ?: return emptyList()
        return parse(text)
    }

    override fun requestClose(pid: Long): Boolean =
        run(listOf("taskkill.exe", "/PID", pid.toString()), Duration.ofSeconds(10)) != null

    override fun awaitExit(pid: Long, timeout: Duration): Boolean {
        val handle = ProcessHandle.of(pid).orElse(null) ?: return true
        return try {
            handle.onExit().get(timeout.toMillis(), TimeUnit.MILLISECONDS)
            true
        } catch (_: java.util.concurrent.TimeoutException) {
            !handle.isAlive
        }
    }

    override fun start(relaunch: Relaunch): Boolean {
        if (!Path(relaunch.command.first()).isRegularFile()) return false
        return runCatching { ProcessBuilder(relaunch.command).redirectErrorStream(true).redirectOutput(ProcessBuilder.Redirect.DISCARD).start() }.isSuccess
    }

    private fun run(command: List<String>, timeout: Duration): String? = runCatching {
        val out = Files.createTempFile("modupdater", ".txt")
        try {
            // stderr discarded: PowerShell writes its progress stream there as "#< CLIXML" junk.
            val p = ProcessBuilder(command).redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(out.toFile()).start()
            if (!p.waitFor(timeout.toMillis(), TimeUnit.MILLISECONDS)) {
                p.destroy()
                return null
            }
            if (p.exitValue() != 0) return null
            String(Files.readAllBytes(out), Charsets.UTF_8) // lenient: bad bytes become U+FFFD instead of throwing
        } finally {
            Files.deleteIfExists(out)
        }
    }.getOrNull()

    internal companion object {
        /** ConvertTo-Json gives an object for one process, an array for several, nothing for none. */
        fun parse(text: String): List<JavaProcess> {
            // Skip anything before the JSON (BOM, "#< CLIXML" lines).
            val start = text.indexOfFirst { it == '[' || it == '{' }
            if (start < 0) return emptyList()
            val root = runCatching { CoreJson.parseToJsonElement(text.substring(start).trim()) }.getOrNull() ?: return emptyList()
            val items = when (root) {
                is JsonArray -> root.mapNotNull { it as? JsonObject }
                is JsonObject -> listOf(root)
                else -> emptyList()
            }
            return items.mapNotNull { o ->
                val pid = (o["ProcessId"] as? JsonPrimitive)?.longOrNull ?: return@mapNotNull null
                val cmd = (o["CommandLine"] as? JsonPrimitive)?.contentOrNull ?: return@mapNotNull null
                JavaProcess(pid, cmd)
            }
        }
    }
}
