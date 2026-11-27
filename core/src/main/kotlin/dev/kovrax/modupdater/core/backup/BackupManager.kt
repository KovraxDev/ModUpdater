package dev.kovrax.modupdater.core.backup

import dev.kovrax.modupdater.core.CoreJson
import dev.kovrax.modupdater.core.mod.Hashing
import kotlinx.serialization.Serializable
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.io.path.exists
import kotlin.io.path.isDirectory
import kotlin.io.path.isRegularFile
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeText

/** One jar copied into a snapshot, as it was in `mods/`. */
@Serializable
data class BackedUpFile(val fileName: String, val sha1: String, val size: Long)

/** A jar an update put into `mods/`; rollback removes it only while its hash still matches. */
@Serializable
data class AddedFile(val fileName: String, val sha1: String)

/** `snapshot.json` inside each snapshot folder. */
@Serializable
data class SnapshotManifest(
    val schema: Int = SCHEMA,
    /** ISO-8601 instant. */
    val createdAt: String,
    /** Absolute path of the `mods/` folder this snapshot belongs to. */
    val modsDir: String,
    val originals: List<BackedUpFile>,
    val added: List<AddedFile> = emptyList(),
    /** ISO-8601 instant of a finished rollback, null while the snapshot hasn't been rolled back. */
    val rolledBackAt: String? = null,
) {
    companion object {
        const val SCHEMA = 1
    }
}

data class Snapshot(val dir: Path, val manifest: SnapshotManifest) {
    val createdAt: Instant get() = Instant.parse(manifest.createdAt)
    val rolledBack: Boolean get() = manifest.rolledBackAt != null
}

sealed interface BackupResult<out T> {
    data class Ok<T>(val value: T) : BackupResult<T>
    data class Failed(val reason: String) : BackupResult<Nothing>
}

/** What a rollback did. [problems] lists files it left alone on purpose (never overwrites unknown jars). */
data class RollbackReport(
    val restored: List<String>,
    val removed: List<String>,
    val problems: List<String>,
) {
    val complete: Boolean get() = problems.isEmpty()
}

/**
 * Snapshots of the jars an update is about to replace (`docs/flows/update-flow.md` step L, rollback,
 * prune step R). Snapshots live in `mods-backup/<timestamp>/` next to `mods/` — never inside it, the
 * game would load jars left there. Only the touched jars are copied, not the whole folder.
 *
 * Nothing here deletes or overwrites a jar it can't prove is its own: rollback removes an added jar
 * only while its SHA-1 still matches, and skips restoring over a different file of the same name.
 */
