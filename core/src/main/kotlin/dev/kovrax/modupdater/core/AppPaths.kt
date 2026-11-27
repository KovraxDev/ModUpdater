package dev.kovrax.modupdater.core

import java.nio.file.Path
import kotlin.io.path.Path

/** Where the app keeps its own files. Never inside a game folder. */
object AppPaths {
    /** `%LOCALAPPDATA%/SkyblockModUpdater`, falling back to `<user.home>/AppData/Local/SkyblockModUpdater`. */
    fun localData(): Path = (System.getenv("LOCALAPPDATA")?.takeIf { it.isNotBlank() }?.let(::Path)
        ?: Path(System.getProperty("user.home"), "AppData", "Local"))
        .resolve(AppInfo.NAME)

    /** Throwaway data (HTTP caches); safe to delete. */
    fun cacheDir(): Path = localData().resolve("cache")
}
