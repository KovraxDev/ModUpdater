package dev.kovrax.modupdater.core.mod

import java.nio.file.Files
import java.nio.file.Path
import java.security.MessageDigest

object Hashing {
    /** SHA-1 and SHA-512 of a file in one streaming pass. */
    fun of(path: Path): FileHashes {
        val sha1 = MessageDigest.getInstance("SHA-1")
        val sha512 = MessageDigest.getInstance("SHA-512")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buffer)
                if (n < 0) break
                sha1.update(buffer, 0, n)
                sha512.update(buffer, 0, n)
            }
        }
        return FileHashes(sha1.digest().toHex(), sha512.digest().toHex())
    }

    private fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }
}
