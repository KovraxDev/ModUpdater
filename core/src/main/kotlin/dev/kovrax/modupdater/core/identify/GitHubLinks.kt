package dev.kovrax.modupdater.core.identify

import dev.kovrax.modupdater.core.mod.FabricModMetadata

internal object GitHubLinks {
    private val repoUrl = Regex(
        """^(?:https?://)?(?:www\.)?github\.com/([A-Za-z0-9-]+)/([A-Za-z0-9._-]+?)(?:\.git)?(?:[/?#].*)?$""",
        RegexOption.IGNORE_CASE,
    )

    /** GitHub paths that aren't user/org names. */
    private val notOwners = setOf("orgs", "sponsors", "settings", "marketplace", "topics", "collections")

    /** `owner/repo` from a GitHub URL, or null. Accepts `.git`, `/tree/...`, `/issues`, `www.`. */
    fun repoOf(url: String?): String? {
        val match = repoUrl.matchEntire(url?.trim() ?: return null) ?: return null
        val (owner, repo) = match.destructured
        if (owner.lowercase() in notOwners) return null
        return "$owner/$repo"
    }

    /** Tries `contact.sources`, then `homepage`, then `issues`. */
    fun repoOf(metadata: FabricModMetadata): String? =
        repoOf(metadata.sources) ?: repoOf(metadata.homepage) ?: repoOf(metadata.issues)
}
