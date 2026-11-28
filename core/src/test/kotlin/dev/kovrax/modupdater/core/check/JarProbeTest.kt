package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.CoreHttp
import dev.kovrax.modupdater.core.source.VersionFile
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class JarProbeTest {
    @TempDir
    lateinit var cache: Path

    private fun jar(id: String, minecraft: String, padding: Int = 0): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            zip.putNextEntry(ZipEntry("fabric.mod.json"))
            zip.write("""{"schemaVersion": 1, "id": "$id", "version": "1", "depends": {"minecraft": "$minecraft"}}""".toByteArray())
            zip.closeEntry()
            if (padding > 0) {
                zip.setLevel(0)
                zip.putNextEntry(ZipEntry("pad.bin"))
                zip.write(ByteArray(padding) { (it * 31).toByte() })
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private val served = mutableMapOf<String, ByteArray>()
    private val requests = mutableListOf<String>()
    private val http = CoreHttp.create(MockEngine { request ->
        requests += request.url.toString()
        val body = served[request.url.toString()]
        if (body == null) respond("missing", HttpStatusCode.NotFound) else respond(body, HttpStatusCode.OK)
    })

    private fun file(url: String) = VersionFile(url, url.substringAfterLast('/'), 0, true, null, null)

    @Test
    fun `reads fabric_mod_json of a remote jar and reuses the cached copy`() = runTest {
        served["https://gh.test/Odin-0.4.1.jar"] = jar("odin", ">=26.3- <26.4-")
        val probe = CachingJarProbe(cache, http)

        val meta = probe.metadata(file("https://gh.test/Odin-0.4.1.jar"))
        assertEquals("odin", meta?.id)
        assertEquals(false, meta?.supportsMinecraft("26.2"))
        assertEquals("odin", probe.metadata(file("https://gh.test/Odin-0.4.1.jar"))?.id)
        assertEquals(1, requests.size, "second probe served from the cache")
        assertEquals(listOf(CachingJarProbe.keyOf("https://gh.test/Odin-0.4.1.jar") + ".jar"), cache.listDirectoryEntries().map { it.name })
    }

    @Test
    fun `missing, oversized and non-mod files give null and leave nothing behind`() = runTest {
        served["https://gh.test/big.jar"] = jar("big", "*", padding = 4096)
        served["https://gh.test/page.jar"] = "<html>".toByteArray()
        val probe = CachingJarProbe(cache, http, maxJarBytes = 1024)

        assertNull(probe.metadata(file("https://gh.test/gone.jar")))
        assertNull(probe.metadata(file("https://gh.test/big.jar")))
        assertNull(probe.metadata(file("https://gh.test/page.jar")))
        assertEquals(emptyList(), cache.listDirectoryEntries())
    }

    @Test
    fun `cache is capped - least recently used jars go first`() = runTest {
        (1..3).forEach { served["https://gh.test/$it.jar"] = jar("m$it", "*", padding = 3000) }
        val probe = CachingJarProbe(cache, http, maxCacheBytes = 7000)

        (1..3).forEach { probe.metadata(file("https://gh.test/$it.jar")) }

        val left = cache.listDirectoryEntries().map { it.name }.toSet()
        assertEquals(2, left.size)
        assertEquals(false, CachingJarProbe.keyOf("https://gh.test/1.jar") + ".jar" in left, "oldest pruned")
    }
}
