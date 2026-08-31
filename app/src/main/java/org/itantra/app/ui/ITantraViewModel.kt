package org.itantra.app.ui

import android.app.Application
import android.os.Build
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
import org.itantra.app.model.SupportedLanguages
import org.itantra.app.model.textFor
import org.itantra.app.data.ChatStore
import org.itantra.app.semantic.SemanticEngine
import org.itantra.app.transport.MessageCodec
import org.itantra.app.transport.BluetoothTransport
import org.itantra.app.transport.DirectLinkStatus
import org.itantra.app.transport.DirectContact
import org.itantra.app.transport.DirectPeer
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
    val sourceLanguage: LanguageOption = SupportedLanguages[1],
    val targetLanguage: LanguageOption = SupportedLanguages[1],
    val mode: ConversationMode = ConversationMode.PUSH_TO_TALK,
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
    val asrDetail: String = "Preparing offline Hindi model",
    val partialTranscript: String = "",
    val lastRecognitionMs: Long = 0,
    val modelLoadMs: Long = 0,
    val ttsReady: Boolean = false,
    val ttsDetail: String = "Preparing bundled open-source voices",
    val lastTtsSynthesisMs: Long = 0,
    val lastTtsAudioMs: Long = 0,
    val lastTtsRtf: Float = 0f,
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
)

data class SpeechRequest(val text: String, val languageCode: String, val emergency: Boolean)

