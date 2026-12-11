package com.falan.liveoverlay

/**
 * Exponential reconnect backoff: 3s, 6s, 12s, 24s, then capped at 30s.
 * Pure Kotlin so the policy is unit-testable.
 */
class ReconnectBackoff(
    private val baseDelayMs: Long = DEFAULT_BASE_DELAY_MS,
    private val maxDelayMs: Long = DEFAULT_MAX_DELAY_MS
) {
    private var attempt = 0

    fun reset() {
        attempt = 0
    }

    fun nextDelayMs(): Long {
        val exponent = attempt.coerceAtMost(MAX_EXPONENT)
        attempt++
        return minOf(maxDelayMs, baseDelayMs * (1L shl exponent))
    }

    companion object {
        const val DEFAULT_BASE_DELAY_MS = 3_000L
        const val DEFAULT_MAX_DELAY_MS = 30_000L
        private const val MAX_EXPONENT = 5
    }
}
