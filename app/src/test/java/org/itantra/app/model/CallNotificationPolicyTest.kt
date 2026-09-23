package org.itantra.app.model

import org.junit.Assert.*
import org.junit.Test

class CallNotificationPolicyTest {
    @Test fun allCallPhasesAreQuietAndNormalChatAlertsResumeAfterHangup() {
        assertTrue(CallNotificationPolicy.showMessageAlerts(PhonePhase.IDLE))
        listOf(PhonePhase.INCOMING, PhonePhase.OUTGOING, PhonePhase.ACTIVE).forEach {
            assertFalse(CallNotificationPolicy.showMessageAlerts(it))
        }
        assertTrue(CallNotificationPolicy.showMessageAlerts(PhonePhase.IDLE))
    }
}
