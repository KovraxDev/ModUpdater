package dev.kovrax.modupdater.core.instance

import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.sql.Connection
import java.sql.DriverManager
import kotlin.io.path.Path
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists

/**
 * Modrinth App: `%APPDATA%/ModrinthApp` (overridable with `THESEUS_CONFIG_DIR`).
 *
 * Instance metadata lives only in the SQLite `app.db`:
 * - mid-2026 and newer: `instances` (name, path) joined to `instance_content_sets` (game_version, loader, loader_version)
 * - older: `profiles` (path, name, game_version, mod_loader, mod_loader_version)
 *
 * Instance folders are `<config_dir>/profiles/<path>/`, where `config_dir` is `settings.custom_dir`
 * if set, else the settings folder itself. The database is copied to a temp folder and read
 * from there, so the app's own file is never opened (it runs in WAL mode and may be in use).
 */
class ModrinthScanner(private val settingsDir: Path) : LauncherScanner {

    private data class Row(val path: String, val name: String, val gameVersion: String?, val loader: String?, val loaderVersion: String?)

    override fun scan(): ScanResult {
        val db = settingsDir.resolve("app.db")
        if (!db.exists()) return ScanResult.EMPTY

        val (rows, customDir) = runCatching { readDatabase(db) }.getOrElse {
            return ScanResult(emptyList(), listOf(ScanProblem(db, "Couldn't read Modrinth App database: ${it.message}")))
        }

        val configDir = customDir?.takeIf { it.isNotBlank() }?.let(::Path) ?: settingsDir
        val instancesDir = configDir.resolve("profiles")
        val instances = rows.sortedBy { it.name.lowercase() }.map { row ->
            val gameDir = instancesDir.resolve(row.path)
            Instance(
                launcher = Launcher.MODRINTH,
                name = row.name.ifBlank { row.path },
                gameDir = gameDir,
                modsDir = gameDir.resolve("mods"),
                minecraftVersion = row.gameVersion?.takeIf { it.isNotBlank() },
                loader = ModLoader.fromName(row.loader),
                loaderVersion = row.loaderVersion?.takeIf { it.isNotBlank() },
            )
        }
        return ScanResult(instances)
    }

    @OptIn(kotlin.io.path.ExperimentalPathApi::class)
    private fun readDatabase(db: Path): Pair<List<Row>, String?> {
        val tmp = Files.createTempDirectory("smu-modrinth-")
        try {
            val copy = tmp.resolve("app.db")
            Files.copy(db, copy, StandardCopyOption.REPLACE_EXISTING)
            val wal = db.resolveSibling("app.db-wal")
            if (wal.exists()) Files.copy(wal, tmp.resolve("app.db-wal"), StandardCopyOption.REPLACE_EXISTING)

            DriverManager.getConnection("jdbc:sqlite:${copy.toAbsolutePath()}").use { conn ->
                val tables = conn.tableNames()
                val rows = when {
                    "instances" in tables && "instance_content_sets" in tables -> conn.query(NEW_QUERY)
                    "profiles" in tables -> conn.query(LEGACY_QUERY)
                    else -> error("no instances or profiles table")
                }
                val customDir = if ("settings" in tables) conn.singleString("SELECT custom_dir FROM settings LIMIT 1") else null
                return rows to customDir
            }
        } finally {
            runCatching { tmp.deleteRecursively() }
        }
    }

    private fun Connection.tableNames(): Set<String> =
        createStatement().use { st ->
            st.executeQuery("SELECT name FROM sqlite_master WHERE type = 'table'").use { rs ->
                buildSet { while (rs.next()) add(rs.getString(1)) }
            }
        }

    private fun Connection.query(sql: String): List<Row> =
        createStatement().use { st ->
            st.executeQuery(sql).use { rs ->
                buildList {
                    while (rs.next()) add(Row(rs.getString(1), rs.getString(2).orEmpty(), rs.getString(3), rs.getString(4), rs.getString(5)))
                }
            }
        }

    private fun Connection.singleString(sql: String): String? = runCatching {
        createStatement().use { st -> st.executeQuery(sql).use { rs -> if (rs.next()) rs.getString(1) else null } }
    }.getOrNull()

    private companion object {
        const val NEW_QUERY = """
            SELECT i.path, i.name, s.game_version, s.loader, s.loader_version
            FROM instances i
            LEFT JOIN instance_content_sets s ON s.id = i.applied_content_set_id
        """
        const val LEGACY_QUERY = "SELECT path, name, game_version, mod_loader, mod_loader_version FROM profiles"
    }
}
