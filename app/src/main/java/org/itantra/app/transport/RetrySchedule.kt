package org.itantra.app.transport

import java.util.concurrent.ConcurrentHashMap

/** Monotonic retry timers; never regenerate a message ID on retransmission. */
class RetrySchedule(private val maxAttempts: Int = MAX_ATTEMPTS) {
    private val deadlines = ConcurrentHashMap<String, Long>()
    private val attempts = ConcurrentHashMap<String, Int>()

    fun due(id: String, now: Long): Boolean {
        val count = attempts[id] ?: 0
        return count < maxAttempts && now >= (deadlines[id] ?: Long.MIN_VALUE)
    }

    fun isExhausted(id: String): Boolean = (attempts[id] ?: 0) >= maxAttempts

    fun attempted(id: String, now: Long) {
        val count = (attempts[id] ?: 0).coerceAtMost(3)
        deadlines[id] = now + (10_000L shl count).coerceAtMost(60_000L)
        attempts[id] = (attempts[id] ?: 0) + 1
    }

    fun acknowledge(id: String) {
        deadlines.remove(id)
        attempts.remove(id)
    }

    companion object {
        const val MAX_ATTEMPTS = 5
    }
}