class ITantraViewModel(application: Application) : AndroidViewModel(application) {
    private val rescuePreferences = application.getSharedPreferences("itantra-rescue-role", Application.MODE_PRIVATE)
    private val savedDisasterRole = runCatching {
        DisasterRole.valueOf(rescuePreferences.getString("role", DisasterRole.NORMAL.name) ?: DisasterRole.NORMAL.name)
    }.getOrDefault(DisasterRole.NORMAL)
    private val wifiDirect = WifiDirectTransport(application)
    private val bluetooth = BluetoothTransport(application)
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
    ))
    val uiState = _uiState.asStateFlow()

    private val _speechRequests = MutableSharedFlow<SpeechRequest>(extraBufferCapacity = 4)
    val speechRequests = _speechRequests.asSharedFlow()
    private var sendTranscriptOnFinal = false
    private var continuousTranscriptSent = ""
    private val pendingMessages = linkedMapOf<String, RadioMessage>()
    private var restoredRescueRole = false

    init {
        wifiDirect.updatePreferredLanguage(_uiState.value.listeningLanguage.code)
        bluetooth.updatePreferredLanguage(_uiState.value.listeningLanguage.code)
        storedMessages.filter { it.direction == MessageDirection.SENT && it.state == DeliveryState.QUEUED }
            .forEach { pendingMessages[it.id] = it }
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
                val liveById = contacts.associateBy { it.id }
                val merged = (chatStore.loadContacts() + contacts).distinctBy { it.id }.map { saved ->
                    liveById[saved.id]?.copy(connected = true) ?: saved.copy(connected = false)
                }
                _uiState.update { state ->
                    state.copy(
                        contacts = merged,
                        onlineContactIds = liveById.keys,
                        notice = if (state.screen == AppScreen.CONVERSATION && state.selectedContactId != null && state.selectedContactId !in liveById) {
                            "Contact offline · new messages remain queued"
                        } else state.notice,
                    )
                }
                if (contacts.isNotEmpty()) flushPendingMessages()
            }
        }
        viewModelScope.launch {
            wifiDirect.incoming.collect { packet ->
                val latency = (System.currentTimeMillis() - packet.sentAtMs).coerceAtLeast(0)
                val translation = translateIncoming(packet.text, packet.sourceLanguage, packet.targetLanguage, packet.semantic)
                val renderedText = translation.text
                val openConversation = packet.recipientId != null &&
                    _uiState.value.screen == AppScreen.CONVERSATION &&
                    _uiState.value.selectedContactId == packet.originId
                val received = RadioMessage(
                    id = packet.id,
                    text = renderedText,
                    sourceLanguage = packet.sourceLanguage,
                    targetLanguage = packet.targetLanguage,
                    priority = packet.priority,
                    direction = MessageDirection.RECEIVED,
                    state = DeliveryState.SPOKEN,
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
                val spokenLanguage = if (translation.method == org.itantra.app.translation.TranslationMethod.NONE) packet.sourceLanguage else packet.targetLanguage
                _speechRequests.emit(SpeechRequest(renderedText, spokenLanguage, packet.priority == MessagePriority.EMERGENCY))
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
                _uiState.update { it.copy(contacts = merged, onlineContactIds = liveById.keys) }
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
            offlineAsr.state.collect { asr ->
                _uiState.update {
                    it.copy(
                        asrStatus = asr.status,
                        asrDetail = asr.detail,
                        partialTranscript = asr.partialText,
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
                        _uiState.update { it.copy(draft = event.transcript, semanticPreview = analyzePreview(event.transcript)) }
                        if (_uiState.value.mode == ConversationMode.CONTINUOUS && _uiState.value.linkStatus == LinkStatus.CONNECTED) {
                            send(event.text, MessagePriority.NORMAL)
                            continuousTranscriptSent = event.transcript
                        }
                    }
                    is AsrEvent.Final -> {
                        _uiState.update { it.copy(isHoldingToTalk = false, draft = event.text, semanticPreview = analyzePreview(event.text)) }
                        when {
                            sendTranscriptOnFinal && event.text.isNotBlank() -> send(event.text, MessagePriority.NORMAL)
                            _uiState.value.mode == ConversationMode.CONTINUOUS && _uiState.value.linkStatus == LinkStatus.CONNECTED && event.text.isNotBlank() -> {
                                val unsentTail = event.text.removePrefix(continuousTranscriptSent).trim()
                                if (unsentTail.isNotBlank()) send(unsentTail, MessagePriority.NORMAL)
                            }
                            event.text.isBlank() -> _uiState.update { it.copy(notice = "No speech detected — hold the button and speak clearly") }
                        }
                        sendTranscriptOnFinal = false
                        continuousTranscriptSent = ""
                    }
                    is AsrEvent.Failure -> {
                        sendTranscriptOnFinal = false
                        _uiState.update { it.copy(isHoldingToTalk = false, notice = event.message) }
                    }
                }
            }
        }
        offlineAsr.prepare(_uiState.value.sourceLanguage.code)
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
        _uiState.update { it.copy(
            profileName = name,
            listeningLanguage = listeningLanguage,
            notice = "Profile updated · receiving in ${listeningLanguage.englishName}",
        ) }
    }
    fun updateDraft(value: String) = _uiState.update { it.copy(draft = value, semanticPreview = analyzePreview(value)) }
    fun setSourceLanguage(value: LanguageOption) {
        _uiState.update { it.copy(sourceLanguage = value, partialTranscript = "", semanticPreview = analyzePreview(it.draft)) }
        offlineAsr.prepare(value.code)
    }
    fun setTargetLanguage(value: LanguageOption) {
        _uiState.update { it.copy(targetLanguage = value) }
    }
    fun selectContact(contact: DirectContact?) {
        val readAt = System.currentTimeMillis()
        val unreadIds = contact?.let { chatStore.markConversationRead(it.id, readAt) }.orEmpty()
        activeSendReadReceipts(unreadIds)
        _uiState.update { state ->
            val preferredLanguage = contact?.let { selected -> SupportedLanguages.firstOrNull { it.code == selected.languageCode } }
            state.copy(
                selectedContactId = contact?.id,
                selectedContactName = contact?.name ?: "Everyone",
                targetLanguage = preferredLanguage ?: state.targetLanguage,
                screen = if (contact == null) AppScreen.RADIO else AppScreen.CONVERSATION,
                notice = contact?.let {
                    "Private chat with ${it.name}" +
                        (preferredLanguage?.let { language -> " · receiver selected ${language.englishName}" } ?: "") +
                        " · tap Output to override"
                }
                    ?: "Broadcasting to everyone in the relay group",
                messages = if (contact == null || unreadIds.isEmpty()) state.messages else state.messages.map { message ->
                    if (message.id in unreadIds) message.copy(readAtMs = readAt) else message
                },
            )
        }
    }
    fun setMode(value: ConversationMode) = _uiState.update { it.copy(mode = value) }
    fun consumeNotice() = _uiState.update { it.copy(notice = null) }

    fun updateTtsState(tts: OfflineTtsState) = _uiState.update {
        it.copy(
            ttsReady = tts.ready,
            ttsDetail = tts.detail,
            lastTtsSynthesisMs = if (tts.synthesisMs > 0) tts.synthesisMs else it.lastTtsSynthesisMs,
            lastTtsAudioMs = if (tts.audioMs > 0) tts.audioMs else it.lastTtsAudioMs,
            lastTtsRtf = if (tts.realTimeFactor > 0) tts.realTimeFactor else it.lastTtsRtf,
        )
    }

    fun testAllTtsVoices() {
        if (!_uiState.value.ttsReady) {
            _uiState.update { it.copy(notice = it.ttsDetail) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(notice = "Playing the bundled 10-language offline voice check") }
            TTS_DEMO_SAMPLES.forEach { (language, text) ->
                _speechRequests.emit(SpeechRequest(text, language, false))
            }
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
            LinkKind.LORA -> _uiState.update {
                it.copy(notice = "LoRa transport will unlock when the SX1262 hardware arrives")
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
        if (!_uiState.value.hasNearbyPermission) {
            _uiState.update { it.copy(notice = "Enable nearby-device access so rescuers can receive your SOS") }
            return
        }
        _uiState.update {
            it.copy(
                linkKind = LinkKind.WIFI_DIRECT,
                linkStatus = LinkStatus.SEARCHING,
                disasterRole = DisasterRole.NEED_RESCUE,
                linkDetail = "SOS saved · searching automatically for a rescue station",
                notice = "SOS stored safely · it will transmit automatically when a rescue link appears",
            )
        }
        rescuePreferences.edit().putString("role", DisasterRole.NEED_RESCUE.name).apply()
        sendEmergency(EmergencyPresets[2])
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
        if (!allowed) {
            _uiState.update { it.copy(notice = "Bluetooth visibility was not allowed") }
            return
        }
        _uiState.update { it.copy(linkKind = LinkKind.BLUETOOTH, notice = "Phone B is visible for five minutes and waiting") }
        bluetooth.host()
    }

    fun connectBluetoothPeer(peer: DirectPeer) {
        _uiState.update { it.copy(notice = "Connecting to ${peer.name} · approve pairing on both phones if asked") }
        bluetooth.connect(peer)
    }

    fun testLink() {
        val started = when (_uiState.value.linkKind) {
            LinkKind.WIFI_DIRECT -> wifiDirect.testLink()
            LinkKind.BLUETOOTH -> bluetooth.testLink()
            LinkKind.LORA -> false
        }
        if (!started) {
            _uiState.update { it.copy(linkTestRunning = false, linkTestResult = "Handshake not ready") }
            return
        }
        _uiState.update { it.copy(linkTestRunning = true, linkTestResult = "Sending local protocol probe…") }
        viewModelScope.launch {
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
            LinkKind.LORA -> Unit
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
        if (!_uiState.value.isHoldingToTalk) return
        if (offlineAsr.supports(_uiState.value.sourceLanguage.code)) {
            sendTranscriptOnFinal = _uiState.value.mode == ConversationMode.PUSH_TO_TALK
            _uiState.update { it.copy(isHoldingToTalk = false) }
            if (!offlineAsr.stop()) {
                sendTranscriptOnFinal = false
                _uiState.update { it.copy(notice = "No active offline recognition session") }
            }
            return
        }
        _uiState.update { it.copy(isHoldingToTalk = false) }
    }

    fun sendDraft() {
        val current = _uiState.value
        val text = current.draft.trim()
        if (text.isEmpty()) return
        send(text, MessagePriority.NORMAL)
    }

    fun sendEmergency(preset: EmergencyPreset) = send(preset.textFor(_uiState.value.sourceLanguage.code), MessagePriority.EMERGENCY)

    private fun send(text: String, priority: MessagePriority) {
        val current = _uiState.value
        val recipientAvailable = current.selectedContactId == null || current.selectedContactId in current.onlineContactIds
        val canTransmitNow = current.linkStatus == LinkStatus.CONNECTED && recipientAvailable
        val semantic = SemanticEngine.analyze(text, priority)
        val sent = RadioMessage(
            text = text,
            sourceLanguage = current.sourceLanguage.code,
            targetLanguage = current.targetLanguage.code,
            priority = priority,
            direction = MessageDirection.SENT,
            state = if (canTransmitNow) DeliveryState.SENT else DeliveryState.QUEUED,
            semantic = semantic,
            recipientId = current.selectedContactId,
            recipientName = current.selectedContactName,
        )
        val encodedBytes = MessageCodec.encode(sent).toByteArray(Charsets.UTF_8).size
        _uiState.update { state ->
            state.copy(
                draft = "",
                semanticPreview = null,
                messages = appendMessage(state.messages, sent.copy(packetBytes = encodedBytes)),
                metrics = state.metrics.copy(lastPacketBytes = encodedBytes),
                notice = if (!canTransmitNow) {
                    if (!recipientAvailable) "${current.selectedContactName} is offline · message saved until they reconnect"
                    else "Link interrupted · message kept safely in the iTantra outbox"
                } else if (priority == MessagePriority.EMERGENCY) {
                    "Semantic core transmitted · ${semantic.intent.displayName} · ${semantic.compactBytes} B radio payload"
                } else null,
            )
        }
        chatStore.saveMessage(sent.copy(packetBytes = encodedBytes))

        if (!canTransmitNow) {
            pendingMessages[sent.id] = sent.copy(packetBytes = encodedBytes)
            return
        }

        if (!activeSend(sent.copy(packetBytes = encodedBytes))) {
            pendingMessages[sent.id] = sent.copy(packetBytes = encodedBytes)
            _uiState.update { state ->
                state.copy(
                    messages = state.messages.map { if (it.id == sent.id) it.copy(state = DeliveryState.QUEUED) else it },
                    notice = "The link changed during transmission · message retained for retry",
                )
            }
            chatStore.updateDelivery(sent.id, DeliveryState.QUEUED)
        }
    }

    private fun flushPendingMessages() {
        if (pendingMessages.isEmpty()) return
        val delivered = pendingMessages.values.filter { activeSend(it) }
        if (delivered.isEmpty()) return
        delivered.forEach { pendingMessages.remove(it.id) }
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
        LinkKind.LORA -> false
    }

    private fun activeSendReadReceipts(ids: Collection<String>) = when (_uiState.value.linkKind) {
        LinkKind.WIFI_DIRECT -> wifiDirect.sendReadReceipts(ids)
        LinkKind.BLUETOOTH -> bluetooth.sendReadReceipts(ids)
        LinkKind.LORA -> Unit
    }

    private suspend fun handleIncomingPacket(packet: org.itantra.app.transport.IncomingPacket, sendReceipt: (Collection<String>) -> Unit) {
        val latency = (System.currentTimeMillis() - packet.sentAtMs).coerceAtLeast(0)
        val translation = translateIncoming(packet.text, packet.sourceLanguage, packet.targetLanguage, packet.semantic)
        val openConversation = packet.recipientId != null &&
            _uiState.value.screen == AppScreen.CONVERSATION &&
            _uiState.value.selectedContactId == packet.originId
        val received = RadioMessage(
            id = packet.id, text = translation.text, sourceLanguage = packet.sourceLanguage,
            targetLanguage = packet.targetLanguage, priority = packet.priority, direction = MessageDirection.RECEIVED,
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
        ) }
        if (openConversation) sendReceipt(listOf(received.id))
        val spokenLanguage = if (translation.method == org.itantra.app.translation.TranslationMethod.NONE) packet.sourceLanguage else packet.targetLanguage
        _speechRequests.emit(SpeechRequest(translation.text, spokenLanguage, packet.priority == MessagePriority.EMERGENCY))
    }

    private fun applyReadReceipt(messageId: String, readAtMs: Long) {
        chatStore.updateDelivery(messageId, DeliveryState.READ)
        _uiState.update { state -> state.copy(messages = state.messages.map { message ->
            if (message.id == messageId && message.direction == MessageDirection.SENT) message.copy(state = DeliveryState.READ, readAtMs = readAtMs) else message
        }) }
    }

    private suspend fun translateIncoming(text: String, source: String, target: String, semantic: SemanticPayload?): TranslationResult {
        val safe = OfflineTranslator.translate(text, source, target, semantic)
        if (safe.method == TranslationMethod.SEMANTIC_SAFETY || source == target) return safe
        val neural = withContext(Dispatchers.Default) {
            runCatching { neuralTranslator.translate(text, source, target) }.getOrNull()
        }
        return neural?.let {
            TranslationResult(it.text, text, TranslationMethod.NEURAL_INT8, .88f)
        } ?: safe
    }

    override fun onCleared() {
        offlineAsr.close()
        neuralTranslator.close()
        wifiDirect.close()
        bluetooth.close()
        chatStore.close()
        super.onCleared()
    }

    private companion object {
        const val MAX_MESSAGES_IN_MEMORY = 1000
        val TTS_DEMO_SAMPLES = linkedMapOf(
            "en" to "Help is coming.", "hi" to "मदद आ रही है।", "gu" to "મદદ આવી રહી છે.",
            "mr" to "मदत येत आहे.", "kn" to "ಸಹಾಯ ಬರುತ್ತಿದೆ.", "ml" to "സഹായം വരുന്നു.",
            "ta" to "உதவி வருகிறது.", "te" to "సహాయం వస్తోంది.", "or" to "ସାହାଯ୍ୟ ଆସୁଛି।",
            "bn" to "সাহায্য আসছে।",
        )
    }
}
