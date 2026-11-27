package dev.kovrax.modupdater.cli

import dev.kovrax.modupdater.core.AppInfo
import dev.kovrax.modupdater.core.check.CheckReport
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.UpdateChecker
import dev.kovrax.modupdater.core.identify.KnownModsList
import dev.kovrax.modupdater.core.identify.KnownModsLoad
import dev.kovrax.modupdater.core.identify.ModIdentifier
import dev.kovrax.modupdater.core.instance.Instance
import dev.kovrax.modupdater.core.instance.InstanceScanner
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.mod.ModReader
import dev.kovrax.modupdater.core.source.Channel
import dev.kovrax.modupdater.core.source.FileResponseCache
import dev.kovrax.modupdater.core.source.GitHubSource
import dev.kovrax.modupdater.core.source.ModrinthSource
import dev.kovrax.modupdater.core.source.SourceError
import kotlinx.coroutines.runBlocking
import kotlin.io.path.Path
import kotlin.system.exitProcess

private const val USAGE = """Usage:
  modupdater instances              List every instance found on this PC
  modupdater check <number|name>    Show current vs latest for each mod (read-only)
      --beta                        Include beta versions
Env: GITHUB_TOKEN (optional) raises GitHub's limit from 60 to 5000 requests/hour."""

fun main(args: Array<String>) {
    val beta = "--beta" in args
    val rest = args.filterNot { it == "--beta" }
    val code = when (rest.firstOrNull()) {
        "instances" -> listInstances()
        "check" -> rest.getOrNull(1)?.let { runBlocking { check(it, if (beta) Channel.BETA else Channel.STABLE) } }
            ?: usage()
        else -> usage()
    }
    exitProcess(code)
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

private suspend fun check(which: String, channel: Channel): Int {
    val instances = scan()
    val instance = which.toIntOrNull()?.let { instances.getOrNull(it - 1) }
        ?: instances.firstOrNull { it.name.equals(which, ignoreCase = true) }
        ?: run {
            System.err.println("No instance \"$which\". Run `modupdater instances` to see the list.")
            return 1
        }
    println("${instance.name} — ${instance.launcher.displayName}, MC ${instance.minecraftVersion ?: "?"}, ${instance.loader}, ${channel.name.lowercase()}")
    println(instance.modsDir)

    val read = ModReader.readFolder(instance.modsDir)
    val mods = read.filterIsInstance<ModReadResult.Success>().map { it.mod }
    read.filterIsInstance<ModReadResult.Failed>().forEach { System.err.println("! ${it.path.fileName}: ${it.reason}") }

    val known = when (val k = KnownModsList.bundled()) {
        is KnownModsLoad.Ok -> k.knownMods.also { k.problems.forEach { p -> System.err.println("! known-mods.json $p") } }
        is KnownModsLoad.Failed -> null.also { System.err.println("! known-mods.json: ${k.reason}") }
    }
    val modrinth = ModrinthSource()
    val github = GitHubSource(
        cache = FileResponseCache(cacheDir()),
        token = System.getenv("GITHUB_TOKEN")?.takeIf { it.isNotBlank() },
    )
    val identifier = if (known != null) ModIdentifier(known, modrinth) else ModIdentifier(modrinth = modrinth)
    val idReport = identifier.identify(mods)
    idReport.problems.forEach { System.err.println("! identify: ${describe(it)}") }

    val report = UpdateChecker(github, modrinth).check(instance, idReport.mods, channel)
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
            label(c.status) + c.errors.takeIf { it.isNotEmpty() }?.joinToString("; ", " (", ")") { describe(it) }.orEmpty(),
        ))
    }
    val counts = report.mods.groupingBy { it.status }.eachCount()
    println()
    println(CheckStatus.entries.filter { it in counts }.joinToString(" · ") { "${counts[it]} ${label(it)}" })
}

private fun order(s: CheckStatus) = when (s) {
    CheckStatus.UPDATE_AVAILABLE -> 0
    CheckStatus.FAILED -> 1
    CheckStatus.NO_COMPATIBLE_VERSION -> 2
    CheckStatus.UNKNOWN -> 3
    CheckStatus.UP_TO_DATE -> 4
}

private fun label(s: CheckStatus) = when (s) {
    CheckStatus.UP_TO_DATE -> "up to date"
    CheckStatus.UPDATE_AVAILABLE -> "update"
    CheckStatus.NO_COMPATIBLE_VERSION -> "no fit"
    CheckStatus.UNKNOWN -> "unknown"
    CheckStatus.FAILED -> "failed"
}

private fun describe(e: SourceError) = when (e) {
    is SourceError.Network -> "network: ${e.message}"
    is SourceError.RateLimited -> "rate limited" + (e.retryAfterSeconds?.let { ", retry in ${it}s" } ?: "")
    is SourceError.Http -> "HTTP ${e.status}"
    is SourceError.BadResponse -> "bad response: ${e.message}"
    is SourceError.Unsupported -> e.message
}

/** `%LOCALAPPDATA%/SkyblockModUpdater/cache/github`, so repeat runs don't spend GitHub's 60/hour. */
private fun cacheDir() = (System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::Path)
    ?: Path(System.getProperty("user.home"), "AppData", "Local"))
    .resolve(AppInfo.NAME).resolve("cache").resolve("github")