class BackupManager(
    private val keep: Int = DEFAULT_KEEP,
    private val clock: Clock = Clock.systemUTC(),
) {
    init {
        require(keep >= 1) { "keep must be at least 1" }
    }

    fun backupRoot(modsDir: Path): Path = modsDir.toAbsolutePath().normalize().resolveSibling(BACKUP_DIR)

    /**
     * Copies [jars] (files in [modsDir]) into a new snapshot and writes its manifest. Call before
     * touching anything in `mods/`. A failure leaves no half snapshot behind.
     */
    fun create(modsDir: Path, jars: List<Path>): BackupResult<Snapshot> {
        val mods = modsDir.toAbsolutePath().normalize()
        jars.forEach { jar ->
            val j = jar.toAbsolutePath().normalize()
            if (j.parent != mods) return BackupResult.Failed("${jar.name} is not in ${mods}")
            if (!j.isRegularFile()) return BackupResult.Failed("${jar.name} not found")
        }
        if (jars.map { it.name }.toSet().size != jars.size) return BackupResult.Failed("same jar listed twice")

        val now = clock.instant()
        val dir = try {
            newSnapshotDir(backupRoot(mods), now)
        } catch (e: IOException) {
            return BackupResult.Failed("can't create backup folder: ${e.message}")
        }
        return try {
            val originals = jars.map { jar ->
                val target = dir.resolve(jar.name)
                Files.copy(jar, target, StandardCopyOption.COPY_ATTRIBUTES)
                val sha1 = Hashing.of(target).sha1
                if (!sha1.equals(Hashing.of(jar).sha1, ignoreCase = true)) throw IOException("copy of ${jar.name} doesn't match")
                BackedUpFile(jar.name, sha1, Files.size(target))
            }
            val manifest = SnapshotManifest(createdAt = now.toString(), modsDir = mods.toString(), originals = originals)
            writeManifest(dir, manifest)
            BackupResult.Ok(Snapshot(dir, manifest))
        } catch (e: IOException) {
            deleteTree(dir)
            BackupResult.Failed("backup failed: ${e.message}")
        }
    }

    /** Records a jar the update put into `mods/`, so rollback can take it out again. */
    fun recordAdded(snapshot: Snapshot, jar: Path): BackupResult<Snapshot> = try {
        val added = AddedFile(jar.name, Hashing.of(jar).sha1)
        val manifest = snapshot.manifest.copy(added = snapshot.manifest.added.filter { it.fileName != added.fileName } + added)
        writeManifest(snapshot.dir, manifest)
        BackupResult.Ok(snapshot.copy(manifest = manifest))
    } catch (e: IOException) {
        BackupResult.Failed("can't record ${jar.name}: ${e.message}")
    }

    /** Snapshots for [modsDir], newest first. Folders without a readable manifest are ignored (and never pruned). */
    fun list(modsDir: Path): List<Snapshot> {
        val root = backupRoot(modsDir)
        if (!root.isDirectory()) return emptyList()
        return root.listDirectoryEntries().filter { it.isDirectory() }.mapNotNull(::read)
            .sortedWith(compareByDescending<Snapshot> { it.createdAt }.thenByDescending { it.dir.name })
    }

    /** The newest snapshot that hasn't been rolled back yet — what "Roll back last update" undoes. */
    fun latest(modsDir: Path): Snapshot? = list(modsDir).firstOrNull { !it.rolledBack }

    /**
     * Puts `mods/` back the way it was before [snapshot]'s update: removes the jars it added (only
     * while unchanged), then copies the originals back. Marks the snapshot rolled back when complete.
     */
    fun rollback(snapshot: Snapshot): BackupResult<RollbackReport> {
        val m = snapshot.manifest
        if (m.rolledBackAt != null) return BackupResult.Failed("already rolled back")
        val mods = Path.of(m.modsDir)
        if (!mods.isDirectory()) return BackupResult.Failed("mods folder is gone: $mods")
        val originals = m.originals.map { it to snapshot.dir.resolve(it.fileName) }
        originals.firstOrNull { (o, file) -> !file.isRegularFile() || !Hashing.of(file).sha1.equals(o.sha1, ignoreCase = true) }
            ?.let { (o, _) -> return BackupResult.Failed("backup of ${o.fileName} is missing or damaged") }

        val removed = mutableListOf<String>()
        val restored = mutableListOf<String>()
        val problems = mutableListOf<String>()
        try {
            for (a in m.added) {
                val file = mods.resolve(a.fileName)
                when {
                    !file.exists() -> Unit
                    Hashing.of(file).sha1.equals(a.sha1, ignoreCase = true) -> { Files.delete(file); removed += a.fileName }
                    else -> problems += "${a.fileName} changed since the update; left in place"
                }
            }
            for ((o, backup) in originals) {
                val target = mods.resolve(o.fileName)
                if (target.exists()) {
                    if (!Hashing.of(target).sha1.equals(o.sha1, ignoreCase = true)) {
                        problems += "${o.fileName} in mods is a different file; not overwritten"
                    }
                    continue
                }
                val tmp = mods.resolve(".${o.fileName}.restore")
                Files.copy(backup, tmp, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.COPY_ATTRIBUTES)
                Files.move(tmp, target, StandardCopyOption.ATOMIC_MOVE)
                restored += o.fileName
            }
        } catch (e: IOException) {
            return BackupResult.Failed("rollback stopped: ${e.message} (restored ${restored.size}, removed ${removed.size})")
        }
        val report = RollbackReport(restored, removed, problems)
        if (report.complete) {
            try {
                writeManifest(snapshot.dir, m.copy(rolledBackAt = clock.instant().toString()))
            } catch (e: IOException) {
                return BackupResult.Failed("rolled back, but couldn't mark the snapshot: ${e.message}")
            }
        }
        return BackupResult.Ok(report)
    }

    /** Deletes snapshots past the newest [keep]. Returns the folders removed. */
    fun prune(modsDir: Path): BackupResult<List<Path>> {
        val old = list(modsDir).drop(keep)
        return try {
            old.forEach { deleteTree(it.dir) }
            BackupResult.Ok(old.map { it.dir })
        } catch (e: IOException) {
            BackupResult.Failed("couldn't delete old backups: ${e.message}")
        }
    }

    private fun read(dir: Path): Snapshot? = runCatching {
        val m = CoreJson.decodeFromString(SnapshotManifest.serializer(), dir.resolve(MANIFEST).readText())
        if (m.schema > SnapshotManifest.SCHEMA) return null
        Instant.parse(m.createdAt)
        Snapshot(dir, m)
    }.getOrNull()

    private fun writeManifest(dir: Path, manifest: SnapshotManifest) {
        val tmp = dir.resolve("$MANIFEST.tmp")
        tmp.writeText(PrettyJson.encodeToString(SnapshotManifest.serializer(), manifest))
        Files.move(tmp, dir.resolve(MANIFEST), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    }

    private fun newSnapshotDir(root: Path, now: Instant): Path {
        Files.createDirectories(root)
        val base = FolderTime.format(now)
        var n = 1
        while (true) {
            val dir = root.resolve(if (n == 1) base else "$base-$n")
            try {
                return Files.createDirectory(dir)
            } catch (_: java.nio.file.FileAlreadyExistsException) {
                n++
            }
        }
    }

    private fun deleteTree(dir: Path) {
        if (!dir.exists()) return
        Files.walk(dir).use { paths -> paths.sorted(Comparator.reverseOrder()).forEach(Files::delete) }
    }

    companion object {
        const val DEFAULT_KEEP = 3
        const val BACKUP_DIR = "mods-backup"
        const val MANIFEST = "snapshot.json"

        /** Windows-safe, sorts by time: `2026-11-27_14-03-05`. Local time, since users read it. */
        private val FolderTime = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss").withZone(ZoneId.systemDefault())
        private val PrettyJson = kotlinx.serialization.json.Json { prettyPrint = true }
    }
}
