package org.itantra.app.model

/** The call screen replaces message alerts while ringing, dialing, or talking. */
object CallNotificationPolicy {
    fun showMessageAlerts(phase: PhonePhase): Boolean = phase == PhonePhase.IDLE
}
