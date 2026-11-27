package dev.kovrax.modupdater.core.instance

import java.nio.file.Path
import kotlin.io.path.Path

/** Runs every launcher scanner and combines the results. */
class InstanceScanner(private val scanners: List<LauncherScanner>) {
    fun scan(): ScanResult = scanners.fold(ScanResult.EMPTY) { acc, s -> acc + s.scan() }

    companion object {
        /** Scanners for the default install locations on this machine. */
        fun forThisMachine(appData: Path = defaultAppData()): InstanceScanner = InstanceScanner(
            listOf(
                VanillaScanner(appData.resolve(".minecraft")),
                PrismScanner(appData.resolve("PrismLauncher")),
            ),
        )

        /** `%APPDATA%`, falling back to `<user.home>/AppData/Roaming`. */
        fun defaultAppData(): Path =
            System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let(::Path)
                ?: Path(System.getProperty("user.home"), "AppData", "Roaming")
    }
}
