package org.itantra.app.ui

import android.app.ActivityManager
import android.app.Application
import android.content.Context
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import org.itantra.app.handsfree.HandsFreeCommand
import org.itantra.app.handsfree.HandsFreeCommandParser
import org.itantra.app.handsfree.HeyITantraService
import org.itantra.app.handsfree.WifiDirectAccessibilityService
import org.itantra.app.model.ConversationMode
import org.itantra.app.model.DeliveryState
import org.itantra.app.model.EmergencyPreset
import org.itantra.app.model.EmergencyPresets
import org.itantra.app.model.LanguageOption
import org.itantra.app.model.LinkKind
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SemanticPayload
import org.itantra.app.model.PhoneCall
import org.itantra.app.model.PhonePhase
import org.itantra.app.model.SupportedLanguages
import org.itantra.app.model.detectScriptLanguage
import org.itantra.app.model.scriptMatchesLanguage
import org.itantra.app.model.textFor
import org.itantra.app.data.ChatStore
import org.itantra.app.semantic.SemanticEngine
import org.itantra.app.transport.MessageCodec
import org.itantra.app.transport.BluetoothTransport
import org.itantra.app.transport.DirectLinkStatus
import org.itantra.app.transport.DirectContact
import org.itantra.app.transport.DirectPeer
import org.itantra.app.transport.LoraTransport
import org.itantra.app.transport.WifiDirectTransport
import org.itantra.app.speech.AsrEvent
import org.itantra.app.speech.AsrStatus
import org.itantra.app.speech.OfflineSpeechRecognizer
import org.itantra.app.speech.OfflineTtsState
import org.itantra.app.translation.OfflineTranslator
import org.itantra.app.translation.IndicTransInt8Engine
import org.itantra.app.translation.TranslationMethod
import org.itantra.app.translation.TranslationResult

enum class AppScreen { RADIO, CONTACTS, CONVERSATION, LINK, METRICS }
enum class LinkStatus { SEARCHING, CONNECTED, DISCONNECTED, UNSUPPORTED }
enum class DisasterRole { NORMAL, NEED_RESCUE, RESCUE_STATION }

data class MetricSnapshot(
    val lastPacketBytes: Int = 0,
    val lastLatencyMs: Long = 0,
    val messagesDelivered: Int = 0,
    val deliveryRate: Int = 100,
    val retries: Int = 0,
)

data class AppUiState(
    val screen: AppScreen = AppScreen.CONTACTS,
    val sourceLanguage: LanguageOption = SupportedLanguages[0],
    val targetLanguage: LanguageOption = SupportedLanguages[1],
    val mode: ConversationMode = ConversationMode.PUSH_TO_TALK,
    val phoneCall: PhoneCall = PhoneCall(),
    val isSpeakerOn: Boolean = true,
    val linkKind: LinkKind = LinkKind.WIFI_DIRECT,
    val linkStatus: LinkStatus = LinkStatus.DISCONNECTED,
    val peerName: String = "No peer connected",
    val linkDetail: String = "Open Link on both phones and start discovery",
    val connectedPeers: Int = 0,
    val isRelayOwner: Boolean = false,
    val activePeerAddress: String? = null,
    val wifiGroupFormed: Boolean = false,
    val appHandshakeComplete: Boolean = false,
    val linkTestRunning: Boolean = false,
    val linkTestResult: String? = null,
    val draft: String = "",
    val semanticPreview: SemanticPayload? = null,
    val messages: List<RadioMessage> = listOf(
        RadioMessage(
            text = "System ready. Open Link on each phone to create a Wi‑Fi Direct relay group.",
            sourceLanguage = "en",
            targetLanguage = "en",
            direction = MessageDirection.SYSTEM,
            state = DeliveryState.ACKNOWLEDGED,
        )
    ),
    val isHoldingToTalk: Boolean = false,
    val asrStatus: AsrStatus = AsrStatus.LOADING,
    val asrDetail: String = "Preparing offline English model",
    val partialTranscript: String = "",
    val asrInputLevel: Float = 0f,
    val lastRecognitionMs: Long = 0,
    val modelLoadMs: Long = 0,
    val ttsReady: Boolean = false,
    val ttsDetail: String = "Preparing bundled open-source voices",
    val lastTtsSynthesisMs: Long = 0,
    val lastTtsAudioMs: Long = 0,
    val lastTtsRtf: Float = 0f,
    val ttsPlaybackRevision: Long = 0,
    val hasMicrophonePermission: Boolean = false,
    val hasNearbyPermission: Boolean = false,
    val hasBluetoothPermission: Boolean = false,
    val metrics: MetricSnapshot = MetricSnapshot(),
    val peers: List<DirectPeer> = emptyList(),
    val contacts: List<DirectContact> = emptyList(),
    val onlineContactIds: Set<String> = emptySet(),
    val selectedContactId: String? = null,
    val selectedContactName: String = "Everyone",
    val chatSearch: String = "",
    val profileName: String = "iTantra user",
    val listeningLanguage: LanguageOption = SupportedLanguages[1],
    val notice: String? = null,
    val disasterRole: DisasterRole = DisasterRole.NORMAL,
    val handsFreeEnabled: Boolean = false,
    val handsFreeDetail: String = "Hands-free mode is off",
    val wifiDirectAssistEnabled: Boolean = false,
    val handsFreeSessionActive: Boolean = false,
    val handsFreePrompt: String = "",
    val handsFreeHeardText: String = "",
    val isDarkMode: Boolean = false,
    val voicePlaybackSpeed: Float = 1.0f,
    val hardwareTelemetry: HardwareTelemetry = HardwareTelemetry(),
)

data class HardwareTelemetry(
    val appRamMb: Int = 0,
    val avgRamMb: Int = 0,
    val peakRamMb: Int = 0,
    val deviceAvailMemGb: Float = 0f,
    val deviceTotalMemGb: Float = 0f,
    val cpuPercent: Float = 0f,
    val avgCpuPercent: Float = 0f,
    val coreCount: Int = Runtime.getRuntime().availableProcessors(),
)

data class SpeechRequest(
    val text: String,
    val languageCode: String,
    val emergency: Boolean,
    val stctsProsody: String? = null,
    val messageId: String? = null,
    val playbackSpeed: Float = 1.0f,
)

sealed interface SystemUiRequest {
    data object OpenWifiDirectAssist : SystemUiRequest
    data object OpenAccessibilitySettings : SystemUiRequest
}

