package dev.kovrax.modupdater.core.update

import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.backup.BackupManager
import dev.kovrax.modupdater.core.backup.BackupResult
import dev.kovrax.modupdater.core.backup.Snapshot
import dev.kovrax.modupdater.core.check.CheckStatus
import dev.kovrax.modupdater.core.check.ModCheck
import dev.kovrax.modupdater.core.conflict.CheckedMod
import dev.kovrax.modupdater.core.conflict.PlannedChange
import dev.kovrax.modupdater.core.conflict.UpdateConflicts
import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.FileHashes
import dev.kovrax.modupdater.core.mod.Hashing
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.mod.ModReader
import dev.kovrax.modupdater.core.source.ModVersion
import dev.kovrax.modupdater.core.source.VersionFile
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import kotlin.io.path.deleteIfExists
import kotlin.io.path.exists
import kotlin.io.path.name

/** One mod to update: the installed jar and the version to put in its place. */
data class PlannedUpdate(val check: ModCheck, val target: ModVersion) {
    val name: String get() = check.mod.metadata.displayName
}

/** Every mod in [checks] with an update (or a fix for an incompatible jar) and a file to download. */
fun planUpdates(checks: List<ModCheck>): List<PlannedUpdate> = checks
    .filter { (it.status == CheckStatus.UPDATE_AVAILABLE || it.status == CheckStatus.INCOMPATIBLE) && it.latest?.primaryFile != null }
    .map { PlannedUpdate(it, it.latest!!) }

enum class UpdateStage {
    DOWNLOAD, VERIFY,
    /** Held back: installing it would add a blocking conflict (missing dep, breaks, duplicate…). */
    CONFLICT,
    BACKUP, SWAP,
}

sealed interface ModUpdateOutcome {
    /** [newJar] is in `mods/`, the old jar is in the snapshot. */
    data class Updated(val newJar: Path) : ModUpdateOutcome

    /** Old jar left untouched. */
    data class Failed(val stage: UpdateStage, val reason: String) : ModUpdateOutcome
}

data class ModUpdateResult(val update: PlannedUpdate, val outcome: ModUpdateOutcome)

data class UpdateReport(
    /** Null when nothing reached the swap step (no snapshot was made). */
    val snapshot: Snapshot?,
    val results: List<ModUpdateResult>,
    /** Problems that aren't about one mod (pruning old snapshots...). */
    val problems: List<String> = emptyList(),
) {
    val updated: List<ModUpdateResult> get() = results.filter { it.outcome is ModUpdateOutcome.Updated }
    val failed: List<ModUpdateResult> get() = results.filter { it.outcome is ModUpdateOutcome.Failed }
}

data class UpdateProgress(val stage: UpdateStage, val done: Int, val total: Int)

/**
 * Applies planned updates to one `mods/` folder (`docs/flows/update-flow.md`, after the user confirms):
 *
 * 1. Download every new jar to `mods-backup/.download/` (same drive as `mods/`, outside it).
 * 2. Verify each one: published hash when there is one (SHA-512 → SHA-1 → SHA-256), size, and that it
 *    reads as a Fabric mod with the same mod id, and its `depends.minecraft` allows the instance's MC version.
 *    Then hold back any that would add a blocking conflict to the folder (`UpdateConflicts`).
 * 3. One snapshot of the jars that passed — `mods/` is untouched until here, so an offline run changes nothing.
 * 4. Swap each: move the new jar in, then delete the old one. If the old one can't be deleted
 *    (Minecraft running?) the new jar is taken out again and the old one stays.
 * 5. Prune old snapshots.
 */
