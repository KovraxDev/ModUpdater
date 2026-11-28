package dev.kovrax.modupdater.core.conflict

/** One planned swap: [old] leaves the folder, [new] comes in. */
data class PlannedChange(val old: CheckedMod, val new: CheckedMod)

/**
 * Which updates must be held back so an update run adds no **new** blocking conflict.
 * Conflicts already in the folder are left alone (the mod list shows them) — an update is only
 * held back for what it would add. Flow: `docs/flows/conflict-check.md`.
 */
object UpdateConflicts {
    /**
     * @return index into [changes] → the conflict that made it held back. Empty = all safe.
     */
    fun holdBack(
        current: List<CheckedMod>,
        changes: List<PlannedChange>,
        minecraft: String?,
        fabricLoader: String?,
    ): Map<Int, Conflict> {
        val baseline = ConflictChecker.check(current, minecraft, fabricLoader).map { key(it, emptyMap()) }.toSet()
        val active = changes.indices.toMutableSet()
        val held = LinkedHashMap<Int, Conflict>()
        // Each round drops at least one change, so this ends.
        while (active.isNotEmpty()) {
            val removed = active.map { changes[it].old.fileName }.toSet()
            val planned = current.filter { it.fileName !in removed } + active.sorted().map { changes[it].new }
            val renamed = active.associate { changes[it].new.fileName to changes[it].old.fileName }
            val fresh = ConflictChecker.check(planned, minecraft, fabricLoader)
                .filter { it.severity == Severity.BLOCKING && key(it, renamed) !in baseline }
            if (fresh.isEmpty()) break
            val culprits = LinkedHashMap<Int, Conflict>()
            for (c in fresh) {
                active.filter { blames(changes[it], c) }.forEach { culprits.putIfAbsent(it, c) }
            }
            // Can't tell which update caused it: hold back all of them rather than risk a broken game.
            if (culprits.isEmpty()) active.forEach { culprits[it] = fresh.first() }
            culprits.forEach { (i, c) -> held[i] = c; active -= i }
        }
        return held
    }

    /**
     * What a conflict is *about*, so "the same problem as before" matches across an update: new jar
     * names mapped back to the jars they replace, and no versions (a still-wrong dep is still the same problem).
     */
    private fun key(c: Conflict, renamed: Map<String, String>): Triple<String, Set<String>, String?> =
        Triple(c::class.simpleName.orEmpty(), c.files.map { renamed[it] ?: it }.toSet(), about(c))

    private fun about(c: Conflict): String? = when (c) {
        is Conflict.Duplicate -> c.modId
        is Conflict.MissingDependency -> c.dependency
        is Conflict.WrongDependencyVersion -> c.dependency
        is Conflict.Incompatible -> c.other
        is Conflict.WrongMinecraft -> null
    }

    /** Does [c] involve the jar [change] brings in, or the mod id it changes? */
    private fun blames(change: PlannedChange, c: Conflict): Boolean {
        if (change.new.fileName in c.files) return true
        val ids = with(change) {
            setOf(old.metadata.id, new.metadata.id) + old.metadata.provides + new.metadata.provides +
                old.metadata.nested.flatMap { listOf(it.id) + it.provides } +
                new.metadata.nested.flatMap { listOf(it.id) + it.provides }
        }
        val about = about(c)
        return about != null && about in ids
    }
}
