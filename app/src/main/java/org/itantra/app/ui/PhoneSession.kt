package org.itantra.app.ui

import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import org.itantra.app.model.*
import org.itantra.app.transport.IncomingPacket

/** Foreground phrase calls. Simultaneous capture is negotiated; old peers retain turn-taking. */
class PhoneSession(private val scope: CoroutineScope, private val send: (RadioMessage) -> Boolean,
    private val cancelCapture: () -> Unit, private val clock: () -> Long = { android.os.SystemClock.elapsedRealtime() }) {
    private val mutable = MutableStateFlow(PhoneCall())
    val state = mutable.asStateFlow()
    private var timer: Job? = null
    private var lastSignal = 0L
    var visible = false
    var playbackBusy = false
    private fun now() = clock()
    fun invite(peer: String, name: String, simultaneous: Boolean = true) {
        if (state.value.phase != PhonePhase.IDLE || !visible) return
        mutable.value = PhoneCall(java.util.UUID.randomUUID().toString(), peer, name, PhonePhase.OUTGOING, simultaneous = simultaneous, myTurn = !simultaneous)
        if (!signal("invite")) { finish(false); return }
        watch()
    }
    fun accept() {
        if (state.value.phase != PhonePhase.INCOMING || !visible) return
        val isSimul = state.value.simultaneous
        if (!signal("accept")) { finish(false); return }
        mutable.value = state.value.copy(phase = PhonePhase.ACTIVE, myTurn = false)
    }
    fun finish(notify: Boolean = true) {
        if (state.value.phase == PhonePhase.IDLE) return
        if (notify) signal("end")
        timer?.cancel(); timer = null
        if (state.value.phase == PhonePhase.ACTIVE) cancelCapture()
        playbackBusy = false
        visible = false
        mutable.value = PhoneCall()
    }
    fun mute() {
        playbackBusy = false
        mutable.value = state.value.copy(muted = !state.value.muted)
        cancelCapture()
        if (!state.value.simultaneous && state.value.myTurn) handOver()
    }
    fun handOver() {
        if (state.value.phase != PhonePhase.ACTIVE || !state.value.myTurn || state.value.simultaneous) return
        mutable.value = state.value.copy(myTurn = false)
        signal("turn")
    }
    fun receive(packet: IncomingPacket, knownPeer: Boolean): Boolean {
        val fields = packet.semantic?.entities
        val action = fields?.get("phoneAction")
            ?: when {
                packet.text.startsWith("Phone session: invite") -> "invite"
                packet.text.startsWith("Phone session: accept") -> "accept"
                packet.text.startsWith("Phone session: turn") -> "turn"
                packet.text.startsWith("Phone session: end") -> "end"
                packet.text.startsWith("Phone session: ping") -> "ping"
                else -> null
            } ?: return false
        val id = fields?.get("phoneSession")?.takeIf { it.isNotBlank() } ?: packet.id
        if (!knownPeer) return true
        val call = state.value
        if (action == "invite" && call.phase == PhonePhase.IDLE) {
            val isSimul = fields?.get("phoneDuplex") == "1"
            mutable.value = PhoneCall(id, packet.originId, packet.originName, PhonePhase.INCOMING,
                simultaneous = isSimul, myTurn = false)
            watch()
        } else if (call.matches(id, packet.originId) || call.peerId == packet.originId || call.peerId == "*") {
            lastSignal = now()
            when(action) {
                "accept" -> if (call.phase == PhonePhase.OUTGOING) {
                    visible = true
                    val isSimul = fields?.get("phoneDuplex") == "1"
                    mutable.value = call.copy(
                        peerId = packet.originId,
                        peerName = packet.originName.ifBlank { call.peerName },
                        phase = PhonePhase.ACTIVE,
                        simultaneous = isSimul,
                        myTurn = !isSimul
                    )
                }
                "turn" -> if (call.phase == PhonePhase.ACTIVE) {
                    playbackBusy = false
                    mutable.value = call.copy(myTurn = true)
                }
                "end" -> finish(false)
            }
        }
        return true
    }
    fun keepAlive() {
        lastSignal = now()
    }
    private fun watch() {
        timer?.cancel(); lastSignal = now()
        timer = scope.launch {
            while (isActive) {
                delay(10000)
                if (now() - lastSignal > 60000) { finish(); break }
            }
        }
    }
    private fun signal(action: String): Boolean {
        val call = state.value
        return send(RadioMessage(text = "Phone session: $action", sourceLanguage = "en", targetLanguage = "en",
            direction = MessageDirection.SENT, recipientId = call.peerId, recipientName = call.peerName,
            semantic = SemanticPayload(intent = SemanticIntent.UNKNOWN, confidence = 1f,
                entities = mapOf("phoneSession" to call.id, "phoneAction" to action,
                    "phoneDuplex" to if (call.simultaneous) "1" else "0"))))
    }
}
