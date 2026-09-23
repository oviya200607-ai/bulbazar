package org.itantra.app.transport

import org.junit.Assert.*
import org.junit.Test

class RetryScheduleTest {
    @Test fun retriesWaitBackOffAndResetAfterAcknowledgement() {
        val schedule = RetrySchedule()
        assertTrue(schedule.due("id", 0))
        schedule.attempted("id", 0)
        assertFalse(schedule.due("id", 9999))
        assertTrue(schedule.due("id", 10000))
        schedule.attempted("id", 10000)
        assertFalse(schedule.due("id", 29999))
        assertTrue(schedule.due("id", 30000))
        schedule.acknowledge("id")
        assertTrue(schedule.due("id", 30000))
    }
}
