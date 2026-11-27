package dev.kovrax.modupdater.core.check

import dev.kovrax.modupdater.core.source.Channel

/**
 * Which channel each mod is checked on: one global [default], plus per-mod overrides keyed by
 * Fabric mod id. An override stays put when the default changes ("always Stable" for one mod
 * while everything else is on Beta).
 */
data class ChannelChoice(
    val default: Channel = Channel.STABLE,
    val overrides: Map<String, Channel> = emptyMap(),
) {
    fun forMod(modId: String): Channel = overrides[modId] ?: default

    /** A copy with [modId] pinned to [channel], or following the default again when [channel] is null. */
    fun withOverride(modId: String, channel: Channel?): ChannelChoice =
        copy(overrides = if (channel == null) overrides - modId else overrides + (modId to channel))

    companion object {
        val STABLE = ChannelChoice()
    }
}
