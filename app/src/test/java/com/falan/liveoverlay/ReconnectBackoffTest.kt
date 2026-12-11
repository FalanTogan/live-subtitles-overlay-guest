package com.falan.liveoverlay

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectBackoffTest {
    @Test
    fun `delays grow exponentially and cap at maximum`() {
        val backoff = ReconnectBackoff(baseDelayMs = 3_000L, maxDelayMs = 30_000L)
        val delays = (1..6).map { backoff.nextDelayMs() }
        assertEquals(listOf(3_000L, 6_000L, 12_000L, 24_000L, 30_000L, 30_000L), delays)
    }

    @Test
    fun `reset restarts the sequence`() {
        val backoff = ReconnectBackoff(baseDelayMs = 3_000L, maxDelayMs = 30_000L)
        repeat(4) { backoff.nextDelayMs() }
        backoff.reset()
        assertEquals(3_000L, backoff.nextDelayMs())
    }

    @Test
    fun `custom base delay is honored`() {
        val backoff = ReconnectBackoff(baseDelayMs = 1_000L, maxDelayMs = 5_000L)
        assertEquals(listOf(1_000L, 2_000L, 4_000L, 5_000L), (1..4).map { backoff.nextDelayMs() })
    }
}
