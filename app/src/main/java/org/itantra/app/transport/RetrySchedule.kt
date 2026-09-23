package org.itantra.app.transport

/** Monotonic retry timers; never regenerate a message ID on retransmission. */
class RetrySchedule {
    private val deadlines = mutableMapOf<String, Long>()
    private val attempts = mutableMapOf<String, Int>()
    fun due(id: String, now: Long) = now >= (deadlines[id] ?: Long.MIN_VALUE)
    fun attempted(id: String, now: Long) {
        val count = (attempts[id] ?: 0).coerceAtMost(3)
        deadlines[id] = now + (10_000L shl count).coerceAtMost(60_000L)
        attempts[id] = count + 1
    }
    fun acknowledge(id: String) { deadlines.remove(id); attempts.remove(id) }
}