class ITantraViewModel(application: Application) : AndroidViewModel(application) {
    private val conversationLanguages = ConversationLanguagePreferences(
        application.getSharedPreferences("itantra-conversation-languages", Application.MODE_PRIVATE))
    private val rescuePreferences = application.getSharedPreferences("itantra-rescue-role", Application.MODE_PRIVATE)
    private val settingsPreferences = application.getSharedPreferences("itantra-settings", Application.MODE_PRIVATE)
    private val playbackPreferences = application.getSharedPreferences("itantra-playback-settings", Application.MODE_PRIVATE)
    private val savedDisasterRole = runCatching {
        DisasterRole.valueOf(rescuePreferences.getString("role", DisasterRole.NORMAL.name) ?: DisasterRole.NORMAL.name)
    }.getOrDefault(DisasterRole.NORMAL)
    private val wifiDirect = WifiDirectTransport(application)
    private val bluetooth = BluetoothTransport(application)
    private val lora = LoraTransport(application)
    private val offlineAsr = OfflineSpeechRecognizer(application)
    private val neuralTranslator = IndicTransInt8Engine(application)
    private val chatStore = ChatStore(application)
    private val storedMessages = chatStore.loadMessages()
    private val storedContacts = chatStore.loadContacts()
    private val defaultProfileName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "iTantra user" }
    private val _uiState = MutableStateFlow(AppUiState(
        messages = AppUiState().messages + storedMessages,
        contacts = storedContacts,
        profileName = chatStore.profileName(defaultProfileName),
        listeningLanguage = SupportedLanguages.firstOrNull { it.code == chatStore.profileLanguage() } ?: SupportedLanguages[1],
        disasterRole = savedDisasterRole,
        handsFreeEnabled = HeyITantraService.isEnabled(application),
        handsFreeDetail = HeyITantraService.detail(application),
        wifiDirectAssistEnabled = WifiDirectAccessibilityService.isEnabled(application),
        isDarkMode = settingsPreferences.getBoolean("dark-mode", false),
        voicePlaybackSpeed = playbackPreferences.getFloat("playback-speed", 1.0f),
    ))
    val uiState = _uiState.asStateFlow()

    private val _speechRequests = MutableSharedFlow<SpeechRequest>(extraBufferCapacity = 4)
    val speechRequests = _speechRequests.asSharedFlow()
    private val _systemUiRequests = MutableSharedFlow<SystemUiRequest>(extraBufferCapacity = 4)
    val systemUiRequests = _systemUiRequests.asSharedFlow()
    private var sendTranscriptOnFinal = false
    private val callLanguageMutex = kotlinx.coroutines.sync.Mutex()
    private var callLanguageRevision = 0
    private var callLanguageChanging = false
    private val callAudio by lazy { getApplication<Application>().getSystemService(android.content.Context.AUDIO_SERVICE) as android.media.AudioManager }
    private var previousAudioMode: Int? = null
    private var previousSpeakerOn: Boolean? = null
    private fun updateCallAudio(active: Boolean) {
        if (active && previousAudioMode == null) {
            previousAudioMode = callAudio.mode
            previousSpeakerOn = callAudio.isSpeakerphoneOn
            runCatching {
                callAudio.mode = android.media.AudioManager.MODE_IN_COMMUNICATION
                callAudio.isSpeakerphoneOn = _uiState.value.isSpeakerOn
            }
        } else if (!active) {
            previousAudioMode?.let { mode -> runCatching {
                if (callAudio.mode == android.media.AudioManager.MODE_IN_COMMUNICATION) callAudio.mode = mode
                previousSpeakerOn?.let { callAudio.isSpeakerphoneOn = it }
            } }
            previousAudioMode = null
            previousSpeakerOn = null
        }
    }

    fun toggleSpeakerphone() {
        val next = !_uiState.value.isSpeakerOn
        runCatching {
            callAudio.isSpeakerphoneOn = next
        }
        _uiState.update { it.copy(isSpeakerOn = next) }
    }
    private val phone = PhoneSession(viewModelScope, ::activeSend, {
        offlineAsr.cancelSession()
        _uiState.update { it.copy(isHoldingToTalk = false) }
    })

    fun phoneVisibility(visible: Boolean) { phone.visible = visible; if (!visible && phone.state.value.phase == PhonePhase.ACTIVE) phone.finish() }
    fun startPhoneCall() {
        val state = _uiState.value
        val peer = state.contacts.firstOrNull { it.id == state.selectedContactId && it.connected }
            ?: state.contacts.firstOrNull { it.id in state.onlineContactIds && it.id != "*" && it.connected }
            ?: if (state.linkKind == LinkKind.LORA) DirectContact("*", "LoRa Broadcast (All Stations)", "hi", connected = true) else null
        if (peer == null || !state.hasMicrophonePermission || state.asrStatus != AsrStatus.READY || state.isHoldingToTalk) {
            val reason = when {
                peer == null -> "Connect a direct 1-on-1 contact to call"
                !state.hasMicrophonePermission -> "Microphone permission is required for voice call"
                state.asrStatus != AsrStatus.READY -> "Speech recognition is initializing"
                state.isHoldingToTalk -> "Release push-to-talk to place a call"
                else -> "Connect a contact and wait for the microphone to be ready"
            }
            _uiState.update { it.copy(notice = reason) }; return
        }
        if (state.selectedContactId != peer.id) selectContact(peer)
        phone.invite(peer.id, peer.name, simultaneous = state.linkKind != LinkKind.LORA)
    }
    fun acceptPhoneCall() {
        if (!_uiState.value.hasMicrophonePermission) { _uiState.update { it.copy(notice = "Enable microphone permission first") }; return }
        val callPeerId = phone.state.value.peerId
        val peer = _uiState.value.contacts.firstOrNull { it.id == callPeerId }
            ?: DirectContact(callPeerId, phone.state.value.peerName, "hi", connected = true).also {
                chatStore.upsertContact(it)
                _uiState.update { state -> state.copy(contacts = (state.contacts + it).distinctBy { c -> c.id }) }
            }
        offlineAsr.cancelSession(); sendTranscriptOnFinal = false
        selectContact(peer); phone.accept()
    }
    fun endPhoneCall() = phone.finish()
    fun mutePhoneCall() = phone.mute()
    private fun phoneControl(packet: org.itantra.app.transport.IncomingPacket): Boolean {
        val action = packet.semantic?.entities?.get("phoneAction")
            ?: when {
                packet.text.startsWith("Phone session: invite") -> "invite"
                packet.text.startsWith("Phone session: accept") -> "accept"
                packet.text.startsWith("Phone session: turn") -> "turn"
                packet.text.startsWith("Phone session: end") -> "end"
                packet.text.startsWith("Phone session: ping") -> "ping"
                else -> null
            }
        if (action != null) {
            // Do not replace an in-progress PTT recording with an incoming invitation.
            if (action == "invite" && _uiState.value.asrStatus in setOf(AsrStatus.LISTENING, AsrStatus.PROCESSING)) return true
            val knownPeer = packet.originId in _uiState.value.onlineContactIds ||
                _uiState.value.contacts.any { it.id == packet.originId } ||
                _uiState.value.linkStatus == LinkStatus.CONNECTED
            return phone.receive(packet, knownPeer)
        }
        return false
    }
    fun pausePhoneForPlayback() {
        if (phone.state.value.phase == PhonePhase.ACTIVE && !phone.state.value.simultaneous) { phone.playbackBusy = true; offlineAsr.cancelSession() }
    }
    private var handsFreeCommandPending = false
    private var handsFreeRetryCount = 0
    private var handsFreeSessionGeneration = 0
    private var continuousTranscriptSent = ""
    private val pendingMessages = linkedMapOf<String, RadioMessage>()
    private val retrySchedule = org.itantra.app.transport.RetrySchedule()
    private var restoredRescueRole = false
    private var wifiAssistFallbackJob: Job? = null

    init {
        viewModelScope.launch { phone.state.collect { call ->
            updateCallAudio(call.phase == PhonePhase.ACTIVE)
            _uiState.update { state ->
                val newContactId = if (call.phase != PhonePhase.IDLE && call.peerId.isNotBlank()) call.peerId else state.selectedContactId
                val newContactName = if (call.phase != PhonePhase.IDLE && call.peerName.isNotBlank()) call.peerName else state.selectedContactName
                state.copy(
                    phoneCall = call,
                    selectedContactId = newContactId,
                    selectedContactName = newContactName
                )
            }
            if (call.phase == PhonePhase.IDLE) HeyITantraService.resume(getApplication(), delayMs = 1000L)
            else HeyITantraService.pause(getApplication())
        } }
        viewModelScope.launch {
            while (true) {
                delay(250L)
                val call = phone.state.value
                if (call.phase != PhonePhase.ACTIVE) continue
                val state = _uiState.value
                if (!phone.visible || state.linkStatus != LinkStatus.CONNECTED) { phone.finish(); continue }
                if (!callLanguageChanging && (call.simultaneous || call.myTurn) && !call.muted && (call.simultaneous || !phone.playbackBusy) && state.asrStatus == AsrStatus.READY) {
                        sendTranscriptOnFinal = false
                        val started = offlineAsr.startListening(autoEndpoint = true, communication = call.simultaneous)
                        _uiState.update { it.copy(isHoldingToTalk = started) }
                }
            }
        }
        viewModelScope.launch {
            combine(wifiDirect.messageTxBytes, bluetooth.messageTxBytes, lora.messageTxBytes) { wifi: Map<String, Long>, bt: Map<String, Long>, lr: Map<String, Long> ->
                wifi + bt + lr
            }.collect { counts: Map<String, Long> ->
                _uiState.update { state -> state.copy(messages = state.messages.map { message ->
                    if (message.direction == MessageDirection.SENT && counts.containsKey(message.id))
                        message.copy(measuredWifiTxBytes = counts[message.id]) else message
                }) }
            }
        }
        updateAsrKnownNames(_uiState.value.profileName, _uiState.value.contacts)
        wifiDirect.updatePreferredLanguage(_uiState.value.listeningLanguage.code)
        bluetooth.updatePreferredLanguage(_uiState.value.listeningLanguage.code)
        lora.updatePreferredLanguage(_uiState.value.listeningLanguage.code)
        storedMessages.filter { it.direction == MessageDirection.SENT && it.state in setOf(DeliveryState.QUEUED, DeliveryState.SENT) }
            .forEach { pendingMessages[it.id] = it }
        viewModelScope.launch {
            while (true) {
                delay(5_000L)
                if (_uiState.value.linkKind == LinkKind.WIFI_DIRECT && _uiState.value.linkStatus == LinkStatus.CONNECTED)
                    flushPendingMessages()
            }
        }
        viewModelScope.launch {
            wifiDirect.state.collect { direct ->
                _uiState.update { current ->
                    if (current.linkKind != LinkKind.WIFI_DIRECT) current else current.copy(
                        linkStatus = when (direct.status) {
                            DirectLinkStatus.DISCOVERING, DirectLinkStatus.CONNECTING -> LinkStatus.SEARCHING
                            DirectLinkStatus.CONNECTED -> LinkStatus.CONNECTED
                            DirectLinkStatus.UNSUPPORTED -> LinkStatus.UNSUPPORTED
                            else -> LinkStatus.DISCONNECTED
                        },
                        peerName = direct.peerName,
                        linkDetail = direct.detail,
                        connectedPeers = direct.connectedPeers,
                        isRelayOwner = direct.isRelayOwner,
                        activePeerAddress = direct.activePeerAddress,
                        wifiGroupFormed = direct.wifiGroupFormed,
                        appHandshakeComplete = direct.appHandshakeComplete,
                        linkTestRunning = if (!direct.appHandshakeComplete) false else current.linkTestRunning,
                        linkTestResult = if (!direct.appHandshakeComplete) null else current.linkTestResult,
                        notice = if (direct.status == DirectLinkStatus.ERROR) direct.detail else current.notice,
                    )
                }
                if (direct.status == DirectLinkStatus.CONNECTED) flushPendingMessages()
            }
        }
        viewModelScope.launch {
            wifiDirect.peers.collect { peers ->
                if (_uiState.value.linkKind == LinkKind.WIFI_DIRECT) _uiState.update { it.copy(peers = peers) }
            }
        }
        viewModelScope.launch {
            wifiDirect.contacts.collect { contacts ->
                if (_uiState.value.linkKind != LinkKind.WIFI_DIRECT) return@collect
                contacts.forEach(chatStore::upsertContact)
                val liveByName = contacts.associateBy { it.name.trim().lowercase() }
                val liveById = contacts.associateBy { it.id }
                val allContacts = (contacts + chatStore.loadContacts())
                val merged = allContacts
                    .distinctBy { it.name.trim().lowercase().ifBlank { it.id } }
                    .map { contact ->
                        liveByName[contact.name.trim().lowercase()] ?: liveById[contact.id] ?: contact.copy(connected = false)
                    }
                _uiState.update { state ->
                    val singleLivePeer = if (liveById.size == 1) liveById.values.first() else null
                    val selectedLivePeer = liveById[state.selectedContactId]
                        ?: liveByName[state.selectedContactName.trim().lowercase()]
                        ?: singleLivePeer
                    state.copy(
                        contacts = merged,
                        onlineContactIds = liveById.keys,
                        selectedContactId = selectedLivePeer?.id ?: state.selectedContactId,
                        selectedContactName = selectedLivePeer?.name ?: state.selectedContactName,
                        notice = if (state.screen == AppScreen.CONVERSATION && state.linkKind != LinkKind.LORA && state.selectedContactId != null && state.selectedContactId !in liveById) {
                            "Contact offline · new messages remain queued"
                        } else null,
                    )
                }
                updateAsrKnownNames(_uiState.value.profileName, merged)
                if (contacts.isNotEmpty()) flushPendingMessages()
            }
        }
        viewModelScope.launch {
            wifiDirect.incoming.collect { packet ->
                if (phoneControl(packet)) return@collect
                pausePhoneForPlayback()
                if (packet.originId.isNotBlank() && _uiState.value.contacts.none { it.id == packet.originId }) {
                    val newContact = DirectContact(packet.originId, packet.originName, packet.sourceLanguage, connected = true)
                    chatStore.upsertContact(newContact)
                    _uiState.update { it.copy(contacts = (it.contacts + newContact).distinctBy { c -> c.id }) }
                }
                val latency = (System.currentTimeMillis() - packet.sentAtMs).coerceAtLeast(0)
                val effectiveTarget = if (packet.sourceLanguage != packet.targetLanguage) {
                    packet.targetLanguage
                } else if (_uiState.value.listeningLanguage.code != packet.sourceLanguage && packet.recipientId == null) {
                    _uiState.value.listeningLanguage.code
                } else {
                    packet.targetLanguage
                }
                val translation = translateIncoming(packet.text, packet.sourceLanguage, effectiveTarget, packet.semantic)
                val renderedText = translation.text
                val openConversation = packet.recipientId != null &&
                    _uiState.value.screen == AppScreen.CONVERSATION &&
                    _uiState.value.selectedContactId == packet.originId
                val received = RadioMessage(
                    id = packet.id,
                    text = renderedText,
                    sourceLanguage = packet.sourceLanguage,
                    targetLanguage = effectiveTarget,
                    priority = packet.priority,
                    direction = MessageDirection.RECEIVED,
                    state = DeliveryState.ACKNOWLEDGED,
                    sentAtMs = packet.sentAtMs,
                    latencyMs = latency,
                    packetBytes = packet.packetBytes,
                    semantic = packet.semantic,
                    recipientId = packet.recipientId,
                    recipientName = packet.recipientName,
                    senderId = packet.originId,
                    senderName = packet.originName,
                    readAtMs = if (openConversation) System.currentTimeMillis() else null,
                    originalText = translation.originalText,
                    translationMethod = translation.method,
                    translationConfidence = translation.confidence,
                )
                chatStore.saveMessage(received)
                _uiState.update { state -> state.copy(
                    messages = appendMessage(state.messages, received),
                    metrics = state.metrics.copy(
                        lastPacketBytes = packet.packetBytes,
                        lastLatencyMs = latency,
                        messagesDelivered = state.metrics.messagesDelivered + 1,
                    ),
                ) }
                if (openConversation) wifiDirect.sendReadReceipts(listOf(received.id))
                val detectedScript = detectScriptLanguage(renderedText)
                val spokenLanguage = when {
                    scriptMatchesLanguage(detectedScript, effectiveTarget) -> effectiveTarget
                    detectedScript != null && detectedScript in SupportedLanguages.map { it.code } -> detectedScript
                    translation.method != org.itantra.app.translation.TranslationMethod.NONE -> effectiveTarget
                    packet.sourceLanguage != packet.targetLanguage -> effectiveTarget
                    else -> packet.sourceLanguage
                }
                _speechRequests.emit(SpeechRequest(
                    text = renderedText,
                    languageCode = spokenLanguage,
                    emergency = packet.priority == MessagePriority.EMERGENCY,
                    stctsProsody = if (spokenLanguage == "en" && renderedText == packet.text) packet.semantic?.entities?.get(org.itantra.stcts.StctsSpeechCodec.ENTITY) else null,
                    messageId = packet.id,
                    playbackSpeed = _uiState.value.voicePlaybackSpeed,
                ))
            }
        }
        viewModelScope.launch {
            wifiDirect.acknowledged.collect { messageId ->
                acknowledge(messageId)
                _uiState.update { state -> state.copy(
                    metrics = state.metrics.copy(messagesDelivered = state.metrics.messagesDelivered + 1),
                ) }
            }
        }
        viewModelScope.launch {
            wifiDirect.readReceipts.collect { (messageId, readAtMs) ->
                chatStore.updateDelivery(messageId, DeliveryState.READ)
                _uiState.update { state -> state.copy(messages = state.messages.map { message ->
                    if (message.id == messageId && message.direction == MessageDirection.SENT) {
                        message.copy(state = DeliveryState.READ, readAtMs = readAtMs)
                    } else message
                }) }
            }
        }
        viewModelScope.launch {
            wifiDirect.probeResults.collect { latencyMs ->
                _uiState.update {
                    it.copy(
                        linkTestRunning = false,
                        linkTestResult = "Verified · ${latencyMs} ms round trip",
                        notice = "iTantra link verified in ${latencyMs} ms",
                    )
                }
            }
        }
        viewModelScope.launch {
            bluetooth.state.collect { direct ->
                _uiState.update { current ->
                    if (current.linkKind != LinkKind.BLUETOOTH) current else current.copy(
                        linkStatus = when (direct.status) {
                            DirectLinkStatus.DISCOVERING, DirectLinkStatus.CONNECTING -> LinkStatus.SEARCHING
                            DirectLinkStatus.CONNECTED -> LinkStatus.CONNECTED
                            DirectLinkStatus.UNSUPPORTED -> LinkStatus.UNSUPPORTED
                            else -> LinkStatus.DISCONNECTED
                        },
                        peerName = direct.peerName,
                        linkDetail = direct.detail,
                        connectedPeers = direct.connectedPeers,
                        isRelayOwner = direct.isRelayOwner,
                        activePeerAddress = direct.activePeerAddress,
                        wifiGroupFormed = direct.wifiGroupFormed,
                        appHandshakeComplete = direct.appHandshakeComplete,
                        linkTestRunning = if (!direct.appHandshakeComplete) false else current.linkTestRunning,
                        linkTestResult = if (!direct.appHandshakeComplete) null else current.linkTestResult,
                        notice = if (direct.status == DirectLinkStatus.ERROR) direct.detail else current.notice,
                    )
                }
                if (direct.status == DirectLinkStatus.CONNECTED && _uiState.value.linkKind == LinkKind.BLUETOOTH) flushPendingMessages()
            }
        }
        viewModelScope.launch {
            bluetooth.peers.collect { peers ->
                if (_uiState.value.linkKind == LinkKind.BLUETOOTH) _uiState.update { it.copy(peers = peers) }
            }
        }
        viewModelScope.launch {
            bluetooth.contacts.collect { contacts ->
                if (_uiState.value.linkKind != LinkKind.BLUETOOTH) return@collect
                contacts.forEach(chatStore::upsertContact)
                val liveById = contacts.associateBy { it.id }
                val merged = (chatStore.loadContacts() + contacts).distinctBy { it.id }.map { saved ->
                    liveById[saved.id]?.copy(connected = true) ?: saved.copy(connected = false)
                }
                _uiState.update { state ->
                    val singleLivePeer = if (liveById.size == 1) liveById.values.first() else null
                    val selectedLivePeer = if (state.selectedContactId != null && state.selectedContactId in liveById) liveById[state.selectedContactId] else singleLivePeer
                    state.copy(
                        contacts = merged,
                        onlineContactIds = liveById.keys,
                        selectedContactId = selectedLivePeer?.id ?: state.selectedContactId,
                        selectedContactName = selectedLivePeer?.name ?: state.selectedContactName,
                        notice = if (state.screen == AppScreen.CONVERSATION && state.linkKind != LinkKind.LORA && state.selectedContactId != null && state.selectedContactId !in liveById) {
                            "Contact offline · new messages remain queued"
                        } else state.notice,
                    )
                }
                updateAsrKnownNames(_uiState.value.profileName, merged)
                if (contacts.isNotEmpty()) flushPendingMessages()
            }
        }
        viewModelScope.launch {
            bluetooth.incoming.collect { packet -> handleIncomingPacket(packet, bluetooth::sendReadReceipts) }
        }
        viewModelScope.launch {
            bluetooth.acknowledged.collect { messageId ->
                acknowledge(messageId)
                _uiState.update { state -> state.copy(metrics = state.metrics.copy(messagesDelivered = state.metrics.messagesDelivered + 1)) }
            }
        }
        viewModelScope.launch {
            bluetooth.readReceipts.collect { (messageId, readAtMs) -> applyReadReceipt(messageId, readAtMs) }
        }
        viewModelScope.launch {
            bluetooth.probeResults.collect { latencyMs ->
                _uiState.update {
                    it.copy(
                        linkTestRunning = false,
                        linkTestResult = "Verified · ${latencyMs} ms round trip",
                        notice = "Bluetooth link verified in ${latencyMs} ms",
                    )
                }
            }
        }
        viewModelScope.launch {
            lora.state.collect { direct ->
                _uiState.update { current ->
                    if (current.linkKind != LinkKind.LORA) current else current.copy(
                        linkStatus = when (direct.status) {
                            DirectLinkStatus.CONNECTING -> LinkStatus.SEARCHING
                            DirectLinkStatus.CONNECTED -> LinkStatus.CONNECTED
                            DirectLinkStatus.UNSUPPORTED -> LinkStatus.UNSUPPORTED
                            else -> LinkStatus.DISCONNECTED
                        },
                        peerName = if (direct.status == DirectLinkStatus.CONNECTED) "XIAO ESP32S3 LoRa Bridge" else "No LoRa dongle connected",
                        linkDetail = direct.detail,
                        connectedPeers = if (direct.status == DirectLinkStatus.CONNECTED) 1 else 0,
                        activePeerAddress = direct.activePeerAddress,
                        wifiGroupFormed = direct.status == DirectLinkStatus.CONNECTED,
                        appHandshakeComplete = direct.status == DirectLinkStatus.CONNECTED,
                        linkTestRunning = if (direct.status != DirectLinkStatus.CONNECTED) false else current.linkTestRunning,
                        linkTestResult = if (direct.status != DirectLinkStatus.CONNECTED) null else current.linkTestResult,
                        notice = if (direct.status == DirectLinkStatus.CONNECTED) "📡 LoRa SX1262 Active on IN865 (865.2 MHz)" else current.notice,
                    )
                }
                if (direct.status == DirectLinkStatus.CONNECTED && _uiState.value.linkKind == LinkKind.LORA) flushPendingMessages()
            }
        }
        viewModelScope.launch {
            lora.peers.collect { peers ->
                if (_uiState.value.linkKind == LinkKind.LORA) _uiState.update { it.copy(peers = peers) }
            }
        }
        viewModelScope.launch {
            lora.contacts.collect { contacts ->
                if (_uiState.value.linkKind != LinkKind.LORA) return@collect
                contacts.forEach(chatStore::upsertContact)
                val liveById = contacts.associateBy { it.id }
                val loraBroadcastContact = DirectContact(
                    id = "*",
                    name = "LoRa Broadcast (All Stations)",
                    languageCode = "hi",
                    connected = true
                )
                val allContacts = (contacts + chatStore.loadContacts() + loraBroadcastContact).distinctBy { it.id }
                val merged = allContacts.map { saved ->
                    if (saved.id == "*") loraBroadcastContact
                    else liveById[saved.id]?.copy(connected = true) ?: saved.copy(connected = false)
                }
                _uiState.update { state ->
                    val livePeerIds = liveById.keys + setOf("*")
                    val singleLivePeer = if (liveById.size == 1) liveById.values.first() else null
                    val selectedLivePeer = if (state.selectedContactId != null && state.selectedContactId in liveById) liveById[state.selectedContactId] else singleLivePeer
                    state.copy(
                        contacts = merged,
                        onlineContactIds = livePeerIds,
                        selectedContactId = selectedLivePeer?.id ?: state.selectedContactId ?: "*",
                        selectedContactName = selectedLivePeer?.name ?: state.selectedContactName,
                        notice = if (state.screen == AppScreen.CONVERSATION && state.linkKind != LinkKind.LORA && state.selectedContactId != null && state.selectedContactId !in liveById) {
                            "Contact offline · new messages remain queued"
                        } else state.notice,
                    )
                }
                updateAsrKnownNames(_uiState.value.profileName, merged)
                if (contacts.isNotEmpty()) flushPendingMessages()
            }
        }
        viewModelScope.launch {
            lora.incoming.collect { packet -> handleIncomingPacket(packet, lora::sendReadReceipts) }
        }
        viewModelScope.launch {
            lora.acknowledged.collect { messageId ->
                acknowledge(messageId)
                _uiState.update { state -> state.copy(metrics = state.metrics.copy(messagesDelivered = state.metrics.messagesDelivered + 1)) }
            }
        }
        viewModelScope.launch {
            lora.readReceipts.collect { (messageId, readAtMs) -> applyReadReceipt(messageId, readAtMs) }
        }
        viewModelScope.launch {
            lora.probeResults.collect { latencyMs ->
                _uiState.update {
                    it.copy(
                        linkTestRunning = false,
                        linkTestResult = "Verified · ${latencyMs} ms round trip (LoRa)",
                        notice = "LoRa link verified in ${latencyMs} ms",
                    )
                }
            }
        }
        org.itantra.app.transport.UsbDongleReceiver.onDongleAttachedListener = { device ->
            lora.attachDevice(device)
            selectLink(LinkKind.LORA)
        }
        org.itantra.app.transport.UsbDongleReceiver.onDongleDetachedListener = {
            lora.detachDevice()
            _uiState.update { it.copy(notice = "LoRa Dongle Disconnected") }
        }
        viewModelScope.launch {
            offlineAsr.state.collect { asr ->
                _uiState.update {
                    it.copy(
                        asrStatus = asr.status,
                        asrDetail = asr.detail,
                        partialTranscript = asr.partialText,
                        asrInputLevel = asr.inputLevel,
                        lastRecognitionMs = asr.lastRecognitionMs,
                        modelLoadMs = asr.modelLoadMs,
                    )
                }
            }
        }
        viewModelScope.launch {
            offlineAsr.events.collect { event ->
                when (event) {
                    is AsrEvent.Segment -> {
                        if (handsFreeCommandPending) {
                            _uiState.update { it.copy(handsFreeHeardText = event.transcript) }
                        } else {
                            _uiState.update { it.copy(draft = event.transcript, semanticPreview = analyzePreview(event.transcript)) }
                            if (_uiState.value.mode == ConversationMode.CONTINUOUS && _uiState.value.linkStatus == LinkStatus.CONNECTED) {
                                send(event.text, MessagePriority.NORMAL)
                                continuousTranscriptSent = event.transcript
                            }
                        }
                    }
                    is AsrEvent.Final -> {
                        if (event.callGeneration != null && (phone.state.value.phase != PhonePhase.ACTIVE ||
                            !offlineAsr.isCurrentCallResult(event.callGeneration))) return@collect
                        if (phone.state.value.phase == PhonePhase.ACTIVE) {
                            val call = phone.state.value
                            if ((call.simultaneous || call.myTurn) && !call.muted && (call.simultaneous || !phone.playbackBusy) && event.text.isNotBlank()) {
                                send(event.text, MessagePriority.NORMAL, recordedDurationMs = event.recordedDurationMs)
                            }
                            _uiState.update { it.copy(isHoldingToTalk = call.simultaneous && !call.muted) }
                            if (_uiState.value.linkKind == LinkKind.LORA) {
                                viewModelScope.launch {
                                    delay(400L)
                                    phone.handOver()
                                }
                            } else {
                                phone.handOver()
                            }
                            return@collect
                        }
                        if (handsFreeCommandPending) {
                            handsFreeCommandPending = false
                            sendTranscriptOnFinal = false
                            continuousTranscriptSent = ""
                            _uiState.update { it.copy(isHoldingToTalk = false, handsFreeHeardText = event.text) }
                            if (event.text.isBlank()) retryHandsFreeCommand()
                            else executeHandsFreeCommand(event.text)
                        } else {
                            _uiState.update { it.copy(isHoldingToTalk = false, draft = event.text, semanticPreview = analyzePreview(event.text)) }
                            when {
                                sendTranscriptOnFinal && event.text.isNotBlank() -> send(event.text, MessagePriority.NORMAL, event.stctsProsody, event.recordedDurationMs)
                                _uiState.value.mode == ConversationMode.CONTINUOUS && _uiState.value.linkStatus == LinkStatus.CONNECTED && event.text.isNotBlank() -> {
                                    val unsentTail = event.text.removePrefix(continuousTranscriptSent).trim()
                                    if (unsentTail.isNotBlank()) send(unsentTail, MessagePriority.NORMAL,
                                        if (unsentTail == event.text) event.stctsProsody else null,
                                        if (unsentTail == event.text) event.recordedDurationMs else 0)
                                }
                                event.text.isBlank() -> _uiState.update { it.copy(notice = "No speech detected — hold the button and speak clearly") }
                            }
                            sendTranscriptOnFinal = false
                            continuousTranscriptSent = ""
                            HeyITantraService.resume(getApplication(), delayMs = 1_000L)
                        }
                    }
                    is AsrEvent.Failure -> {
                        if (phone.state.value.phase == PhonePhase.ACTIVE) {
                            phone.finish()
                            _uiState.update { it.copy(notice = "Phone session stopped: ${event.message}") }
                            return@collect
                        }
                        val wasHandsFreeCommand = handsFreeCommandPending
                        handsFreeCommandPending = false
                        sendTranscriptOnFinal = false
                        _uiState.update { it.copy(isHoldingToTalk = false, notice = event.message) }
                        if (wasHandsFreeCommand) retryHandsFreeCommand()
                        else HeyITantraService.resume(getApplication(), delayMs = 2_000L)
                    }
                }
            }
        }
        offlineAsr.prepare(_uiState.value.sourceLanguage.code)
        startHardwareTelemetryMonitoring()
    }

    fun setVoicePlaybackSpeed(speed: Float) {
        val valid = if (speed in 0.5f..2.5f) speed else 1.0f
        playbackPreferences.edit().putFloat("playback-speed", valid).apply()
        _uiState.update {
            it.copy(
                voicePlaybackSpeed = valid,
                notice = "Voice playback speed set to ${valid}x",
            )
        }
    }

    fun cycleVoicePlaybackSpeed() {
        val speeds = listOf(1.0f, 1.25f, 1.5f, 2.0f, 0.75f)
        val current = _uiState.value.voicePlaybackSpeed
        val nextIndex = (speeds.indexOfFirst { kotlin.math.abs(it - current) < 0.05f } + 1) % speeds.size
        setVoicePlaybackSpeed(speeds[nextIndex])
    }

    private fun startHardwareTelemetryMonitoring() {
        viewModelScope.launch(Dispatchers.Default) {
            val activityManager = getApplication<Application>().getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            val pid = android.os.Process.myPid()
            val coreCount = Runtime.getRuntime().availableProcessors().coerceAtLeast(1)

            var lastCpuTimeMs = runCatching { android.os.Process.getElapsedCpuTime() }.getOrDefault(0L)
            var lastRealtimeMs = android.os.SystemClock.elapsedRealtime()

            val ramSamples = ArrayDeque<Int>()
            val cpuSamples = ArrayDeque<Float>()
            var maxRamMb = 0

            while (isActive) {
                try {
                    // RAM Measurement
                    var currentAppRamMb = 0
                    if (activityManager != null) {
                        val pssArray = runCatching { activityManager.getProcessMemoryInfo(intArrayOf(pid)) }.getOrNull()
                        if (!pssArray.isNullOrEmpty()) {
                            currentAppRamMb = (pssArray[0].totalPss / 1024).coerceAtLeast(1)
                        }
                    }
                    if (currentAppRamMb <= 0) {
                        val jvmHeap = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024)
                        val nativeHeap = android.os.Debug.getNativeHeapAllocatedSize() / (1024 * 1024)
                        currentAppRamMb = (jvmHeap + nativeHeap).toInt().coerceAtLeast(1)
                    }

                    if (currentAppRamMb > maxRamMb) maxRamMb = currentAppRamMb

                    ramSamples.addLast(currentAppRamMb)
                    if (ramSamples.size > 60) ramSamples.removeFirst()
                    val avgRamMb = ramSamples.average().toInt()

                    var availMemGb = 0f
                    var totalMemGb = 0f
                    if (activityManager != null) {
                        runCatching {
                            activityManager.getMemoryInfo(memInfo)
                            availMemGb = memInfo.availMem / (1024f * 1024f * 1024f)
                            totalMemGb = memInfo.totalMem / (1024f * 1024f * 1024f)
                        }
                    }

                    // CPU Measurement
                    val currentCpuTimeMs = runCatching { android.os.Process.getElapsedCpuTime() }.getOrDefault(lastCpuTimeMs)
                    val currentRealtimeMs = android.os.SystemClock.elapsedRealtime()

                    val deltaCpuMs = (currentCpuTimeMs - lastCpuTimeMs).coerceAtLeast(0L)
                    val deltaRealtimeMs = (currentRealtimeMs - lastRealtimeMs).coerceAtLeast(1L)

                    lastCpuTimeMs = currentCpuTimeMs
                    lastRealtimeMs = currentRealtimeMs

                    val rawCpuPercent = if (deltaRealtimeMs > 0) {
                        (deltaCpuMs.toFloat() / (deltaRealtimeMs * coreCount).toFloat()) * 100f
                    } else 0f
                    val cpuPercent = rawCpuPercent.coerceIn(0f, 100f)

                    cpuSamples.addLast(cpuPercent)
                    if (cpuSamples.size > 60) cpuSamples.removeFirst()
                    val avgCpuPercent = cpuSamples.average().toFloat()

                    val telemetry = HardwareTelemetry(
                        appRamMb = currentAppRamMb,
                        avgRamMb = avgRamMb,
                        peakRamMb = maxRamMb,
                        deviceAvailMemGb = availMemGb,
                        deviceTotalMemGb = totalMemGb,
                        cpuPercent = cpuPercent,
                        avgCpuPercent = avgCpuPercent,
                        coreCount = coreCount,
                    )

                    _uiState.update { it.copy(hardwareTelemetry = telemetry) }
                } catch (_: Throwable) {
                }
                delay(2000L)
            }
        }
    }

    fun navigate(screen: AppScreen) = _uiState.update { it.copy(screen = screen) }
    fun updateChatSearch(value: String) = _uiState.update { it.copy(chatSearch = value) }
    fun updateProfile(value: String, listeningLanguage: LanguageOption) {
        val name = value.trim().take(40)
        if (name.isBlank()) return
        chatStore.saveProfileName(name)
        chatStore.saveProfileLanguage(listeningLanguage.code)
        wifiDirect.updateNodeName(name)
        wifiDirect.updatePreferredLanguage(listeningLanguage.code)
        bluetooth.updateNodeName(name)
        bluetooth.updatePreferredLanguage(listeningLanguage.code)
        lora.updateNodeName(name)
        lora.updatePreferredLanguage(listeningLanguage.code)
        _uiState.update { it.copy(
            profileName = name,
            listeningLanguage = listeningLanguage,
            notice = "Profile updated · receiving in ${listeningLanguage.englishName}",
        ) }
        updateAsrKnownNames(name, _uiState.value.contacts)
    }

    private fun updateAsrKnownNames(profileName: String, contacts: List<DirectContact>) {
        offlineAsr.updateKnownNames(listOf(profileName) + contacts.map(DirectContact::name))
    }
    fun updateDraft(value: String) = _uiState.update { it.copy(draft = value, semanticPreview = analyzePreview(value)) }
    fun setSourceLanguage(value: LanguageOption) {
        conversationLanguages.saveSource(_uiState.value.selectedContactId, value.code)
        if (phone.state.value.phase == PhonePhase.ACTIVE) {
            offlineAsr.cancelSession()
            _uiState.update { it.copy(isHoldingToTalk = false) }
        }
        _uiState.update { it.copy(sourceLanguage = value, partialTranscript = "", semanticPreview = analyzePreview(it.draft)) }
        if (phone.state.value.phase == PhonePhase.ACTIVE) {
            val revision = ++callLanguageRevision
            callLanguageChanging = true
            viewModelScope.launch {
                try {
                    withContext(Dispatchers.Default) {
                        callLanguageMutex.withLock {
                            if (_uiState.value.sourceLanguage.code == value.code) offlineAsr.prepare(value.code)
                        }
                    }
                } finally { if (revision == callLanguageRevision) callLanguageChanging = false }
            }
        } else offlineAsr.prepare(value.code)
    }
    fun setTargetLanguage(value: LanguageOption) {
        conversationLanguages.saveTarget(_uiState.value.selectedContactId, value.code)
        if (phone.state.value.phase == PhonePhase.ACTIVE) {
            offlineAsr.cancelSession()
            _uiState.update { it.copy(isHoldingToTalk = false) }
        }
        _uiState.update { it.copy(targetLanguage = value) }
    }
    fun selectContact(contact: DirectContact?) {
        val previousSource = _uiState.value.sourceLanguage.code
        val readAt = System.currentTimeMillis()
        val unreadIds = contact?.let { chatStore.markConversationRead(it.id, readAt) }.orEmpty()
        activeSendReadReceipts(unreadIds)
        _uiState.update { state ->
            val preferredLanguage = contact?.let { selected -> SupportedLanguages.firstOrNull { it.code == selected.languageCode } }
            state.copy(
                selectedContactId = contact?.id,
                selectedContactName = contact?.name ?: "Everyone",
                sourceLanguage = SupportedLanguages.firstOrNull {
                    it.code == conversationLanguages.source(contact?.id, state.sourceLanguage.code)
                } ?: state.sourceLanguage,
                targetLanguage = SupportedLanguages.firstOrNull {
                    it.code == conversationLanguages.target(contact?.id,
                        if (state.selectedContactId == contact?.id) state.targetLanguage.code
                        else preferredLanguage?.code ?: state.targetLanguage.code)
                } ?: state.targetLanguage,
                screen = if (contact == null) AppScreen.RADIO else AppScreen.CONVERSATION,
                notice = contact?.let {
                    "Private chat with ${it.name} · tap languages to change"
                }
                    ?: "Broadcasting to everyone in the relay group",
                messages = if (contact == null || unreadIds.isEmpty()) state.messages else state.messages.map { message ->
                    if (message.id in unreadIds) message.copy(readAtMs = readAt) else message
                },
            )
        }
        if (_uiState.value.sourceLanguage.code != previousSource) offlineAsr.prepare(_uiState.value.sourceLanguage.code)
    }
    fun setMode(value: ConversationMode) = _uiState.update { it.copy(mode = value) }
    fun consumeNotice() = _uiState.update { it.copy(notice = null) }

    fun refreshHandsFreeState() {
        val application = getApplication<Application>()
        _uiState.update {
            it.copy(
                handsFreeEnabled = HeyITantraService.isEnabled(application),
                handsFreeDetail = HeyITantraService.detail(application),
                wifiDirectAssistEnabled = WifiDirectAccessibilityService.isEnabled(application),
            )
        }
    }

    fun updateHandsFreeDetail(detail: String) = _uiState.update {
        it.copy(handsFreeEnabled = HeyITantraService.isEnabled(getApplication()), handsFreeDetail = detail)
    }

    fun toggleHandsFree() {
        val current = _uiState.value
        if (!current.handsFreeEnabled && !current.hasMicrophonePermission) {
            _uiState.update { it.copy(notice = "Enable microphone access before turning on Hey iTantra") }
            return
        }
        val enabled = !current.handsFreeEnabled
        HeyITantraService.setEnabled(getApplication(), enabled)
        _uiState.update {
            it.copy(
                handsFreeEnabled = enabled,
                handsFreeDetail = if (enabled) "Preparing the offline wake phrase" else "Hands-free mode is off",
                notice = if (enabled) "Hey iTantra enabled · it listens locally on this phone" else "Hey iTantra disabled",
            )
        }
    }

    fun toggleDarkMode() {
        val next = !_uiState.value.isDarkMode
        settingsPreferences.edit().putBoolean("dark-mode", next).apply()
        _uiState.update { it.copy(isDarkMode = next) }
    }

    fun beginHandsFreeCommand() {
        if (!_uiState.value.hasMicrophonePermission) {
            _uiState.update { it.copy(notice = "Microphone access is required for hands-free") }
            HeyITantraService.resume(getApplication(), delayMs = 2_000L)
            return
        }
        HeyITantraService.pause(getApplication())
        handsFreeRetryCount = 0
        val generation = ++handsFreeSessionGeneration
        _uiState.update {
            it.copy(
                handsFreeSessionActive = false,
                handsFreePrompt = "",
                handsFreeHeardText = "",
                notice = "Listening for command...",
            )
        }
        viewModelScope.launch {
            startHandsFreeCommandCapture(generation)
        }
    }

    fun dismissHandsFreeSession() {
        handsFreeCommandPending = false
        handsFreeSessionGeneration++
        offlineAsr.cancelSession()
        _uiState.update { it.copy(handsFreeSessionActive = false, isHoldingToTalk = false) }
        HeyITantraService.resume(getApplication(), delayMs = 500L)
    }

    fun executeManualHandsFreeCommand(commandText: String) {
        handsFreeCommandPending = false
        executeHandsFreeCommand(commandText)
    }

    fun requestWifiDirectCompatibilityAssist() {
        _uiState.update { it.copy(notice = "Opening Wi-Fi settings to wake discovery") }
        _systemUiRequests.tryEmit(SystemUiRequest.OpenWifiDirectAssist)
    }

    fun onWifiDirectAssistComplete() {
        refreshHandsFreeState()
        _uiState.update { it.copy(notice = "Wi-Fi Direct radio awakened · retrying the offline rescue link") }
        when (_uiState.value.disasterRole) {
            DisasterRole.NEED_RESCUE -> wifiDirect.seekEmergencyNetwork()
            DisasterRole.RESCUE_STATION -> wifiDirect.startRescueStation()
            DisasterRole.NORMAL -> wifiDirect.discover()
        }
    }

    private fun executeHandsFreeCommand(text: String) {
        val (response, noticeText) = when (val command = HandsFreeCommandParser.parse(text)) {
            HandsFreeCommand.NeedRescue -> {
                navigate(AppScreen.LINK)
                startEmergencySearch()
                Pair("SOS search started. Looking for a rescue station.", "SOS rescue search active")
            }
            HandsFreeCommand.StartRescueStation -> {
                navigate(AppScreen.LINK)
                startRescueStation()
                Pair("Rescue station started. Ready to receive help requests.", "Rescue station active")
            }
            HandsFreeCommand.StopRescue -> {
                disconnectLink()
                Pair("Rescue connection stopped.", "Rescue link stopped")
            }
            HandsFreeCommand.OpenLink -> {
                navigate(AppScreen.LINK)
                Pair("Opening the connection screen.", "Switched to Link")
            }
            HandsFreeCommand.OpenChats -> {
                navigate(AppScreen.CONTACTS)
                Pair("Opening chats.", "Switched to Chats")
            }
            HandsFreeCommand.OpenHealth -> {
                navigate(AppScreen.METRICS)
                Pair("Opening system health.", "Switched to Health")
            }
            HandsFreeCommand.RecoverWifiDirect -> {
                requestWifiDirectCompatibilityAssist()
                Pair("Starting Wi-Fi Direct recovery.", "Recovering Wi-Fi Direct")
            }
            is HandsFreeCommand.SendMessage -> {
                updateDraft(command.text)
                sendDraft()
                Pair("Your message was sent, or queued until a rescue phone connects.", "Message queued")
            }
            is HandsFreeCommand.Unknown -> {
                _uiState.update {
                    it.copy(
                        handsFreeSessionActive = false,
                        notice = "Command not recognized · try 'Link', 'Chats', or 'Danger'",
                    )
                }
                HeyITantraService.resume(getApplication(), delayMs = 1_000L)
                return
            }
        }
        _uiState.update {
            it.copy(
                handsFreeSessionActive = false,
                handsFreePrompt = response,
                handsFreeHeardText = text,
                notice = noticeText,
            )
        }
        speakHandsFreeResponse(response)
        HeyITantraService.resume(getApplication(), delayMs = 2_500L)
    }

    private fun retryHandsFreeCommand() {
        _uiState.update {
            it.copy(
                handsFreeSessionActive = false,
                notice = "Voice command timed out",
            )
        }
        HeyITantraService.resume(getApplication(), delayMs = 1_000L)
    }

    private fun speakHandsFreeResponse(
        text: String,
        listenAgain: Boolean = false,
        generation: Int = handsFreeSessionGeneration,
    ) {
        viewModelScope.launch {
            val playbackRevision = _uiState.value.ttsPlaybackRevision
            // Hands-free replies use the emergency output route so they remain audible
            // on the handset when media is routed to Bluetooth or set very low.
            _speechRequests.emit(SpeechRequest(text, "en", true))
            val completed = withTimeoutOrNull(20_000L) {
                _uiState.first { it.ttsPlaybackRevision > playbackRevision }
            } != null
            if (generation != handsFreeSessionGeneration) return@launch
            if (listenAgain && completed) startHandsFreeCommandCapture(generation)
            else HeyITantraService.resume(getApplication(), delayMs = 500L)
        }
    }

    private suspend fun startHandsFreeCommandCapture(generation: Int) {
        delay(300L)
        if (generation != handsFreeSessionGeneration) return
        val ready = if (offlineAsr.state.value.status == AsrStatus.READY) {
            true
        } else {
            withTimeoutOrNull(25_000L) {
                offlineAsr.state.first { it.status == AsrStatus.READY || it.status == AsrStatus.ERROR }.status == AsrStatus.READY
            } == true
        }
        if (!ready || generation != handsFreeSessionGeneration) {
            _uiState.update { it.copy(notice = "The offline speech model is not ready · say Hey iTantra to retry") }
            HeyITantraService.resume(getApplication(), delayMs = 2_000L)
            return
        }
        handsFreeCommandPending = true
        sendTranscriptOnFinal = false
        continuousTranscriptSent = ""
        val started = offlineAsr.startListening(autoEndpoint = true)
        if (!started) {
            handsFreeCommandPending = false
            retryHandsFreeCommand()
            return
        }
        _uiState.update {
            it.copy(
                isHoldingToTalk = true,
                draft = "",
                notice = "Listening · say your command now",
            )
        }
    }

    fun updateTtsState(tts: OfflineTtsState) {
        if (tts.playbackComplete || tts.detail.contains("error", ignoreCase = true) || !tts.ready) phone.playbackBusy = false
        if (tts.playbackComplete && tts.messageId != null) {
            _uiState.update { state -> state.copy(messages = state.messages.map {
                if (it.id == tts.messageId && it.direction == MessageDirection.RECEIVED) it.copy(state = DeliveryState.SPOKEN) else it
            }) }
            _uiState.value.messages.firstOrNull { it.id == tts.messageId && it.direction == MessageDirection.RECEIVED }?.senderId?.let {
                wifiDirect.sendSpeechCompletion(tts.messageId, it, tts.synthesisMs, tts.audioMs)
            }
        }
        _uiState.update {
        it.copy(
            ttsReady = tts.ready,
            ttsDetail = tts.detail,
            lastTtsSynthesisMs = if (tts.synthesisMs > 0) tts.synthesisMs else it.lastTtsSynthesisMs,
            lastTtsAudioMs = if (tts.audioMs > 0) tts.audioMs else it.lastTtsAudioMs,
            lastTtsRtf = if (tts.realTimeFactor > 0) tts.realTimeFactor else it.lastTtsRtf,
            ttsPlaybackRevision = it.ttsPlaybackRevision + if (tts.playbackComplete) 1 else 0,
        )
        }
    }

    fun testAllTtsVoices() {
        if (!_uiState.value.ttsReady) {
            _uiState.update { it.copy(notice = it.ttsDetail) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(notice = "Playing the six-language offline neural voice check") }
            TTS_DEMO_SAMPLES.forEach { (language, text) ->
                _speechRequests.emit(SpeechRequest(text, language, false, playbackSpeed = _uiState.value.voicePlaybackSpeed))
            }
        }
    }

    fun replayMessage(message: RadioMessage) {
        val textToSpeak = message.text.trim()
        if (textToSpeak.isBlank()) return
        val detectedScript = detectScriptLanguage(textToSpeak)
        val userLang = _uiState.value.listeningLanguage.code
        val spokenLanguage = when {
            scriptMatchesLanguage(detectedScript, userLang) -> userLang
            detectedScript != null && detectedScript in SupportedLanguages.map { it.code } -> detectedScript
            message.direction == MessageDirection.RECEIVED -> userLang
            else -> userLang
        }
        viewModelScope.launch {
            val langName = SupportedLanguages.find { it.code == spokenLanguage }?.englishName ?: spokenLanguage
            _uiState.update { it.copy(notice = "Playing speech in $langName...") }
            _speechRequests.emit(
                SpeechRequest(
                    text = textToSpeak,
                    languageCode = spokenLanguage,
                    emergency = message.priority == MessagePriority.EMERGENCY,
                    stctsProsody = if (spokenLanguage == "en") message.semantic?.entities?.get(org.itantra.stcts.StctsSpeechCodec.ENTITY) else null,
                    messageId = message.id,
                    playbackSpeed = _uiState.value.voicePlaybackSpeed,
                )
            )
        }
    }

    fun updatePermissions(microphoneGranted: Boolean, nearbyGranted: Boolean, bluetoothGranted: Boolean, showResult: Boolean) {
        _uiState.update {
            it.copy(
                hasMicrophonePermission = microphoneGranted,
                hasNearbyPermission = nearbyGranted,
                hasBluetoothPermission = bluetoothGranted,
                notice = if (!showResult) it.notice else when {
                    microphoneGranted && nearbyGranted && bluetoothGranted -> "Microphone, Wi‑Fi Direct and Bluetooth access enabled"
                    nearbyGranted -> "Wi‑Fi Direct enabled; microphone permission is still needed for voice"
                    microphoneGranted -> "Microphone enabled; nearby-device permission is still needed for Wi‑Fi Direct"
                    else -> "Microphone and nearby-device permissions were not granted"
                },
            )
        }
        if (nearbyGranted && !restoredRescueRole && savedDisasterRole != DisasterRole.NORMAL) {
            restoredRescueRole = true
            _uiState.update {
                it.copy(
                    linkKind = LinkKind.WIFI_DIRECT,
                    linkStatus = LinkStatus.SEARCHING,
                    disasterRole = savedDisasterRole,
                    linkDetail = "Automatically restoring the previous rescue link",
                    notice = "Rescue mode restored · connecting without internet",
                )
            }
            if (savedDisasterRole == DisasterRole.RESCUE_STATION) {
                wifiDirect.startRescueStation()
            } else {
                wifiDirect.seekEmergencyNetwork()
            }
        }
    }

    fun selectLink(kind: LinkKind) {
        when (kind) {
            LinkKind.WIFI_DIRECT -> _uiState.update {
                bluetooth.disconnect()
                it.copy(linkKind = kind, linkStatus = LinkStatus.DISCONNECTED, peerName = "No peer connected", linkDetail = "Ready to discover nearby phones")
            }
            LinkKind.BLUETOOTH -> _uiState.update {
                wifiDirect.disconnect()
                it.copy(
                    linkKind = kind,
                    linkStatus = LinkStatus.DISCONNECTED,
                    peerName = "No Bluetooth phone connected",
                    linkDetail = "Choose which phone waits, then scan from the other phone",
                    peers = emptyList(),
                    wifiGroupFormed = false,
                    appHandshakeComplete = false,
                )
            }
            LinkKind.LORA -> {
                wifiDirect.disconnect()
                bluetooth.disconnect()
                lora.checkForAttachedDevice()
                val isConnected = lora.state.value.status == DirectLinkStatus.CONNECTED
                val loraBroadcastContact = DirectContact(
                    id = "*",
                    name = "LoRa Broadcast (All Stations)",
                    languageCode = "hi",
                    connected = true
                )
                _uiState.update {
                    it.copy(
                        linkKind = kind,
                        linkStatus = if (isConnected) LinkStatus.CONNECTED else LinkStatus.DISCONNECTED,
                        peerName = if (isConnected) "XIAO ESP32S3 LoRa Bridge" else "No LoRa dongle connected",
                        linkDetail = lora.state.value.detail,
                        peers = lora.peers.value,
                        contacts = (it.contacts + loraBroadcastContact).distinctBy { c -> c.id },
                        onlineContactIds = it.onlineContactIds + setOf("*") + it.contacts.map { c -> c.id },
                        wifiGroupFormed = isConnected,
                        appHandshakeComplete = isConnected,
                        notice = if (isConnected) "📡 LoRa SX1262 Active on IN865 (865.2 MHz)" else "Connect XIAO ESP32S3 LoRa dongle to USB-C port",
                    )
                }
                if (isConnected) flushPendingMessages()
            }
        }
    }

    fun beginWifiSearch() {
        if (!_uiState.value.hasNearbyPermission) {
            _uiState.update { it.copy(notice = "Enable nearby-device access before discovery") }
            return
        }
        _uiState.update { it.copy(linkKind = LinkKind.WIFI_DIRECT, linkStatus = LinkStatus.SEARCHING, linkDetail = "Starting peer discovery", notice = "Searching for nearby iTantra phones…") }
        wifiDirect.discover()
    }

    fun startEmergencySearch() {
        if (_uiState.value.linkKind == LinkKind.LORA) {
            val loc = org.itantra.app.transport.RescueLocation.snapshot(getApplication())
            val sosText = if (loc != null) {
                "EMERGENCY SOS: I AM IN DANGER. Location: ${loc.latitude}, ${loc.longitude}. Immediate rescue required."
            } else {
                "EMERGENCY SOS: I AM IN DANGER. Immediate rescue required."
            }
            send(sosText, MessagePriority.EMERGENCY)
            _uiState.update {
                it.copy(
                    disasterRole = DisasterRole.NEED_RESCUE,
                    notice = "🚨 Emergency SOS beacon broadcast over LoRa (865.2 MHz)"
                )
            }
            return
        }
        if (!_uiState.value.hasNearbyPermission) {
            _uiState.update { it.copy(notice = "Enable nearby-device access so rescuers can receive your SOS") }
            return
        }
        _uiState.update {
            it.copy(
                linkKind = LinkKind.WIFI_DIRECT,
                linkStatus = LinkStatus.SEARCHING,
                disasterRole = DisasterRole.NEED_RESCUE,
                linkDetail = "Searching automatically for a rescue station",
                notice = "Searching for nearby rescue station…",
            )
        }
        rescuePreferences.edit().putString("role", DisasterRole.NEED_RESCUE.name).apply()
        wifiDirect.seekEmergencyNetwork()
    }

    fun startRescueStation() {
        if (!_uiState.value.hasNearbyPermission) {
            _uiState.update { it.copy(notice = "Enable nearby-device access before starting the rescue station") }
            return
        }
        _uiState.update {
            it.copy(
                linkKind = LinkKind.WIFI_DIRECT,
                linkStatus = LinkStatus.SEARCHING,
                disasterRole = DisasterRole.RESCUE_STATION,
                linkDetail = "Preparing a stable rescue receiving station",
                notice = "Keep this phone powered and visible; nearby SOS phones will join automatically",
            )
        }
        rescuePreferences.edit().putString("role", DisasterRole.RESCUE_STATION.name).apply()
        wifiDirect.startRescueStation()
    }

    fun hostWifiRelay() {
        if (!_uiState.value.hasNearbyPermission) {
            _uiState.update { it.copy(notice = "Enable nearby-device access before hosting") }
            return
        }
        wifiDirect.hostRelay()
    }

    fun connectToPeer(peer: DirectPeer) {
        _uiState.update {
            it.copy(notice = "Waiting for ${peer.name} · no action is needed on this phone")
        }
        wifiDirect.connect(peer)
    }

    fun beginBluetoothSearch() {
        if (!_uiState.value.hasBluetoothPermission) {
            _uiState.update { it.copy(notice = "Enable Nearby Bluetooth access before scanning") }
            return
        }
        _uiState.update { it.copy(linkKind = LinkKind.BLUETOOTH, linkStatus = LinkStatus.SEARCHING, notice = "Scanning for Phone B…") }
        bluetooth.discover()
    }

    fun onBluetoothDiscoverabilityResult(allowed: Boolean) {
        _uiState.update {
            it.copy(
                linkKind = LinkKind.BLUETOOTH,
                notice = if (allowed) "Phone is visible for five minutes and waiting"
                else "Bluetooth service is listening · approve pairing if prompted",
            )
        }
        bluetooth.host()
    }

    fun connectBluetoothPeer(peer: DirectPeer) {
        _uiState.update { it.copy(notice = "Connecting to ${peer.name} · approve pairing on both phones if asked") }
        bluetooth.connect(peer)
    }

    fun testLink() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(linkTestRunning = true, linkTestResult = "Testing link…") }
            val started = when (_uiState.value.linkKind) {
                LinkKind.WIFI_DIRECT -> wifiDirect.testLink()
                LinkKind.BLUETOOTH -> bluetooth.testLink()
                LinkKind.LORA -> lora.testLink()
            }
            if (!started) {
                _uiState.update { it.copy(linkTestRunning = false, linkTestResult = "Handshake not ready") }
                return@launch
            }
            _uiState.update { it.copy(linkTestRunning = true, linkTestResult = "Sending local protocol probe…") }
            delay(5_000)
            _uiState.update {
                if (it.linkTestRunning) it.copy(linkTestRunning = false, linkTestResult = "No reply · check iTantra on both phones") else it
            }
        }
    }

    fun disconnectLink() {
        when (_uiState.value.linkKind) {
            LinkKind.WIFI_DIRECT -> wifiDirect.disconnect()
            LinkKind.BLUETOOTH -> bluetooth.disconnect()
            LinkKind.LORA -> lora.disconnect()
        }
        rescuePreferences.edit().putString("role", DisasterRole.NORMAL.name).apply()
        _uiState.update {
            it.copy(
                selectedContactId = null,
                selectedContactName = "Everyone",
                linkTestRunning = false,
                linkTestResult = null,
                notice = "iTantra session disconnected",
                disasterRole = DisasterRole.NORMAL,
            )
        }
    }

    fun startTalking() {
        if (phone.state.value.phase != PhonePhase.IDLE) return
        if (!_uiState.value.hasMicrophonePermission) {
            _uiState.update { it.copy(notice = "Enable microphone access before using push-to-talk") }
            return
        }
        val current = _uiState.value
        if (offlineAsr.supports(current.sourceLanguage.code)) {
            if (current.asrStatus != AsrStatus.READY) {
                _uiState.update { it.copy(notice = current.asrDetail) }
                return
            }
            sendTranscriptOnFinal = false
            continuousTranscriptSent = ""
            HeyITantraService.pause(getApplication())
            val started = offlineAsr.startListening(autoEndpoint = current.mode == ConversationMode.CONTINUOUS)
            _uiState.update { it.copy(isHoldingToTalk = started, draft = "", notice = if (started) null else "Offline recognizer could not start") }
        } else {
            _uiState.update {
                it.copy(
                    isHoldingToTalk = false,
                    notice = "${current.sourceLanguage.englishName} voice input is not in the six-language offline pack. Choose English, Hindi, Tamil, Telugu, Kannada or Malayalam.",
                )
            }
        }
    }

    fun stopTalking() {
        val holding = _uiState.value.isHoldingToTalk
        val asrListening = offlineAsr.state.value.status == AsrStatus.LISTENING
        if (!holding && !asrListening) return
        if (offlineAsr.supports(_uiState.value.sourceLanguage.code)) {
            sendTranscriptOnFinal = _uiState.value.mode == ConversationMode.PUSH_TO_TALK
            _uiState.update { it.copy(isHoldingToTalk = false) }
            if (!offlineAsr.stop()) {
                sendTranscriptOnFinal = false
                _uiState.update { it.copy(notice = "No active offline recognition session") }
                HeyITantraService.resume(getApplication(), delayMs = 1_000L)
            }
            return
        }
        _uiState.update { it.copy(isHoldingToTalk = false) }
    }

    fun sendDraft() {
        val current = _uiState.value
        val text = current.draft.trim()
        if (text.isEmpty()) return
        _uiState.update { it.copy(draft = "", semanticPreview = null) }
        send(text, MessagePriority.NORMAL)
    }

    fun sendEmergency(preset: EmergencyPreset) = send(preset.textFor(_uiState.value.sourceLanguage.code), MessagePriority.EMERGENCY)

    private fun send(text: String, priority: MessagePriority, stctsProsody: String? = null, recordedDurationMs: Int = 0) {
        viewModelScope.launch {
            val current = _uiState.value
            val recipientAvailable = priority == MessagePriority.EMERGENCY || current.linkKind == LinkKind.LORA || current.selectedContactId == null || current.selectedContactId in current.onlineContactIds
            val canTransmitNow = current.linkStatus == LinkStatus.CONNECTED && recipientAvailable
            val analyzed = SemanticEngine.analyze(text, priority)
            val semanticWithProsody = if (stctsProsody != null && current.sourceLanguage.code == "en" && current.targetLanguage.code == "en" &&
                current.selectedContactId != null && current.contacts.any { it.id == current.selectedContactId && it.stcts })
                analyzed.copy(entities = analyzed.entities + (org.itantra.stcts.StctsSpeechCodec.ENTITY to stctsProsody)) else analyzed

            val translation = if (current.sourceLanguage.code != current.targetLanguage.code && current.linkKind != LinkKind.LORA) {
                translateText(text, current.sourceLanguage.code, current.targetLanguage.code, semanticWithProsody)
            } else {
                TranslationResult(text)
            }

            val hasTranslation = translation.method != TranslationMethod.NONE && translation.text != text
            val finalText = if (hasTranslation) translation.text else text
            val finalOriginal = if (hasTranslation) text else null
            val finalSemantic = if (hasTranslation) {
                semanticWithProsody.copy(entities = semanticWithProsody.entities + ("srcText" to text))
            } else {
                semanticWithProsody
            }

            val sent = RadioMessage(
                text = finalText,
                sourceLanguage = current.sourceLanguage.code,
                targetLanguage = current.targetLanguage.code,
                priority = priority,
                direction = MessageDirection.SENT,
                state = if (canTransmitNow) DeliveryState.SENT else DeliveryState.QUEUED,
                semantic = finalSemantic,
                recipientId = current.selectedContactId,
                recipientName = current.selectedContactName,
                recordedDurationMs = recordedDurationMs,
                originalText = finalOriginal,
                translationMethod = translation.method,
                translationConfidence = translation.confidence,
            )
            val encodedBytes = MessageCodec.encode(sent).toByteArray(Charsets.UTF_8).size
            val sentWithBytes = sent.copy(packetBytes = encodedBytes)
            _uiState.update { state ->
                state.copy(
                    draft = if (state.draft == text) "" else state.draft,
                    semanticPreview = if (state.draft == text) null else state.semanticPreview,
                    messages = appendMessage(state.messages, sentWithBytes),
                    metrics = state.metrics.copy(lastPacketBytes = encodedBytes),
                    notice = if (!canTransmitNow) {
                        if (!recipientAvailable) "${current.selectedContactName} is offline · message saved until they reconnect"
                        else "Link interrupted · message kept safely in the iTantra outbox"
                    } else if (current.linkKind == LinkKind.LORA) {
                        "📡 S-NeTRA packet transmitted over LoRa (865.2 MHz)"
                    } else if (priority == MessagePriority.EMERGENCY) {
                        "Semantic core transmitted · ${finalSemantic.intent.displayName} · ${finalSemantic.compactBytes} B radio payload"
                    } else null,
                )
            }
            chatStore.saveMessage(sentWithBytes)
            if (current.linkKind == LinkKind.WIFI_DIRECT) {
                pendingMessages[sent.id] = sentWithBytes
                if (canTransmitNow) retrySchedule.attempted(sent.id, android.os.SystemClock.elapsedRealtime())
            }

            if (!canTransmitNow) {
                pendingMessages[sent.id] = sentWithBytes
                return@launch
            }

            if (!activeSend(sentWithBytes)) {
                pendingMessages[sent.id] = sentWithBytes
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { if (it.id == sent.id) it.copy(state = DeliveryState.QUEUED) else it },
                        notice = "The link changed during transmission · message retained for retry",
                    )
                }
                chatStore.updateDelivery(sent.id, DeliveryState.QUEUED)
            }
        }
    }

    private fun flushPendingMessages() {
        if (pendingMessages.isEmpty()) return
        val now = android.os.SystemClock.elapsedRealtime()
        val delivered = pendingMessages.values.filter {
            retrySchedule.due(it.id, now) && activeSend(it).also { success ->
                if (success) retrySchedule.attempted(it.id, now)
            }
        }
        if (delivered.isEmpty()) return
        if (_uiState.value.linkKind != LinkKind.WIFI_DIRECT) delivered.forEach { pendingMessages.remove(it.id) }
        delivered.forEach { chatStore.updateDelivery(it.id, DeliveryState.SENT) }
        val ids = delivered.mapTo(hashSetOf()) { it.id }
        _uiState.update { state ->
            state.copy(
                messages = state.messages.map { if (it.id in ids) it.copy(state = DeliveryState.SENT) else it },
                notice = "${delivered.size} queued message${if (delivered.size == 1) "" else "s"} sent after reconnection",
            )
        }
    }

    private fun appendMessage(messages: List<RadioMessage>, message: RadioMessage): List<RadioMessage> =
        (messages + message).takeLast(MAX_MESSAGES_IN_MEMORY)

    private fun analyzePreview(text: String): SemanticPayload? =
        text.trim().takeIf { it.isNotEmpty() }?.let { SemanticEngine.analyze(it) }

    private fun acknowledge(id: String) {
        pendingMessages.remove(id)
        retrySchedule.acknowledge(id)
        chatStore.updateDelivery(id, DeliveryState.ACKNOWLEDGED)
        _uiState.update { state ->
            state.copy(messages = state.messages.map { message ->
                if (message.id == id && message.direction == MessageDirection.SENT) {
                    message.copy(state = DeliveryState.ACKNOWLEDGED)
                } else message
            })
        }
    }

    private fun activeSend(message: RadioMessage): Boolean = when (_uiState.value.linkKind) {
        LinkKind.WIFI_DIRECT -> wifiDirect.send(message)
        LinkKind.BLUETOOTH -> bluetooth.send(message)
        LinkKind.LORA -> lora.send(message)
    }

    private fun activeSendReadReceipts(ids: Collection<String>) = when (_uiState.value.linkKind) {
        LinkKind.WIFI_DIRECT -> wifiDirect.sendReadReceipts(ids)
        LinkKind.BLUETOOTH -> bluetooth.sendReadReceipts(ids)
        LinkKind.LORA -> lora.sendReadReceipts(ids.toList())
    }

    private suspend fun handleIncomingPacket(packet: org.itantra.app.transport.IncomingPacket, sendReceipt: (Collection<String>) -> Unit) {
        if (packet.originId.isNotBlank()) {
            val existing = _uiState.value.contacts.firstOrNull { it.id == packet.originId }
            val contact = existing?.copy(connected = true, name = packet.originName.ifBlank { existing.name })
                ?: DirectContact(packet.originId, packet.originName, packet.sourceLanguage, connected = true)
            chatStore.upsertContact(contact)
            _uiState.update { state ->
                state.copy(
                    contacts = (state.contacts.filterNot { it.id == packet.originId } + contact),
                    onlineContactIds = state.onlineContactIds + packet.originId
                )
            }
        }
        if (phoneControl(packet)) return
        if (phone.state.value.phase == PhonePhase.ACTIVE && (phone.state.value.peerId == packet.originId || phone.state.value.peerId == "*")) {
            phone.keepAlive()
        }
        pausePhoneForPlayback()
        val latency = (System.currentTimeMillis() - packet.sentAtMs).coerceAtLeast(0)
        val effectiveTarget = if (packet.sourceLanguage != packet.targetLanguage) {
            packet.targetLanguage
        } else if (_uiState.value.listeningLanguage.code != packet.sourceLanguage && packet.recipientId == null) {
            _uiState.value.listeningLanguage.code
        } else {
            packet.targetLanguage
        }
        val translation = translateIncoming(packet.text, packet.sourceLanguage, effectiveTarget, packet.semantic)
        val openConversation = packet.recipientId != null &&
            _uiState.value.screen == AppScreen.CONVERSATION &&
            _uiState.value.selectedContactId == packet.originId
        val received = RadioMessage(
            id = packet.id, text = translation.text, sourceLanguage = packet.sourceLanguage,
            targetLanguage = effectiveTarget, priority = packet.priority, direction = MessageDirection.RECEIVED,
            state = DeliveryState.SPOKEN, sentAtMs = packet.sentAtMs, latencyMs = latency,
            packetBytes = packet.packetBytes, semantic = packet.semantic, recipientId = packet.recipientId,
            recipientName = packet.recipientName, senderId = packet.originId, senderName = packet.originName,
            readAtMs = if (openConversation) System.currentTimeMillis() else null,
            originalText = translation.originalText, translationMethod = translation.method,
            translationConfidence = translation.confidence,
        )
        chatStore.saveMessage(received)
        _uiState.update { state -> state.copy(
            messages = appendMessage(state.messages, received),
            metrics = state.metrics.copy(lastPacketBytes = packet.packetBytes, lastLatencyMs = latency, messagesDelivered = state.metrics.messagesDelivered + 1),
            notice = if (packet.priority == MessagePriority.EMERGENCY) "🚨 EMERGENCY from ${packet.originName.ifBlank { "Unknown" }}: ${translation.text}" else state.notice,
        ) }
        if (openConversation) sendReceipt(listOf(received.id))
        val detectedScript = detectScriptLanguage(translation.text)
        val spokenLanguage = when {
            scriptMatchesLanguage(detectedScript, effectiveTarget) -> effectiveTarget
            detectedScript != null && detectedScript in SupportedLanguages.map { it.code } -> detectedScript
            translation.method != org.itantra.app.translation.TranslationMethod.NONE -> effectiveTarget
            packet.sourceLanguage != packet.targetLanguage -> effectiveTarget
            else -> packet.sourceLanguage
        }
        _speechRequests.emit(SpeechRequest(translation.text, spokenLanguage, packet.priority == MessagePriority.EMERGENCY, null, packet.id, _uiState.value.voicePlaybackSpeed))
    }

    private fun applyReadReceipt(messageId: String, readAtMs: Long) {
        chatStore.updateDelivery(messageId, DeliveryState.READ)
        _uiState.update { state -> state.copy(messages = state.messages.map { message ->
            if (message.id == messageId && message.direction == MessageDirection.SENT) message.copy(state = DeliveryState.READ, readAtMs = readAtMs) else message
        }) }
    }

    private suspend fun translateText(
        text: String,
        source: String,
        target: String,
        semantic: SemanticPayload?,
    ): TranslationResult {
        if (source == target) return TranslationResult(text)
        val neural = withContext(Dispatchers.Default) {
            runCatching { neuralTranslator.translate(text, source, target) }.getOrNull()
        }
        if (neural != null && neural.text.isNotBlank()) {
            return TranslationResult(neural.text, text, TranslationMethod.NEURAL_INT8, .88f)
        }
        return OfflineTranslator.translate(text, source, target, semantic = semantic, allowSemanticSafety = true)
    }

    private suspend fun translateIncoming(text: String, source: String, target: String, semantic: SemanticPayload?): TranslationResult {
        // 1. If the sender already pre-translated this message, its original text was saved in semantic.entities["srcText"]
        val srcText = semantic?.entities?.get("srcText")
        if (srcText != null && srcText.isNotBlank()) {
            return TranslationResult(text, srcText, TranslationMethod.PHRASEBOOK, 1.0f)
        }

        // 2. If text is already in the target language script (e.g. pre-translated by sender), accept directly
        val detected = detectScriptLanguage(text)
        if (scriptMatchesLanguage(detected, target)) {
            return TranslationResult(text, srcText ?: text, TranslationMethod.NEURAL_INT8, 0.95f)
        }

        // 3. Otherwise perform translation from source to target
        return translateText(text, source, target, semantic)
    }

    override fun onCleared() {
        updateCallAudio(false)
        offlineAsr.close()
        neuralTranslator.close()
        wifiDirect.close()
        bluetooth.close()
        chatStore.close()
        super.onCleared()
    }

    private companion object {
        const val MAX_MESSAGES_IN_MEMORY = 1000
        const val MAX_HANDS_FREE_RETRIES = 2
        val TTS_DEMO_SAMPLES = linkedMapOf(
            "en" to "Help is coming.",
            "hi" to "मदद आ रही है।",
            "kn" to "ಸಹಾಯ ಬರುತ್ತಿದೆ.",
            "ml" to "സഹായം വരുന്നു.",
            "ta" to "உதவி வருகிறது.",
            "te" to "సహాయం వస్తోంది.",
            "bn" to "সাহায্য আসছে।",
            "mr" to "मदत येत आहे.",
            "gu" to "મદદ આવી રહી છે.",
            "pa" to "ਮਦਦ ਆ ਰਹੀ ਹੈ।",
            "or" to "ସାହାଯ୍ୟ ଆସୁଛି।",
        )
    }
}
