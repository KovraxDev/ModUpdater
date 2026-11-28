package dev.kovrax.modupdater.core.mod

import java.math.BigInteger

/**
 * A version as Fabric compares them in `depends`: dot-separated numbers, an optional pre-release after
 * `-` (empty pre-release `26.4-` = the lowest pre-release of 26.4), build metadata after `+` ignored.
 * Missing components count as 0, so `26.2` == `26.2.0`.
 */
data class LooseVersion(val components: List<BigInteger>, val preRelease: List<String>?) : Comparable<LooseVersion> {
    override fun compareTo(other: LooseVersion): Int {
        for (i in 0 until maxOf(components.size, other.components.size)) {
            val c = (components.getOrNull(i) ?: BigInteger.ZERO).compareTo(other.components.getOrNull(i) ?: BigInteger.ZERO)
            if (c != 0) return c
        }
        val a = preRelease
        val b = other.preRelease
        return when {
            a == null && b == null -> 0
            a == null -> 1 // a release is newer than any of its pre-releases
            b == null -> -1
            else -> comparePre(a, b)
        }
    }

    override fun toString(): String =
        components.joinToString(".") + (preRelease?.let { "-" + it.joinToString(".") } ?: "")

    companion object {
        private val number = Regex("""\d+""")

        /** Null when the core isn't dot-separated numbers (e.g. snapshot `26w14a`). */
        fun parse(text: String): LooseVersion? {
            val s = text.trim().substringBefore('+')
            if (s.isEmpty()) return null
            val dash = s.indexOf('-')
            val core = if (dash < 0) s else s.substring(0, dash)
            val parts = core.split('.')
            if (parts.any { !number.matches(it) }) return null
            val pre = if (dash < 0) null else s.substring(dash + 1).split('.')
            return LooseVersion(parts.map { it.toBigInteger() }, pre)
        }

        private fun comparePre(a: List<String>, b: List<String>): Int {
            for (i in 0 until minOf(a.size, b.size)) {
                val x = a[i]
                val y = b[i]
                val xn = number.matches(x)
                val yn = number.matches(y)
                val c = when {
                    xn && yn -> x.toBigInteger().compareTo(y.toBigInteger())
                    xn -> -1 // numeric identifiers sort before alphanumeric ones
                    yn -> 1
                    else -> x.compareTo(y)
                }
                if (c != 0) return c
            }
            return a.size.compareTo(b.size)
        }
    }
}

/**
 * Fabric's version predicates for `depends` / `breaks` values:
 * - one string = space-separated terms that must **all** match (`>=26.3- <26.4-`);
 * - operators `>=`, `<=`, `>`, `<`, `=`, `~` (same minor), `^` (same major), none = exact;
 * - `x`/`X`/`*` wildcards (`1.21.x`), `*` alone = anything;
 * - a JSON array of strings = **any** of them.
 */
object VersionRange {
    private enum class Op { GE, LE, GT, LT, EQ }

    private data class Term(val op: Op, val version: LooseVersion) {
        fun matches(v: LooseVersion): Boolean {
            val c = v.compareTo(version)
            return when (op) {
                Op.GE -> c >= 0
                Op.LE -> c <= 0
                Op.GT -> c > 0
                Op.LT -> c < 0
                Op.EQ -> c == 0
            }
        }
    }

    /** One predicate string as AND-ed terms; null when any term can't be parsed. */
    private fun parsePredicate(predicate: String): List<Term>? {
        val tokens = predicate.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList() // "" = any
        return tokens.flatMap { parseTerm(it) ?: return null }
    }

