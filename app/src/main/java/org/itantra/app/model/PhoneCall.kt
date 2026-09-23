package org.itantra.app.model

enum class PhonePhase { IDLE, OUTGOING, INCOMING, ACTIVE }
data class PhoneCall(
    val id: String = "", val peerId: String = "", val peerName: String = "",
    val phase: PhonePhase = PhonePhase.IDLE, val myTurn: Boolean = false,
    val muted: Boolean = false,
    val simultaneous: Boolean = false,
) {
    fun matches(id: String, peer: String) = this.id == id && peerId == peer && phase != PhonePhase.IDLE
}
