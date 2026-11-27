package dev.kovrax.modupdater.core.source

import dev.kovrax.modupdater.core.CoreJson
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.util.concurrent.ConcurrentHashMap

/** One cached GET answer. [etag] is null when the server didn't send one. */
data class CachedResponse(val body: String, val etag: String?, val storedAt: Instant)

/** Remembers API answers by URL so we spend fewer rate-limited requests. */
interface ResponseCache {
    fun get(key: String): CachedResponse?
    fun put(key: String, response: CachedResponse)
}

class MemoryResponseCache : ResponseCache {
    private val entries = ConcurrentHashMap<String, CachedResponse>()
    override fun get(key: String) = entries[key]
    override fun put(key: String, response: CachedResponse) {
        entries[key] = response
    }
}

/**
 * One JSON file per URL in [dir], so the cache survives restarts. A broken or unreadable
 * entry counts as a miss: the cache is an optimisation and must never fail a check.
 */
class FileResponseCache(private val dir: Path) : ResponseCache {
    override fun get(key: String): CachedResponse? {
        val file = fileFor(key)
        if (!Files.isRegularFile(file)) return null
        return try {
            val entry = CoreJson.decodeFromString(Entry.serializer(), Files.readString(file))
            if (entry.key != key) null else CachedResponse(entry.body, entry.etag, Instant.ofEpochMilli(entry.storedAtMillis))
        } catch (e: IOException) {
            null
        } catch (e: SerializationException) {
            null
        }
    }

    override fun put(key: String, response: CachedResponse) {
        try {
            Files.createDirectories(dir)
            val text = CoreJson.encodeToString(
                Entry.serializer(),
                Entry(key, response.body, response.etag, response.storedAt.toEpochMilli()),
            )
            val tmp = Files.createTempFile(dir, "entry", ".tmp")
            Files.writeString(tmp, text)
            Files.move(tmp, fileFor(key), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            // Not cached this time; the next check just asks the server again.
        }
    }

    private fun fileFor(key: String): Path {
        val digest = MessageDigest.getInstance("SHA-1").digest(key.toByteArray())
        return dir.resolve(digest.joinToString("") { "%02x".format(it) } + ".json")
    }

    @Serializable
    private data class Entry(val key: String, val body: String, val etag: String?, val storedAtMillis: Long)
}
