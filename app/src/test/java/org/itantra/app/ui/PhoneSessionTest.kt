package org.itantra.app.ui

import kotlinx.coroutines.*
import org.itantra.app.model.*
import org.itantra.app.transport.IncomingPacket
import org.junit.Assert.*
import org.junit.Test

class PhoneSessionTest {
    @Test fun upgradedPeersNegotiateIndependentSpeakingWithoutTurnSignals() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val sent = mutableListOf<RadioMessage>()
        val caller = PhoneSession(scope, { sent += it; true }, {}, { 0L })
        val receiver = PhoneSession(scope, { sent += it; true }, {}, { 0L })
        try {
            caller.visible = true; receiver.visible = true
            caller.invite("peer", "Peer")
            val id = caller.state.value.id
            assertEquals("1", sent.last().semantic!!.entities["phoneDuplex"])
            val invite = packet(id, "invite")
            receiver.receive(invite.copy(semantic = invite.semantic!!.copy(
                entities = invite.semantic!!.entities + ("phoneDuplex" to "1"))), true)
            assertEquals(PhonePhase.INCOMING, receiver.state.value.phase)
            receiver.accept()
            val accept = packet(id, "accept")
            caller.receive(accept.copy(semantic = accept.semantic!!.copy(entities = sent.last().semantic!!.entities)), true)
            assertTrue(caller.state.value.simultaneous)
            assertTrue(receiver.state.value.simultaneous)
            assertEquals(PhonePhase.ACTIVE, receiver.state.value.phase)
            caller.handOver(); receiver.handOver(); caller.mute(); caller.mute()
            assertFalse(sent.any { it.semantic!!.entities["phoneAction"] == "turn" })
            assertFalse(caller.state.value.muted)
            caller.finish(); assertEquals(PhonePhase.IDLE, caller.state.value.phase)
        } finally { scope.cancel() }
    }
    @Test fun decliningInvitationDoesNotCancelExistingPttCapture() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        var cancelled = false
        val session = PhoneSession(scope, { true }, { cancelled = true }, { 0L })
        try {
            session.receive(packet(java.util.UUID.randomUUID().toString(), "invite"), true)
            session.finish()
            assertFalse(cancelled)
        } finally { scope.cancel() }
    }
    private fun packet(id: String, action: String, origin: String = "peer") = IncomingPacket(
        id = "message", text = "Phone session", sourceLanguage = "en", targetLanguage = "en",
        priority = MessagePriority.NORMAL, sentAtMs = 0, packetBytes = 100,
        originId = origin, originName = "Peer", hopCount = 0, maxHops = 4, recipientId = "local",
        semantic = SemanticPayload(intent = SemanticIntent.UNKNOWN, confidence = 1f,
            entities = mapOf("phoneSession" to id, "phoneAction" to action)))

    @Test fun requiresMatchingPeerAndAcceptanceBeforeActive() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val signals = mutableListOf<String>()
        val session = PhoneSession(scope, { signals += it.semantic!!.entities.getValue("phoneAction"); true }, {}, { 0L })
        try {
            session.visible = true
            session.invite("peer", "Peer")
            val id = session.state.value.id
            assertEquals(PhonePhase.OUTGOING, session.state.value.phase)
            session.receive(packet(id, "accept", "other"), true)
            assertEquals(PhonePhase.OUTGOING, session.state.value.phase)
            session.receive(packet(id, "accept"), true)
            assertEquals(PhonePhase.ACTIVE, session.state.value.phase)
            session.mute()
            assertTrue(session.state.value.muted)
            assertFalse(session.state.value.myTurn)
            assertTrue("turn" in signals)
            session.finish()
            assertEquals(PhonePhase.IDLE, session.state.value.phase)
        } finally { scope.cancel() }
    }
    @Test fun invitationNeverAutomaticallyEnablesMicrophone() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = PhoneSession(scope, { true }, {}, { 0L })
        try {
            val id = java.util.UUID.randomUUID().toString()
            session.receive(packet(id, "invite"), false)
            assertEquals(PhonePhase.IDLE, session.state.value.phase)
            session.receive(packet(id, "invite"), true)
            assertEquals(PhonePhase.INCOMING, session.state.value.phase)
            session.accept()
            assertEquals(PhonePhase.INCOMING, session.state.value.phase)
            session.visible = true; session.accept()
            assertEquals(PhonePhase.ACTIVE, session.state.value.phase)
            assertFalse(session.state.value.myTurn)
        } finally { scope.cancel() }
    }
}