    private fun parseTerm(token: String): List<Term>? {
        val (op, rest) = when {
            token.startsWith(">=") -> ">=" to token.substring(2)
            token.startsWith("<=") -> "<=" to token.substring(2)
            token.startsWith(">") -> ">" to token.substring(1)
            token.startsWith("<") -> "<" to token.substring(1)
            token.startsWith("=") -> "=" to token.substring(1)
            token.startsWith("~") -> "~" to token.substring(1)
            token.startsWith("^") -> "^" to token.substring(1)
            else -> "" to token
        }
        val text = rest.trim()
        if (text == "*" || text.equals("x", ignoreCase = true)) return emptyList()

        // Wildcards: `1.21.x` → the fixed prefix 1.21 and a bump of its last part.
        val coreParts = text.substringBefore('+').substringBefore('-').split('.')
        val wild = coreParts.indexOfFirst { it == "*" || it.equals("x", ignoreCase = true) }
        if (wild >= 0) {
            if (coreParts.drop(wild).any { it != "*" && !it.equals("x", ignoreCase = true) }) return null
            val prefix = coreParts.take(wild)
            if (prefix.isEmpty()) return emptyList()
            val low = LooseVersion.parse(prefix.joinToString(".")) ?: return null
            val high = bump(low, prefix.size - 1)
            return when (op) {
                "", "=", "~", "^" -> listOf(Term(Op.GE, low), Term(Op.LT, high))
                ">=" -> listOf(Term(Op.GE, low))
                ">" -> listOf(Term(Op.GE, high))
                "<" -> listOf(Term(Op.LT, low))
                "<=" -> listOf(Term(Op.LT, high))
                else -> null
            }
        }

        val v = LooseVersion.parse(text) ?: return null
        return when (op) {
            ">=" -> listOf(Term(Op.GE, v))
            "<=" -> listOf(Term(Op.LE, v))
            ">" -> listOf(Term(Op.GT, v))
            "<" -> listOf(Term(Op.LT, v))
            "", "=" -> listOf(Term(Op.EQ, v))
            // ~1.2.3 → >=1.2.3 <1.3-; ~1 → >=1 <2-
            "~" -> listOf(Term(Op.GE, v), Term(Op.LT, bump(v, if (v.components.size >= 2) 1 else 0)))
            // ^1.2.3 → >=1.2.3 <2-
            "^" -> listOf(Term(Op.GE, v), Term(Op.LT, bump(v, 0)))
            else -> null
        }
    }

    /** [v] with component [index] + 1 and the rest dropped, as the lowest pre-release (`1.22-`). */
    private fun bump(v: LooseVersion, index: Int): LooseVersion {
        val parts = (0..index).map { v.components.getOrNull(it) ?: BigInteger.ZERO }.toMutableList()
        parts[index] = parts[index] + BigInteger.ONE
        return LooseVersion(parts, listOf(""))
    }

    /**
     * Does [version] satisfy any of [predicates]? Null when it can't be told: [version] doesn't parse,
     * or no predicate matched and at least one couldn't be parsed.
     */
    fun matches(predicates: List<String>, version: String): Boolean? {
        val v = LooseVersion.parse(version) ?: return null
        if (predicates.isEmpty()) return true
        var unparsed = false
        for (p in predicates) {
            val terms = parsePredicate(p)
            if (terms == null) unparsed = true
            else if (terms.all { it.matches(v) }) return true
        }
        return if (unparsed) null else false
    }

    fun matches(predicate: String, version: String): Boolean? = matches(listOf(predicate), version)

    /**
     * A short "which version" label for messages: the lowest version any predicate allows, without the
     * trailing `-` (`>=26.3- <26.4-` → `26.3`). Falls back to the raw text when there's no lower bound.
     */
    fun describe(predicates: List<String>): String {
        val lows = predicates.mapNotNull { p ->
            parsePredicate(p)?.filter { it.op == Op.GE || it.op == Op.GT || it.op == Op.EQ }
                ?.maxByOrNull { it.version }?.version
        }
        val low = lows.minOrNull()
            ?: return predicates.joinToString(" or ") { it.trim() }
        val text = low.components.joinToString(".")
        return if (low.preRelease == null || low.preRelease == listOf("")) text else "$text-${low.preRelease.joinToString(".")}"
    }
}
