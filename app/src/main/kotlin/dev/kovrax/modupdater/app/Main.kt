package dev.kovrax.modupdater.app

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import dev.kovrax.modupdater.core.AppInfo

fun main() = application {
    Window(onCloseRequest = ::exitApplication, title = "Skyblock Mod Updater") {
        MaterialTheme {
            Text("${AppInfo.NAME} ${AppInfo.VERSION}")
        }
    }
}
