package dev.kovrax.modupdater.core

/** Static app identity shared by core, app and (later) the Fabric mod. */
object AppInfo {
    const val NAME = "SkyblockModUpdater"

    /** Human-readable name for window titles and UI. */
    const val DISPLAY_NAME = "Skyblock Mod Updater"
    const val VERSION = "0.1.0"
    const val REPO = "github.com/KovraxDev/ModUpdater"

    /** User-Agent for every network call (see BRAIN.md → Conventions). */
    val userAgent: String get() = "$NAME/$VERSION ($REPO)"
}
