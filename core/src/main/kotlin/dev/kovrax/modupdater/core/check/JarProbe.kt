package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.AppPaths
import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.mod.FabricModMetadata
import dev.kovrax.modupdater.core.mod.ModReadResult
import dev.kovrax.modupdater.core.mod.ModReader
import dev.kovrax.modupdater.core.source.VersionFile
import io.ktor.client.HttpClient
import io.ktor.client.plugins.timeout
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.jvm.javaio.toInputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import kotlin.io.path.deleteIfExists
import kotlin.io.path.getLastModifiedTime
import kotlin.io.path.isRegularFile
import kotlin.io.path.name
import kotlin.io.path.setLastModifiedTime

/**
 * Reads the `fabric.mod.json` of a jar that isn't installed yet — for GitHub picks whose file name
 * and tag don't say which MC version they're for. Null when the jar can't be fetched or read.
 */
fun interface JarProbe {
    suspend fun metadata(file: VersionFile): FabricModMetadata?
}

/**
 * [JarProbe] that downloads into [dir] (one file per URL, named by its SHA-256) and keeps the
 * newest-used files up to [maxCacheBytes]. Release assets don't change behind a URL, so a cached
 * jar is reused without a request. Throwaway data: never inside a game folder.
 */
class CachingJarProbe(
    private val dir: Path = AppPaths.cacheDir().resolve("jars"),
    private val http: HttpClient = CoreHttp.client,
    private val maxJarBytes: Long = 64L shl 20,
    private val maxCacheBytes: Long = 256L shl 20,
) : JarProbe {
    override suspend fun metadata(file: VersionFile): FabricModMetadata? = try {
        withContext(Dispatchers.IO) {
            Files.createDirectories(dir)
            val jar = dir.resolve(keyOf(file.url) + ".jar")
            if (!jar.isRegularFile() && !download(file.url, jar)) return@withContext null
            when (val r = ModReader.read(jar)) {
                is ModReadResult.Success -> {
                    touch(jar)
                    prune(keep = jar)
                    r.mod.metadata
                }
                else -> null.also { jar.deleteIfExists() }
            }
        }
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        null
    }

    private suspend fun download(url: String, jar: Path): Boolean {
        val part = jar.resolveSibling(jar.name + ".part")
        try {
            val ok = http.prepareGet(url) { timeout { requestTimeoutMillis = 2 * 60_000 } }.execute { resp ->
                if (!resp.status.isSuccess()) return@execute false
                resp.bodyAsChannel().toInputStream().use { input ->
                    Files.newOutputStream(part).use { out ->
                        val buf = ByteArray(64 * 1024)
                        var total = 0L
                        while (true) {
                            val n = input.read(buf)
                            if (n < 0) break
                            total += n
                            if (total > maxJarBytes) return@execute false
                            out.write(buf, 0, n)
                        }
                    }
                }
                true
            }
            if (ok) Files.move(part, jar, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
            return ok
        } finally {
            part.deleteIfExists()
        }
    }

    private var lastTouch = 0L

    /** Marks [jar] as just used; strictly increasing so quick successive probes still sort. */
    @Synchronized
    private fun touch(jar: Path) {
        lastTouch = maxOf(System.currentTimeMillis(), lastTouch + 1)
        runCatching { jar.setLastModifiedTime(java.nio.file.attribute.FileTime.fromMillis(lastTouch)) }
    }

    /** Deletes least-recently-used jars until the folder fits [maxCacheBytes]; [keep] always stays. */
    private fun prune(keep: Path) {
        val files = Files.list(dir).use { s -> s.filter { it.isRegularFile() && it.name.endsWith(".jar") }.toList() }
            .sortedByDescending { it.getLastModifiedTime() }
        var total = 0L
        for (f in files) {
            total += Files.size(f)
            if (total > maxCacheBytes && f != keep) {
                total -= Files.size(f)
                f.deleteIfExists()
            }
        }
    }

    internal companion object {
        fun keyOf(url: String): String =
            MessageDigest.getInstance("SHA-256").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }
    }
}