class Updater(
    private val backups: BackupManager = BackupManager(),
    private val http: HttpClient = CoreHttp.client,
    private val parallelDownloads: Int = 4,
    private val maxJarBytes: Long = 256L shl 20,
) {
    suspend fun apply(
        modsDir: Path,
        /** The instance's MC version; a downloaded jar whose `depends.minecraft` excludes it is refused. */
        minecraftVersion: String?,
        updates: List<PlannedUpdate>,
        /** The instance's Fabric loader version, for `depends.fabricloader`; null skips that check. */
        fabricLoader: String? = null,
        onProgress: (UpdateProgress) -> Unit = {},
    ): UpdateReport {
        val mods = modsDir.toAbsolutePath().normalize()
        val results = linkedMapOf<PlannedUpdate, ModUpdateOutcome>()
        fun fail(u: PlannedUpdate, stage: UpdateStage, reason: String) {
            results[u] = ModUpdateOutcome.Failed(stage, reason)
        }

        val names = updates.map { it.target.primaryFile?.fileName }
        updates.forEach { u ->
            val file = u.target.primaryFile
            when {
                file == null -> fail(u, UpdateStage.DOWNLOAD, "no file to download")
                !isSafeFileName(file.fileName) -> fail(u, UpdateStage.DOWNLOAD, "unsafe file name \"${file.fileName}\"")
                names.count { it.equals(file.fileName, ignoreCase = true) } > 1 ->
                    fail(u, UpdateStage.DOWNLOAD, "another update has the same file name ${file.fileName}")
                u.check.mod.path.toAbsolutePath().normalize().parent != mods ->
                    fail(u, UpdateStage.DOWNLOAD, "${u.check.mod.path.name} is not in $mods")
            }
        }

        val downloadDir = backups.backupRoot(mods).resolve(DOWNLOAD_DIR)
        try {
            // 1 + 2: download and verify in parallel.
            Files.createDirectories(downloadDir)
            val todo = updates.filter { it !in results }
            var done = 0
            onProgress(UpdateProgress(UpdateStage.DOWNLOAD, 0, todo.size))
            val gate = Semaphore(parallelDownloads.coerceAtLeast(1))
            val fetched: List<Triple<PlannedUpdate, Path, FabricModMetadata>> = coroutineScope {
                todo.map { u ->
                    async {
                        gate.withPermit {
                            val r = fetch(u, downloadDir, minecraftVersion)
                            synchronized(results) {
                                done++
                                onProgress(UpdateProgress(UpdateStage.DOWNLOAD, done, todo.size))
                            }
                            r
                        }
                    }
                }.awaitAll()
            }.mapNotNull { (u, r) ->
                when (r) {
                    is Fetch.Ok -> Triple(u, r.file, r.metadata)
                    is Fetch.Err -> null.also { fail(u, r.stage, r.reason) }
                }
            }

            // 2b: hold back any update that would add a blocking conflict to the folder.
            val current = ModReader.readFolder(mods).mapNotNull { (it as? ModReadResult.Success)?.mod?.let(CheckedMod::of) }
            val changes = fetched.map { (u, _, meta) ->
                PlannedChange(CheckedMod.of(u.check.mod), CheckedMod(u.target.primaryFile!!.fileName, meta))
            }
            val held = UpdateConflicts.holdBack(current, changes, minecraftVersion, fabricLoader)
            held.forEach { (i, c) -> fail(fetched[i].first, UpdateStage.CONFLICT, "held back: ${c.message}") }
            val downloaded = fetched.filterIndexed { i, _ -> i !in held }.map { (u, file, _) -> u to file }
            if (downloaded.isEmpty()) return UpdateReport(null, updates.map { ModUpdateResult(it, results.getValue(it)) })

            // 3: snapshot of every jar about to be replaced.
            onProgress(UpdateProgress(UpdateStage.BACKUP, 0, 1))
            var snapshot = when (val b = backups.create(mods, downloaded.map { it.first.check.mod.path })) {
                is BackupResult.Ok -> b.value
                is BackupResult.Failed -> {
                    downloaded.forEach { (u, _) -> fail(u, UpdateStage.BACKUP, b.reason) }
                    return UpdateReport(null, updates.map { ModUpdateResult(it, results.getValue(it)) })
                }
            }
            onProgress(UpdateProgress(UpdateStage.BACKUP, 1, 1))

            // 4: swap one by one.
            downloaded.forEachIndexed { i, (u, file) ->
                onProgress(UpdateProgress(UpdateStage.SWAP, i, downloaded.size))
                when (val s = swap(mods.resolve(u.target.primaryFile!!.fileName), u.check.mod.path, file)) {
                    is Swap.Ok -> {
                        results[u] = ModUpdateOutcome.Updated(s.newJar)
                        when (val r = backups.recordAdded(snapshot, s.newJar)) {
                            is BackupResult.Ok -> snapshot = r.value
                            // The swap stands; rollback would just leave this jar in place.
                            is BackupResult.Failed -> Unit
                        }
                    }
                    is Swap.Err -> fail(u, UpdateStage.SWAP, s.reason)
                }
            }
            onProgress(UpdateProgress(UpdateStage.SWAP, downloaded.size, downloaded.size))

            // 5: prune.
            val problems = when (val p = backups.prune(mods)) {
                is BackupResult.Ok -> emptyList()
                is BackupResult.Failed -> listOf(p.reason)
            }
            return UpdateReport(snapshot, updates.map { ModUpdateResult(it, results.getValue(it)) }, problems)
        } finally {
            cleanDownloads(downloadDir)
        }
    }

    private sealed interface Fetch {
        data class Ok(val file: Path, val metadata: FabricModMetadata) : Fetch
        data class Err(val stage: UpdateStage, val reason: String) : Fetch
    }

    private suspend fun fetch(u: PlannedUpdate, dir: Path, mc: String?): Pair<PlannedUpdate, Fetch> {
        val file = u.target.primaryFile!!
        val tmp = dir.resolve("${u.check.mod.metadata.id}-${file.fileName}.part")
        val result = try {
            download(file, tmp) ?: verify(u, file, tmp, mc)
        } catch (e: CancellationException) {
            tmp.deleteIfExists()
            throw e
        } catch (e: Exception) {
            Fetch.Err(UpdateStage.DOWNLOAD, e.message ?: e::class.simpleName ?: "download failed")
        }
        if (result is Fetch.Err) tmp.deleteIfExists()
        return u to result
    }

    /** Null on success. */
    private suspend fun download(file: VersionFile, tmp: Path): Fetch.Err? =
        http.prepareGet(file.url) { timeout { requestTimeoutMillis = 5 * 60_000 } }.execute { resp ->
            if (!resp.status.isSuccess()) return@execute Fetch.Err(UpdateStage.DOWNLOAD, "HTTP ${resp.status.value}")
            resp.bodyAsChannel().toInputStream().use { input -> copyLimited(input, tmp) }
        }

    private fun copyLimited(input: InputStream, tmp: Path): Fetch.Err? {
        Files.newOutputStream(tmp).use { out ->
            val buf = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                total += n
                if (total > maxJarBytes) return Fetch.Err(UpdateStage.DOWNLOAD, "file is larger than ${maxJarBytes shr 20} MB")
                out.write(buf, 0, n)
            }
        }
        return null
    }

    private fun verify(u: PlannedUpdate, file: VersionFile, tmp: Path, mc: String?): Fetch {
        val size = Files.size(tmp)
        if (file.sizeBytes > 0 && size != file.sizeBytes) {
            return Fetch.Err(UpdateStage.VERIFY, "size $size, expected ${file.sizeBytes}")
        }
        hashMismatch(file, Hashing.of(tmp))?.let { return Fetch.Err(UpdateStage.VERIFY, it) }
        val wanted = u.check.mod.metadata.id
        return when (val read = ModReader.read(tmp)) {
            is ModReadResult.Success -> {
                val meta = read.mod.metadata
                when {
                    meta.id != wanted -> Fetch.Err(UpdateStage.VERIFY, "downloaded jar is mod \"${meta.id}\", expected \"$wanted\"")
                    // File names and tags can't be trusted to say the MC version; the jar's own metadata can.
                    mc != null && meta.supportsMinecraft(mc) == false ->
                        Fetch.Err(UpdateStage.VERIFY, "built for Minecraft ${meta.minecraftRequirement}, not $mc")
                    else -> Fetch.Ok(tmp, meta)
                }
            }
            is ModReadResult.NotFabricMod -> Fetch.Err(UpdateStage.VERIFY, "downloaded file is not a Fabric mod")
            is ModReadResult.Failed -> Fetch.Err(UpdateStage.VERIFY, "downloaded jar can't be read: ${read.reason}")
        }
    }

    private sealed interface Swap {
        data class Ok(val newJar: Path) : Swap
        data class Err(val reason: String) : Swap
    }

    private fun swap(target: Path, oldJar: Path, downloaded: Path): Swap {
        val old = oldJar.toAbsolutePath().normalize()
        return try {
            if (target == old) {
                // Same file name: replace in one step (the old jar is in the snapshot).
                Files.move(downloaded, target, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
                return Swap.Ok(target)
            }
            if (target.exists()) return Swap.Err("${target.name} already exists in mods")
            Files.move(downloaded, target, StandardCopyOption.ATOMIC_MOVE)
            try {
                Files.delete(old)
            } catch (e: IOException) {
                target.deleteIfExists()
                return Swap.Err("can't remove ${old.name} — is Minecraft running? (${e::class.simpleName})")
            }
            Swap.Ok(target)
        } catch (e: IOException) {
            Swap.Err("can't move the new jar into mods: ${e.message}")
        }
    }

    private fun cleanDownloads(dir: Path) {
        runCatching {
            if (dir.exists()) Files.list(dir).use { s -> s.forEach { it.deleteIfExists() } }
            Files.deleteIfExists(dir)
        }
    }

    companion object {
        const val DOWNLOAD_DIR = ".download"

        /** A plain `*.jar` name: no folders, no `..`, nothing Windows rejects. */
        fun isSafeFileName(name: String): Boolean =
            name.endsWith(".jar", ignoreCase = true) && name.length <= 200 &&
                name.none { it in "/\\:*?\"<>|" || it.code < 32 } && name != ".jar" && !name.startsWith(".")

        /** Null when every published hash matches; otherwise which one didn't. Unpublished hashes are skipped. */
        internal fun hashMismatch(file: VersionFile, got: FileHashes): String? {
            file.sha512?.let { if (!it.equals(got.sha512, ignoreCase = true)) return "SHA-512 doesn't match" }
            file.sha1?.let { if (!it.equals(got.sha1, ignoreCase = true)) return "SHA-1 doesn't match" }
            file.sha256?.let { if (!it.equals(got.sha256, ignoreCase = true)) return "SHA-256 doesn't match" }
            return null
        }
    }
}
