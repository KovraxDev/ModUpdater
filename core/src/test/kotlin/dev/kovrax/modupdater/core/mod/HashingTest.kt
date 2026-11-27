package dev.kovrax.modupdater.core.mod

import org.junit.jupiter.api.io.TempDir
import java.nio.file.Path
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals

class HashingTest {
    @TempDir
    lateinit var dir: Path

    @Test
    fun `matches known digests of abc`() {
        val file = dir.resolve("abc.txt").also { it.writeText("abc") }
        val h = Hashing.of(file)
        assertEquals("a9993e364706816aba3e25717850c26c9cd0d89d", h.sha1)
        assertEquals(
            "ddaf35a193617abacc417349ae20413112e6fa4e89a97ea20a9eeee64b55d39a" +
                "2192992a274fc1a836ba3c23a3feebbd454d4423643ce80e2a9ac94fa54ca49f",
            h.sha512,
        )
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", h.sha256)
    }

    @Test
    fun `large file spanning several buffers hashes like a single digest`() {
        val bytes = ByteArray(200_000) { (it % 251).toByte() }
        val file = dir.resolve("big.bin").also { it.writeBytes(bytes) }
        val expected = java.security.MessageDigest.getInstance("SHA-1").digest(bytes)
            .joinToString("") { "%02x".format(it) }
        assertEquals(expected, Hashing.of(file).sha1)
    }
}
