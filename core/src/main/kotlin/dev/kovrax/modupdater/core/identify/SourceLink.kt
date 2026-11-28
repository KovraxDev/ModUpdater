package dev.kovrax.modupdater.core.identify

import java.net.URI
import java.net.URISyntaxException

/** A pasted project link, read into the [ModSources] it points at. */
sealed interface SourceLinkParse {
    data class Ok(val sources: ModSources) : SourceLinkParse
    data class Invalid(val reason: String) : SourceLinkParse
}

/**
 * Reads links the user pastes for "Link a source":
 * - `https://modrinth.com/mod/<slug or id>[/…]` → Modrinth project (the API takes slug or id);
 * - `https://github.com/<owner>/<repo>[/…]` → GitHub repo, `.git` dropped.
 * Scheme and `www.` are optional. Anything else is [SourceLinkParse.Invalid] with a message for the user.
 */
object SourceLink {
    const val HINT = "Paste a Modrinth (modrinth.com/mod/…) or GitHub (github.com/owner/repo) link"

    private val segment = Regex("""[A-Za-z0-9._-]+""")
    private val modrinthTypes = setOf("mod", "project")

    fun parse(text: String): SourceLinkParse {
        val raw = text.trim()
        if (raw.isEmpty()) return SourceLinkParse.Invalid(HINT)
        val withScheme = if ("://" in raw) raw else "https://$raw"
        val uri = try {
            URI(withScheme)
        } catch (_: URISyntaxException) {
            return SourceLinkParse.Invalid(HINT)
        }
        if (uri.scheme?.lowercase() !in setOf("http", "https")) return SourceLinkParse.Invalid(HINT)
        val host = uri.host?.lowercase()?.removePrefix("www.") ?: return SourceLinkParse.Invalid(HINT)
        val parts = (uri.path ?: "").split('/').filter { it.isNotEmpty() }
        return when (host) {
            "modrinth.com" -> {
                val type = parts.getOrNull(0)?.lowercase()
                val project = parts.getOrNull(1)
                when {
                    type == null || project == null || !segment.matches(project) -> SourceLinkParse.Invalid(HINT)
                    type !in modrinthTypes -> SourceLinkParse.Invalid("That Modrinth link is a $type, not a mod")
                    else -> SourceLinkParse.Ok(ModSources(modrinth = project))
                }
            }
            "github.com" -> {
                val owner = parts.getOrNull(0)
                val repo = parts.getOrNull(1)?.removeSuffix(".git")
                if (owner == null || repo == null || !segment.matches(owner) || !segment.matches(repo)) SourceLinkParse.Invalid(HINT)
                else SourceLinkParse.Ok(ModSources(github = "$owner/$repo"))
            }
            else -> SourceLinkParse.Invalid(HINT)
        }
    }
}
