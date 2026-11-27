package dev.kovrax.modupdater.core.instance

import java.nio.file.Path
import kotlin.io.path.Path

/** Runs every launcher scanner and combines the results. */
class InstanceScanner(private val scanners: List<LauncherScanner>) {
    fun scan(): ScanResult = scanners.fold(ScanResult.EMPTY) { acc, s -> acc + s.scan() }

    companion object {
        /**
         * Scanners for the default install locations on this machine. MultiMC is portable and has
         * no default location, so it is only scanned through [multiMc] on a folder the user adds.
         */
        fun forThisMachine(
            appData: Path = defaultAppData(),
            userHome: Path = Path(System.getProperty("user.home")),
            modrinthDir: Path = System.getenv("THESEUS_CONFIG_DIR")?.takeIf { it.isNotBlank() }?.let(::Path)
                ?: appData.resolve("ModrinthApp"),
        ): InstanceScanner = InstanceScanner(
            listOf(
                VanillaScanner(appData.resolve(".minecraft")),
                PrismScanner(appData.resolve("PrismLauncher")),
                ModrinthScanner(modrinthDir),
                CurseForgeScanner(userHome.resolve("curseforge").resolve("minecraft").resolve("Instances")),
                AtLauncherScanner(appData.resolve("ATLauncher")),
            ),
        )

        /** MultiMC uses Prism's layout (Prism is a fork), with `multimc.cfg` as its config. */
        fun multiMc(root: Path): LauncherScanner = PrismScanner(root, Launcher.MULTIMC, "multimc.cfg")

        /** `%APPDATA%`, falling back to `<user.home>/AppData/Roaming`. */
        fun defaultAppData(): Path =
            System.getenv("APPDATA")?.takeIf { it.isNotBlank() }?.let(::Path)
                ?: Path(System.getProperty("user.home"), "AppData", "Roaming")
    }
}
