package dev.kovrax.modupdater.cli

import dev.kovrax.modupdater.core.check.CheckReport
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.InstanceChecker
import dev.kovrax.modupdater.core.conflict.CheckedMod
import dev.kovrax.modupdater.core.conflict.ConflictChecker
import dev.kovrax.modupdater.core.game.RunningGames
import dev.kovrax.modupdater.core.game.WindowsGameProcesses
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.InstanceScanner
import dev.kovrax.modupdater.core.instance.ModLoader
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.mod.ModReader
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.SourceError
import kotlinx.coroutines.runBlocking
import kotlin.system.exitProcess

private const val USAGE = """Usage:
  modupdater instances              List every instance found on this PC
  modupdater check <number|name>    Show current vs latest for each mod (read-only)
      --beta                        Include beta versions
  modupdater conflicts <number|name>  List duplicates, missing deps, breaks (offline, read-only)
  modupdater running                List instances whose game is running now (read-only)
Env: GITHUB_TOKEN (optional) raises GitHub's limit from 60 to 5000 requests/hour."""

fun main(args: Array<String>) {
    val beta = "--beta" in args
    val rest = args.filterNot { it == "--beta" }
    val code = when (rest.firstOrNull()) {
        "instances" -> listInstances()
        "running" -> listRunning()
        "conflicts" -> rest.getOrNull(1)?.let { conflicts(it) } ?: usage()
        "check" -> rest.getOrNull(1)?.let { runBlocking { check(it, if (beta) Channel.BETA else Channel.STABLE) } }
            ?: usage()
        else -> usage()
    }
    exitProcess(code)
}

private fun listRunning(): Int {
    val processes = WindowsGameProcesses().javaProcesses()
    val running = scan().flatMap { i -> RunningGames.find(i, processes).map { i to it } }
    if (running.isEmpty()) println("No game running.")
    running.forEach { (i, g) ->
        println("pid %-7d %s (%s)  relaunch: %s".format(g.process.pid, i.name, i.launcher.displayName, g.relaunch?.command?.joinToString(" ") ?: "-"))
    }
    return 0
}

private fun usage(): Int {
    println(USAGE)
    return 2
}

private fun scan(): List<Instance> {
    val result = InstanceScanner.forThisMachine().scan()
    result.problems.forEach { System.err.println("! ${it.path}: ${it.reason}") }
    return result.instances
}

private fun listInstances(): Int {
    val instances = scan()
    if (instances.isEmpty()) println("No instances found.")
    instances.forEachIndexed { i, it ->
        println("%3d  %-28s %-18s MC %-8s %s %s".format(
            i + 1, it.name.take(28), it.launcher.displayName, it.minecraftVersion ?: "?", it.loader, it.loaderVersion ?: "",
        ))
    }
    return 0
}

private fun pick(which: String): Instance? {
    val instances = scan()
    return which.toIntOrNull()?.let { instances.getOrNull(it - 1) }
        ?: instances.firstOrNull { it.name.equals(which, ignoreCase = true) }
        ?: run {
            System.err.println("No instance \"$which\". Run `modupdater instances` to see the list.")
            null
        }
}

private fun conflicts(which: String): Int {
    val instance = pick(which) ?: return 1
    println("${instance.name} — MC ${instance.minecraftVersion ?: "?"}, ${instance.loader} ${instance.loaderVersion ?: "?"}")
    val mods = ModReader.readFolder(instance.modsDir).mapNotNull { (it as? ModReadResult.Success)?.mod }
    val loader = instance.loaderVersion.takeIf { instance.loader == ModLoader.FABRIC }
    val found = ConflictChecker.check(mods.map(CheckedMod::of), instance.minecraftVersion, loader)
    println("${mods.size} mods, ${mods.sumOf { it.metadata.nested.size }} nested")
    if (found.isEmpty()) println("No conflicts.")
    found.forEach { println("[${it.severity.name.lowercase()}] ${it.message}  (${it.files.joinToString(", ")})") }
    return 0
}

private suspend fun check(which: String, channel: Channel): Int {
    val instance = pick(which) ?: return 1
    println("${instance.name} — ${instance.launcher.displayName}, MC ${instance.minecraftVersion ?: "?"}, ${instance.loader}, ${channel.name.lowercase()}")
    println(instance.modsDir)

    val result = InstanceChecker.create(githubToken = System.getenv("GITHUB_TOKEN")?.takeIf { it.isNotBlank() })
        .check(instance, channel)
    result.readFailures.forEach { System.err.println("! ${it.path.fileName}: ${it.reason}") }
    result.knownListProblems.forEach { System.err.println("! known-mods.json: $it") }
    result.identifyProblems.forEach { System.err.println("! identify: ${describe(it)}") }
    val report = result.report
    print(report)
    return 0
}

private fun print(report: CheckReport) {
    report.skippedReason?.let {
        println("Skipped: $it")
        return
    }
    println()
    println("%-30s %-26s %-26s %-8s %s".format("Mod", "Installed", "Latest", "Source", "Status"))
    for (c in report.mods.sortedWith(compareBy({ order(it.status) }, { it.mod.metadata.displayName.lowercase() }))) {
        println("%-30s %-26s %-26s %-8s %s".format(
            c.mod.metadata.displayName.take(30),
            c.currentVersion.take(26),
            c.latest?.versionNumber?.take(26) ?: "-",
            c.latest?.source?.name?.lowercase() ?: "-",
            label(c.status) + c.needsMinecraft?.let { " (needs MC $it)" }.orEmpty() +
                c.newestMinecraft?.let { " (newest build: MC $it)" }.orEmpty() + c.errors.takeIf { it.isNotEmpty() }?.joinToString("; ", " (", ")") { describe(it) }.orEmpty(),
        ))
    }
    val counts = report.mods.groupingBy { it.status }.eachCount()
    println()
    println(CheckStatus.entries.filter { it in counts }.joinToString(" · ") { "${counts[it]} ${label(it)}" })
}

private fun order(s: CheckStatus) = when (s) {
    CheckStatus.INCOMPATIBLE -> 0
    CheckStatus.UPDATE_AVAILABLE -> 1
    CheckStatus.FAILED -> 2
    CheckStatus.NO_COMPATIBLE_VERSION -> 3
    CheckStatus.UNKNOWN -> 4
    CheckStatus.UP_TO_DATE -> 5
}

private fun label(s: CheckStatus) = when (s) {
    CheckStatus.UP_TO_DATE -> "up to date"
    CheckStatus.UPDATE_AVAILABLE -> "update"
    CheckStatus.NO_COMPATIBLE_VERSION -> "no fit"
    CheckStatus.UNKNOWN -> "unknown"
    CheckStatus.FAILED -> "failed"
    CheckStatus.INCOMPATIBLE -> "incompatible"
}

private fun describe(e: SourceError) = when (e) {
    is SourceError.Network -> "network: ${e.message}"
    is SourceError.RateLimited -> "rate limited" + (e.retryAfterSeconds?.let { ", retry in ${it}s" } ?: "")
    is SourceError.Http -> "HTTP ${e.status}"
    is SourceError.BadResponse -> "bad response: ${e.message}"
    is SourceError.Unsupported -> e.message
}
