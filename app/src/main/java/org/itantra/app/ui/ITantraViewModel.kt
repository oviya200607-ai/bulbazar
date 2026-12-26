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
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.sync.withLock
import android.net.Uri
import java.io.File
import java.util.UUID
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
import org.itantra.app.model.conversationWith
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
    val targetLanguage: LanguageOption = SupportedLanguages[0],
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
    val installedTtsLanguages: Set<String> = emptySet(),
    val missingTtsModelWarning: String? = null,
    val neuralTranslationInstalled: Boolean = false,
    val missingTranslationPacks: List<String> = emptyList(),
    val hasMicrophonePermission: Boolean = false,
    val hasNearbyPermission: Boolean = false,
    val hasBluetoothPermission: Boolean = false,
    val hasWifiSsidPermission: Boolean = false,
    val hasNotificationPermission: Boolean = true,
    val metrics: MetricSnapshot = MetricSnapshot(),
    val peers: List<DirectPeer> = emptyList(),
    val contacts: List<DirectContact> = emptyList(),
    val onlineContactIds: Set<String> = emptySet(),
    val selectedContactId: String? = null,
    val selectedContactName: String = "Everyone",
    val chatSearch: String = "",
    val profileName: String = "iTantra user",
    val listeningLanguage: LanguageOption = SupportedLanguages[0],
    val listeningLanguageExplicit: Boolean = false,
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
    val receiverLocation: org.itantra.app.transport.EnhancedLocation? = null,
    val offlineMapOpen: Boolean = false,
    val selectedSosLocation: org.itantra.app.transport.EnhancedLocation? = null,
    val selectedSosBattery: Int? = null,
    val selectedSosSenderName: String = "SOS Sender",
    val uiLanguage: String = "en",
    val uiLanguagePickerOpen: Boolean = false,
    val locateActive: Boolean = false,
    val locateProximityLevel: org.itantra.app.locate.ProximityLevel = org.itantra.app.locate.ProximityLevel.UNKNOWN,
    val locateSmoothedRssi: Float? = null,
    val verificationMap: Map<String, org.itantra.app.verification.VerificationEvidence> = emptyMap(),
    val hubConnectionState: org.itantra.app.transport.HubConnectionSnapshot = org.itantra.app.transport.HubConnectionSnapshot(),
    val hubSettings: org.itantra.app.transport.EdgeHubSettings = org.itantra.app.transport.EdgeHubSettings(),
    val emergencyReadyEnabled: Boolean = false,
    val batteryOptimizationIgnored: Boolean = true,
    val autoLaunchStatusNote: String = "",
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
    data object RequestBluetoothEnable : SystemUiRequest
    data object OpenWifiSettings : SystemUiRequest
    data object OpenBatteryOptimizationSettings : SystemUiRequest
}

class ITantraViewModel(application: Application) : AndroidViewModel(application) {
    private val conversationLanguages = ConversationLanguagePreferences(
        application.getSharedPreferences("itantra-conversation-languages", Application.MODE_PRIVATE))
    private val rescuePreferences = application.getSharedPreferences("itantra-rescue-role", Application.MODE_PRIVATE)
    private val settingsPreferences = application.getSharedPreferences("itantra-settings", Application.MODE_PRIVATE)
    private val playbackPreferences = application.getSharedPreferences("itantra-playback-settings", Application.MODE_PRIVATE)
    private val uiLanguagePreferences = application.getSharedPreferences("itantra-ui-language", Application.MODE_PRIVATE)
    private val imageAssembler = org.itantra.app.transport.ImageAssembler()
    private val savedDisasterRole = runCatching {
        DisasterRole.valueOf(rescuePreferences.getString("role", DisasterRole.NORMAL.name) ?: DisasterRole.NORMAL.name)
    }.getOrDefault(DisasterRole.NORMAL)
    private val wifiDirect = WifiDirectTransport(application)
    private val bluetooth = BluetoothTransport(application)
    private val lora = LoraTransport(application)
    private val chatStore = ChatStore(application)
    private val edgeHubConfigStore = org.itantra.app.transport.EdgeHubConfigStore(application)
    private val edgeWifiMonitor = org.itantra.app.transport.EdgeWifiMonitor(application)
    private val hubWifi = org.itantra.app.transport.HubWifiTransport(
        context = application,
        deferHttpAckUntilPersisted = true,
        outboxPersistence = chatStore,
    )
    private val edgeAutoLauncher = org.itantra.app.EdgeAutoLauncher(application)
    private val sosPortalSubmittedIds = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    @Volatile private var edgeAppForeground = false
    @Volatile private var previousEdgeWifiActive = false
    @Volatile private var previousHubPhase = org.itantra.app.transport.HubConnectionPhase.DISCONNECTED
    private val offlineAsr = OfflineSpeechRecognizer(application)
    private val neuralTranslator = IndicTransInt8Engine(application)
    private val translationCache = org.itantra.app.translation.TranslationCache()
    private val speechPackStore = org.itantra.app.speech.SpeechModelPackStore(application)
    private fun io(block: suspend () -> Unit) = viewModelScope.launch(Dispatchers.IO) { runCatching { block() } }
    private val defaultProfileName = "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "iTantra user" }
    private val _uiState = MutableStateFlow(AppUiState(
        profileName = defaultProfileName,
        disasterRole = savedDisasterRole,
        handsFreeEnabled = HeyITantraService.isEnabled(application),
        handsFreeDetail = HeyITantraService.detail(application),
        wifiDirectAssistEnabled = WifiDirectAccessibilityService.isEnabled(application),
        isDarkMode = settingsPreferences.getBoolean("dark-mode", false),
        voicePlaybackSpeed = playbackPreferences.getFloat("playback-speed", 1.0f),
        uiLanguage = uiLanguagePreferences.getString("language_code", "en") ?: "en",
    ))
    val uiState = _uiState.asStateFlow()
    private val _asrInputLevel = MutableStateFlow(0f)
    val asrInputLevel: StateFlow<Float> = _asrInputLevel.asStateFlow()

    private val locateBeepController = org.itantra.app.locate.ProximityBeepController()
    val locateSessionManager: org.itantra.app.locate.LocateSessionManager = org.itantra.app.locate.LocateSessionManager(
        scope = viewModelScope,
        beepController = locateBeepController,
        sendControlFrame = { action, sessionId, rssi, ts ->
            val btSent = bluetooth.sendLocateControl(action, sessionId, rssi, ts)
            val wifiSent = wifiDirect.sendLocateControl(action, sessionId, rssi, ts)
            val hubSent = hubWifi.sendLocateControl(action, sessionId, rssi, ts)
            btSent || wifiSent || hubSent
        },
        sampleLocalRssi = { onRssi ->
            when (_uiState.value.linkKind) {
                LinkKind.BLUETOOTH -> bluetooth.requestRssiSample()
                LinkKind.WIFI_DIRECT -> {
                    val wifiRssi = wifiDirect.sampleRssi()
                    if (wifiRssi != null) onRssi(wifiRssi.toFloat())
                }
                LinkKind.HUB_WIFI, LinkKind.LORA -> Unit
            }
        }
    )
    private val bleProximityRanger = org.itantra.app.locate.BleProximityRanger(application) { rssi ->
        locateSessionManager.onRssiMeasured(rssi)
    }

    private var isTtsSpeaking = false
    private fun updateBeepSuppression() {
        val callActive = phone.state.value.phase != PhonePhase.IDLE
        locateBeepController.isSuppressed = callActive || isTtsSpeaking
        android.util.Log.d("ITantraViewModel", "Proximity beep suppression: ${locateBeepController.isSuppressed} (call=$callActive, tts=$isTtsSpeaking)")
    }

    fun toggleLocateSession() {
        val myId = when (_uiState.value.linkKind) {
            LinkKind.HUB_WIFI -> hubWifi.nodeId
            LinkKind.BLUETOOTH -> bluetooth.nodeId
            LinkKind.WIFI_DIRECT -> wifiDirect.nodeId
            LinkKind.LORA -> lora.nodeId
        }
        locateSessionManager.toggleLocate(myId)
    }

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
            ?: if (state.linkKind == LinkKind.LORA) DirectContact("*", "LoRa Broadcast (All Stations)", "en", connected = true) else null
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
            ?: DirectContact(callPeerId, phone.state.value.peerName, "en", connected = true).also {
                io { chatStore.upsertContact(it) }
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
        if (phone.state.value.phase == PhonePhase.ACTIVE && !phone.state.value.simultaneous) {
            phone.playbackBusy = true
            offlineAsr.cancelSession()
            viewModelScope.launch {
                delay(12_000)
                if (phone.playbackBusy) {
                    phone.playbackBusy = false
                }
            }
        }
    }
    private var handsFreeCommandPending = false
    private var handsFreeRetryCount = 0
    private var handsFreeSessionGeneration = 0
    private var continuousTranscriptSent = ""
    private val pendingMessages = linkedMapOf<String, RadioMessage>()
    private val pendingImageTransfers = java.util.concurrent.ConcurrentHashMap<String, Int>()
    private val retrySchedule = org.itantra.app.transport.RetrySchedule()
    private var restoredRescueRole = false
    private var wifiAssistFallbackJob: Job? = null

    init {
        bluetooth.onBluetoothEnableRequired = {
            _systemUiRequests.tryEmit(SystemUiRequest.RequestBluetoothEnable)
        }
        refreshReceiverLocation()
        io {
            val storedMessages = chatStore.loadMessages()
            storedMessages.filter {
                it.direction == MessageDirection.SENT &&
                    it.state in setOf(DeliveryState.QUEUED, DeliveryState.SENT, DeliveryState.HUB_RECEIVED)
            }.forEach { pendingMessages[it.id] = it }
            val storedContacts = chatStore.loadContacts()
            hubWifi.rememberKnownContacts(storedContacts)
            storedContacts.firstOrNull { it.id == org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID }
                ?.conversationId
                ?.let { hubWifi.recordVictimConversationId(it) }
            hubWifi.setEmergencyLocationSharing(savedDisasterRole == DisasterRole.NEED_RESCUE)
            val savedProfileName = chatStore.profileName(defaultProfileName)
            val savedLanguageCode = chatStore.profileLanguage(defaultCode = _uiState.value.uiLanguage)
            val savedLanguage = SupportedLanguages.firstOrNull { it.code == savedLanguageCode } ?: SupportedLanguages[0]
            val normal = storedMessages.filter { it.priority != MessagePriority.EMERGENCY }
            val initial = mutableMapOf<String, org.itantra.app.verification.VerificationEvidence>()
            for (msg in normal) {
                val ev = org.itantra.app.verification.OfflineVerificationEngine.verify(msg, storedMessages)
                if (ev != null) initial[msg.id] = ev
            }
            _uiState.update { current ->
                current.copy(
                    messages = (current.messages + storedMessages).distinctBy { it.id },
                    contacts = (current.contacts + storedContacts).distinctBy { it.id },
                    profileName = savedProfileName,
                    listeningLanguage = savedLanguage,
                    listeningLanguageExplicit = true,
                    verificationMap = if (initial.isNotEmpty()) initial else current.verificationMap,
                )
            }
            refreshModelAvailability(listeningCode = savedLanguage.code)
            hubWifi.setProfile(savedProfileName, savedLanguageCode)
        }
        viewModelScope.launch { phone.state.collect { call ->
            updateCallAudio(call.phase == PhonePhase.ACTIVE)
            updateBeepSuppression()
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
            combine(
                wifiDirect.messageTxBytes,
                bluetooth.messageTxBytes,
                lora.messageTxBytes,
                hubWifi.messageTxBytes,
            ) { wifi: Map<String, Long>, bt: Map<String, Long>, lr: Map<String, Long>, hub: Map<String, Long> ->
                wifi + bt + lr + hub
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
        hubWifi.setProfile(_uiState.value.profileName, _uiState.value.listeningLanguage.code)
        viewModelScope.launch {
            while (true) {
                delay(5_000L)
                val current = _uiState.value
                if (current.linkStatus == LinkStatus.CONNECTED &&
                    (current.linkKind == LinkKind.WIFI_DIRECT || current.linkKind == LinkKind.HUB_WIFI)
                ) {
                    flushPendingMessages()
                }
            }
        }
        val settings = edgeHubConfigStore.load()
        _uiState.update {
            it.copy(
                hubSettings = settings,
                emergencyReadyEnabled = settings.emergencyReadyEnabled,
                batteryOptimizationIgnored = isIgnoringBatteryOptimizations(),
                hubConnectionState = hubWifi.hubState.value,
            )
        }
        edgeWifiMonitor.start()
        viewModelScope.launch {
            edgeWifiMonitor.snapshot.collect { wifi ->
                hubWifi.onWifiSnapshot(wifi)
                if (wifi.isEdgeWifi && !previousEdgeWifiActive) {
                    val active = _uiState.value
                    val switchToHub = active.linkStatus == LinkStatus.DISCONNECTED || active.linkKind == LinkKind.HUB_WIFI
                    if (switchToHub && active.linkKind != LinkKind.HUB_WIFI) {
                        selectLink(LinkKind.HUB_WIFI)
                    }
                }
            }
        }
        viewModelScope.launch {
            hubWifi.hubState.collect { hub ->
                val currentEdgeActive = hub.wifiConnected &&
                    hub.ssidState == org.itantra.app.transport.EdgeSsidState.ITANTRA_EDGE
                val outcome = edgeAutoLauncher.handleTransition(
                    isAppForeground = edgeAppForeground,
                    previousEdgeActive = previousEdgeWifiActive,
                    currentEdgeActive = currentEdgeActive,
                    snapshot = hub,
                    previousPhase = previousHubPhase,
                    onNavigateForeground = { openEdgeHubCommunicationScreen() },
                )
                previousEdgeWifiActive = currentEdgeActive
                previousHubPhase = hub.phase

                val outcomeNote = when (outcome) {
                    org.itantra.app.AutoLaunchOutcome.NAVIGATED_IN_FOREGROUND ->
                        "iTantra Edge detected in foreground · opened communication screen"
                    org.itantra.app.AutoLaunchOutcome.LAUNCHED_ACTIVITY_FROM_BACKGROUND ->
                        "Launched iTantra Hub automatically from background"
                    org.itantra.app.AutoLaunchOutcome.NOTIFICATION_FALLBACK_REQUIRED ->
                        "Android background launch policy active · high-priority Open iTantra alert posted"
                    org.itantra.app.AutoLaunchOutcome.NONE -> _uiState.value.autoLaunchStatusNote
                }
                _uiState.update { state ->
                    val offlineOnHub = state.linkKind == LinkKind.HUB_WIFI &&
                        hub.phase != org.itantra.app.transport.HubConnectionPhase.READY
                    state.copy(
                        hubConnectionState = hub,
                        autoLaunchStatusNote = outcomeNote,
                        onlineContactIds = if (offlineOnHub) emptySet() else state.onlineContactIds,
                        contacts = if (offlineOnHub) {
                            state.contacts.map { it.copy(connected = false) }
                        } else state.contacts,
                    )
                }
            }
        }
        viewModelScope.launch {
            hubWifi.state.collect { direct ->
                _uiState.update { current ->
                    if (current.linkKind != LinkKind.HUB_WIFI) current else current.copy(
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
                    )
                }
                if (direct.status == DirectLinkStatus.CONNECTED && _uiState.value.linkKind == LinkKind.HUB_WIFI) {
                    flushPendingMessages()
                } else if (direct.status != DirectLinkStatus.CONNECTED && _uiState.value.linkKind == LinkKind.HUB_WIFI) {
                    locateSessionManager.onDisconnected(direct.detail)
                }
            }
        }
        viewModelScope.launch {
            hubWifi.peers.collect { peers ->
                if (_uiState.value.linkKind == LinkKind.HUB_WIFI) _uiState.update { it.copy(peers = peers) }
            }
        }
        viewModelScope.launch {
            hubWifi.contacts.collect { contacts ->
                if (_uiState.value.linkKind != LinkKind.HUB_WIFI) return@collect
                applyLiveContacts(contacts, isHub = true)
            }
        }
        viewModelScope.launch {
            hubWifi.incoming.collect { packet -> handleIncomingPacket(packet, hubWifi::sendReadReceipts) }
        }
        viewModelScope.launch {
            hubWifi.acknowledged.collect { messageId ->
                pendingMessages.remove(messageId)
                acknowledge(messageId)
                _uiState.update { state -> state.copy(metrics = state.metrics.copy(messagesDelivered = state.metrics.messagesDelivered + 1)) }
            }
        }
        viewModelScope.launch {
            hubWifi.hubStored.collect { storeAck ->
                if (hubWifi.isHttpModeActive()) {
                    pendingMessages.remove(storeAck.messageId)
                }
                io {
                    chatStore.updateDeliveryIfPending(storeAck.messageId, storeAck.state, storeAck.conversationId)
                    if (!storeAck.conversationId.isNullOrBlank() &&
                        _uiState.value.hubSettings.hubRole == org.itantra.app.transport.HubDeviceRole.VICTIM
                    ) {
                        hubWifi.recordVictimConversationId(storeAck.conversationId)
                        chatStore.updateContactConversationId(
                            org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID,
                            storeAck.conversationId,
                        )
                    }
                }
                _uiState.update { state ->
                    val isVictim = state.hubSettings.hubRole == org.itantra.app.transport.HubDeviceRole.VICTIM
                    val updatedContacts = if (isVictim && !storeAck.conversationId.isNullOrBlank()) {
                        state.contacts.map { contact ->
                            if (contact.id == org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID) {
                                contact.copy(conversationId = storeAck.conversationId)
                            } else contact
                        }
                    } else state.contacts
                    state.copy(
                        contacts = updatedContacts,
                        messages = state.messages.map { msg ->
                            if (msg.id == storeAck.messageId &&
                                msg.direction == MessageDirection.SENT &&
                                msg.state in setOf(DeliveryState.QUEUED, DeliveryState.SENT, DeliveryState.HUB_RECEIVED)
                            ) {
                                msg.copy(
                                    state = storeAck.state,
                                    conversationId = storeAck.conversationId ?: msg.conversationId,
                                )
                            } else msg
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            hubWifi.readReceipts.collect { (messageId, readAtMs) -> applyReadReceipt(messageId, readAtMs) }
        }
        viewModelScope.launch {
            hubWifi.messageDeliveryUpdates.collect { st ->
                io { chatStore.updateDeliveryCounts(st.messageId, st.deliveredCount, st.readCount, st.totalTargets) }
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { msg ->
                            if (msg.id == st.messageId && msg.direction == MessageDirection.SENT) {
                                val aggregateState = when {
                                    msg.state == DeliveryState.READ -> DeliveryState.READ
                                    st.deliveryStatus.equals("READ", ignoreCase = true) ||
                                        (st.totalTargets > 0 && st.readCount >= st.totalTargets) -> DeliveryState.READ
                                    st.deliveryStatus.equals("DELIVERED", ignoreCase = true) ||
                                        (st.totalTargets > 0 && st.deliveredCount >= st.totalTargets) -> DeliveryState.ACKNOWLEDGED
                                    else -> msg.state
                                }
                                msg.copy(
                                    state = aggregateState,
                                    deliveredCount = st.deliveredCount,
                                    readCount = st.readCount,
                                    totalTargets = st.totalTargets,
                                )
                            } else msg
                        },
                    )
                }
            }
        }
        viewModelScope.launch {
            hubWifi.rejectedMessageIds.collect { (messageId, reason) ->
                pendingMessages.remove(messageId)
                retrySchedule.acknowledge(messageId)
                io { chatStore.updateDelivery(messageId, DeliveryState.FAILED) }
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { msg ->
                            if (msg.id == messageId && msg.direction == MessageDirection.SENT) {
                                msg.copy(state = DeliveryState.FAILED)
                            } else msg
                        },
                        notice = reason,
                    )
                }
            }
        }
        viewModelScope.launch {
            hubWifi.probeResults.collect { latencyMs ->
                _uiState.update {
                    it.copy(
                        linkTestRunning = false,
                        linkTestResult = "Verified · ${latencyMs} ms round trip",
                        notice = "UNO Q hub link verified in ${latencyMs} ms",
                    )
                }
            }
        }
        viewModelScope.launch {
            hubWifi.locateEvents.collect { event ->
                locateSessionManager.handleRemoteControl(event.action, event.sessionId, event.originId, event.rssi, event.timestampMs)
            }
        }
        viewModelScope.launch {
            hubWifi.sendErrors.collect { error ->
                _uiState.update { it.copy(notice = error) }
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
                        disasterRole = if (direct.status == DirectLinkStatus.IDLE && !direct.wifiGroupFormed && current.disasterRole == DisasterRole.RESCUE_STATION) {
                            DisasterRole.NORMAL
                        } else current.disasterRole,
                        notice = if (direct.status == DirectLinkStatus.ERROR) direct.detail else current.notice,
                    )
                }
                if (direct.status == DirectLinkStatus.IDLE && !direct.wifiGroupFormed &&
                    rescuePreferences.getString("role", null) == DisasterRole.RESCUE_STATION.name
                ) {
                    rescuePreferences.edit().putString("role", DisasterRole.NORMAL.name).apply()
        hubWifi.setEmergencyLocationSharing(false)
                }
                if (direct.status == DirectLinkStatus.CONNECTED) flushPendingMessages()
                if (direct.status != DirectLinkStatus.CONNECTED && _uiState.value.linkKind == LinkKind.WIFI_DIRECT) locateSessionManager.onDisconnected(direct.detail)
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
                val stored = withContext(Dispatchers.IO) {
                    contacts.forEach(chatStore::upsertContact)
                    chatStore.loadContacts()
                }
                val liveById = contacts.associateBy { it.id }
                val merged = (contacts + stored)
                    .distinctBy { it.id }
                    .map { contact ->
                        liveById[contact.id]?.copy(connected = true) ?: contact.copy(connected = false)
                    }
                _uiState.update { state ->
                    val singleLivePeer = if (liveById.size == 1) liveById.values.first() else null
                    val selectedLivePeer = liveById[state.selectedContactId] ?: singleLivePeer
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
                handleIncomingPacket(packet, wifiDirect::sendReadReceipts)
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
                io { chatStore.updateDelivery(messageId, DeliveryState.READ) }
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
                if (direct.status != DirectLinkStatus.CONNECTED && _uiState.value.linkKind == LinkKind.BLUETOOTH) locateSessionManager.onDisconnected(direct.detail)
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
                val stored = withContext(Dispatchers.IO) {
                    contacts.forEach(chatStore::upsertContact)
                    chatStore.loadContacts()
                }
                val liveById = contacts.associateBy { it.id }
                val merged = (stored + contacts).distinctBy { it.id }.map { saved ->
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
            locateSessionManager.locateActive.collect { active ->
                _uiState.update { it.copy(locateActive = active) }
                if (active) {
                    bluetooth.startRssiSampling { rssi ->
                        locateSessionManager.onRssiMeasured(rssi.toFloat())
                    }
                    bleProximityRanger.start(
                        locateSessionManager.currentSessionId.value ?: "ITANTRA_LOCATE"
                    )
                } else {
                    bluetooth.stopRssiSampling()
                    bleProximityRanger.stop()
                }
            }
        }
        viewModelScope.launch {
            locateSessionManager.proximityLevel.collect { level ->
                _uiState.update { it.copy(locateProximityLevel = level) }
            }
        }
        viewModelScope.launch {
            locateSessionManager.smoothedRssi.collect { rssi ->
                _uiState.update { it.copy(locateSmoothedRssi = rssi) }
            }
        }
        viewModelScope.launch {
            bluetooth.locateEvents.collect { event ->
                locateSessionManager.handleRemoteControl(event.action, event.sessionId, event.originId, event.rssi, event.timestampMs)
            }
        }
        viewModelScope.launch {
            wifiDirect.locateEvents.collect { event ->
                locateSessionManager.handleRemoteControl(event.action, event.sessionId, event.originId, event.rssi, event.timestampMs)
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
                val stored = withContext(Dispatchers.IO) {
                    contacts.forEach(chatStore::upsertContact)
                    chatStore.loadContacts()
                }
                val liveById = contacts.associateBy { it.id }
                val loraBroadcastContact = DirectContact(
                    id = "*",
                    name = "LoRa Broadcast (All Stations)",
                    languageCode = "en",
                    connected = true
                )
                val allContacts = (contacts + stored + loraBroadcastContact).distinctBy { it.id }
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
        viewModelScope.launch {
            merge(hubWifi.incomingImageChunks, wifiDirect.incomingImageChunks, bluetooth.incomingImageChunks, lora.incomingImageChunks).collect { chunk ->
                handleIncomingImageChunk(chunk)
            }
        }
        viewModelScope.launch {
            merge(hubWifi.imageAcks, wifiDirect.imageAcks, bluetooth.imageAcks, lora.imageAcks).collect { ack ->
                handleImageAck(ack)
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
                _asrInputLevel.value = asr.inputLevel
                _uiState.update { current ->
                    if (current.asrStatus != asr.status ||
                        current.asrDetail != asr.detail ||
                        current.partialTranscript != asr.partialText ||
                        current.lastRecognitionMs != asr.lastRecognitionMs ||
                        current.modelLoadMs != asr.modelLoadMs
                    ) {
                        current.copy(
                            asrStatus = asr.status,
                            asrDetail = asr.detail,
                            partialTranscript = asr.partialText,
                            asrInputLevel = asr.inputLevel,
                            lastRecognitionMs = asr.lastRecognitionMs,
                            modelLoadMs = asr.modelLoadMs,
                        )
                    } else current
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
                                sendTranscriptOnFinal && event.text.isNotBlank() ->
                                    send(event.text, MessagePriority.NORMAL, event.stctsProsody, event.recordedDurationMs, audioFilePath = event.audioFilePath)
                                _uiState.value.mode == ConversationMode.CONTINUOUS && _uiState.value.linkStatus == LinkStatus.CONNECTED && event.text.isNotBlank() -> {
                                    val unsentTail = event.text.removePrefix(continuousTranscriptSent).trim()
                                    if (unsentTail.isNotBlank()) send(unsentTail, MessagePriority.NORMAL,
                                        if (unsentTail == event.text) event.stctsProsody else null,
                                        if (unsentTail == event.text) event.recordedDurationMs else 0,
                                        audioFilePath = if (unsentTail == event.text) event.audioFilePath else null)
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
        io {
            chatStore.saveProfileName(name)
            chatStore.saveProfileLanguage(listeningLanguage.code, explicit = true)
        }
        wifiDirect.updateNodeName(name)
        wifiDirect.updatePreferredLanguage(listeningLanguage.code)
        hubWifi.setProfile(name, listeningLanguage.code)
        bluetooth.updateNodeName(name)
        bluetooth.updatePreferredLanguage(listeningLanguage.code)
        lora.updateNodeName(name)
        lora.updatePreferredLanguage(listeningLanguage.code)
        _uiState.update { it.copy(
            profileName = name,
            listeningLanguage = listeningLanguage,
            listeningLanguageExplicit = true,
            notice = "Profile updated · listening in ${listeningLanguage.englishName}",
        ) }
        refreshModelAvailability(listeningCode = listeningLanguage.code)
        retranslateReceivedMessages(listeningLanguage.code)
        updateAsrKnownNames(name, _uiState.value.contacts)
    }

    fun setListeningLanguage(value: LanguageOption) {
        io { chatStore.saveProfileLanguage(value.code, explicit = true) }
        wifiDirect.updatePreferredLanguage(value.code)
        hubWifi.setProfile(_uiState.value.profileName, value.code)
        bluetooth.updatePreferredLanguage(value.code)
        lora.updatePreferredLanguage(value.code)
        val ttsInstalled = speechPackStore.isInstalled(value.code, org.itantra.app.speech.SpeechPackKind.TTS)
        val ttsNotice = if (!ttsInstalled) {
            " · Neural ${value.englishName} voice pack missing (text only until installed)"
        } else ""
        _uiState.update {
            it.copy(
                listeningLanguage = value,
                listeningLanguageExplicit = true,
                notice = "Hearing & reading incoming messages in ${value.englishName}$ttsNotice",
            )
        }
        refreshModelAvailability(listeningCode = value.code)
        retranslateReceivedMessages(value.code)
    }

    private fun updateAsrKnownNames(profileName: String, contacts: List<DirectContact>) {
        offlineAsr.updateKnownNames(listOf(profileName) + contacts.map(DirectContact::name))
    }
    fun updateDraft(value: String) = _uiState.update { it.copy(draft = value, semanticPreview = analyzePreview(value)) }
    fun setSourceLanguage(value: LanguageOption) {
        conversationLanguages.saveSource(_uiState.value.selectedContactId, value.code)
        conversationLanguages.saveTarget(_uiState.value.selectedContactId, value.code)
        if (phone.state.value.phase == PhonePhase.ACTIVE) {
            offlineAsr.cancelSession()
            _uiState.update { it.copy(isHoldingToTalk = false) }
        }
        _uiState.update {
            it.copy(
                sourceLanguage = value,
                targetLanguage = value,
                partialTranscript = "",
                semanticPreview = analyzePreview(it.draft),
                notice = "Speaking & composing in ${value.englishName}",
            )
        }
        refreshModelAvailability(sourceCode = value.code)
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
        _uiState.update { it.copy(targetLanguage = value) }
    }
    fun selectContact(contact: DirectContact?) {
        val previousSource = _uiState.value.sourceLanguage.code
        val readAt = System.currentTimeMillis()
        val unreadIds = contact?.let { c ->
            _uiState.value.messages
                .conversationWith(c.id, conversationId = c.conversationId)
                .filter { it.direction == MessageDirection.RECEIVED && it.readAtMs == null }
                .map { it.id }
        }.orEmpty()
        if (contact != null && unreadIds.isNotEmpty()) io { chatStore.markMessagesRead(unreadIds, readAt) }
        activeSendReadReceipts(unreadIds)
        _uiState.update { state ->
            val resolvedSource = SupportedLanguages.firstOrNull {
                it.code == conversationLanguages.source(contact?.id, state.sourceLanguage.code)
            } ?: state.sourceLanguage
            state.copy(
                selectedContactId = contact?.id,
                selectedContactName = contact?.name ?: "Everyone",
                sourceLanguage = resolvedSource,
                // Outgoing messages preserve sender's own language; each receiver translates on their phone.
                targetLanguage = resolvedSource,
                screen = if (contact == null) AppScreen.RADIO else AppScreen.CONVERSATION,
                notice = contact?.let {
                    "Private chat with ${it.name} · reading & hearing in ${state.listeningLanguage.englishName}"
                }
                    ?: "Broadcasting to everyone · reading & hearing in ${state.listeningLanguage.englishName}",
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
        if (tts.playbackComplete || tts.modelMissing || tts.detail.contains("error", ignoreCase = true) || !tts.ready) {
            phone.playbackBusy = false
        }
        isTtsSpeaking = !tts.playbackComplete && !tts.modelMissing && tts.messageId != null && !tts.detail.contains("error", ignoreCase = true)
        updateBeepSuppression()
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
                missingTtsModelWarning = when {
                    tts.modelMissing -> tts.detail
                    tts.playbackComplete && tts.languageCode == it.listeningLanguage.code -> null
                    else -> it.missingTtsModelWarning
                },
                notice = if (tts.modelMissing) tts.detail else it.notice,
            )
        }
    }

    fun onOfflinePacksInstalled() {
        refreshModelAvailability()
        offlineAsr.prepare(_uiState.value.sourceLanguage.code)
    }

    private fun refreshModelAvailability(
        sourceCode: String = _uiState.value.sourceLanguage.code,
        listeningCode: String = _uiState.value.listeningLanguage.code,
    ) {
        viewModelScope.launch(Dispatchers.IO) {
            val installedTts = org.itantra.app.speech.OfflineSpeechPlayer.REQUIRED_LANGUAGES
                .filter { speechPackStore.isInstalled(it, org.itantra.app.speech.SpeechPackKind.TTS) }
                .toSet()
            val missingTrans = neuralTranslator.missingPacksFor(sourceCode, listeningCode)
            val ttsMissingWarning = if (listeningCode !in installedTts) {
                val langName = SupportedLanguages.find { it.code == listeningCode }?.englishName ?: listeningCode
                val expectedPack = runCatching {
                    org.itantra.app.speech.SpeechModelCatalog.requireLanguage(listeningCode).preferredTtsEngine
                }.getOrDefault("Neural VITS ($listeningCode)")
                "Neural $langName voice model ($expectedPack) is missing on this phone — spoken playback requires that pack"
            } else {
                null
            }
            _uiState.update {
                it.copy(
                    installedTtsLanguages = installedTts,
                    missingTtsModelWarning = ttsMissingWarning,
                    neuralTranslationInstalled = neuralTranslator.sixLanguageInstalled,
                    missingTranslationPacks = missingTrans,
                )
            }
        }
    }

    fun retranslateMessage(message: RadioMessage) {
        val targetLang = _uiState.value.listeningLanguage.code
        viewModelScope.launch {
            val updated = translateExistingMessage(message, targetLang)
            if (updated != null) {
                io { chatStore.saveMessage(updated) }
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { if (it.id == updated.id) updated else it },
                        notice = "Translated to ${SupportedLanguages.find { it.code == targetLang }?.englishName ?: targetLang}",
                    )
                }
            }
        }
    }

    private fun retranslateReceivedMessages(targetLang: String) {
        val snapshot = _uiState.value.messages
        val toTranslate = snapshot.filter {
            it.direction == MessageDirection.RECEIVED &&
                it.text.isNotBlank() &&
                it.messageType != "IMAGE"
        }
        if (toTranslate.isEmpty()) return
        viewModelScope.launch {
            val updatedById = LinkedHashMap<String, RadioMessage>()
            for (msg in toTranslate) {
                val translated = translateExistingMessage(msg, targetLang)
                if (translated != null) {
                    updatedById[msg.id] = translated
                }
            }
            if (updatedById.isNotEmpty()) {
                io { updatedById.values.forEach(chatStore::saveMessage) }
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { updatedById[it.id] ?: it },
                    )
                }
            }
        }
    }

    private suspend fun translateExistingMessage(message: RadioMessage, targetLang: String): RadioMessage? {
        val rawOriginal = message.semantic?.entities?.get("srcText")?.takeIf { it.isNotBlank() }
            ?: message.originalText?.takeIf { it.isNotBlank() }
            ?: message.text.trim()
        if (rawOriginal.isBlank()) return null
        val isLoc = org.itantra.app.translation.LocationMessageFormatter.isLocationMessage(message.text, message.semantic) ||
            org.itantra.app.translation.LocationMessageFormatter.isLocationMessage(rawOriginal, message.semantic)
        val result = if (isLoc) {
            val formatted = org.itantra.app.translation.LocationMessageFormatter.formatDisplay(rawOriginal, message.semantic, targetLang)
            TranslationResult(
                text = formatted,
                originalText = rawOriginal,
                method = if (message.sourceLanguage == targetLang) TranslationMethod.NONE else TranslationMethod.PHRASEBOOK,
                confidence = 1.0f,
            )
        } else {
            translateIncoming(
                text = rawOriginal,
                source = message.sourceLanguage,
                target = targetLang,
                semantic = message.semantic,
                messageId = message.id,
            )
        }
        val preservedOriginal = message.originalText?.takeIf { it.isNotBlank() }
            ?: message.semantic?.entities?.get("srcText")?.takeIf { it.isNotBlank() }
            ?: rawOriginal
        return message.copy(
            text = result.text,
            targetLanguage = targetLang,
            originalText = preservedOriginal,
            translationMethod = result.method,
            translationConfidence = result.confidence,
        )
    }

    fun testAllTtsVoices() {
        val installed = _uiState.value.installedTtsLanguages
        if (installed.isEmpty()) {
            _uiState.update { it.copy(notice = _uiState.value.missingTtsModelWarning ?: _uiState.value.ttsDetail) }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(notice = "Playing installed neural voice packs (${installed.joinToString(", ")})") }
            TTS_DEMO_SAMPLES.filterKeys { it in installed }.forEach { (language, text) ->
                _speechRequests.emit(SpeechRequest(text, language, false, playbackSpeed = _uiState.value.voicePlaybackSpeed))
            }
        }
    }

    fun replayMessage(message: RadioMessage) {
        val rawText = message.text.trim()
        if (rawText.isBlank()) return
        viewModelScope.launch {
            val targetLang = _uiState.value.listeningLanguage.code
            val isLoc = org.itantra.app.translation.LocationMessageFormatter.isLocationMessage(rawText, message.semantic)
            val resolvedText: String
            val spokenLanguage: String
            if (isLoc) {
                spokenLanguage = targetLang
                resolvedText = org.itantra.app.translation.LocationMessageFormatter.formatSpeech(rawText, message.semantic, targetLang)
            } else {
                val baseText = message.semantic?.entities?.get("srcText")?.takeIf { it.isNotBlank() }
                    ?: message.originalText?.takeIf { it.isNotBlank() }
                    ?: rawText
                val detectedBase = detectScriptLanguage(baseText)
                val effectiveSrc = detectedBase ?: message.sourceLanguage
                val translation = if (effectiveSrc == targetLang && scriptMatchesLanguage(detectedBase, targetLang)) {
                    TranslationResult(baseText, baseText, TranslationMethod.NONE, 1.0f)
                } else {
                    translateIncoming(baseText, message.sourceLanguage, targetLang, message.semantic, messageId = message.id)
                }
                resolvedText = translation.text
                if (translation.text != message.text || message.targetLanguage != targetLang) {
                    val preservedOriginal = message.originalText?.takeIf { it.isNotBlank() } ?: baseText
                    val updatedMsg = message.copy(
                        text = translation.text,
                        targetLanguage = targetLang,
                        originalText = preservedOriginal,
                        translationMethod = translation.method,
                        translationConfidence = translation.confidence,
                    )
                    io { chatStore.saveMessage(updatedMsg) }
                    _uiState.update { state ->
                        state.copy(messages = state.messages.map { if (it.id == updatedMsg.id) updatedMsg else it })
                    }
                }
                spokenLanguage = org.itantra.app.translation.TranslationRouting.resolveSpokenLanguage(
                    textToSpeak = resolvedText,
                    preferredTargetLanguage = targetLang,
                    sourceLanguage = message.sourceLanguage,
                    translationMethod = translation.method,
                )
            }
            val langName = SupportedLanguages.find { it.code == spokenLanguage }?.englishName ?: spokenLanguage
            val hasNeuralVoice = speechPackStore.isInstalled(spokenLanguage, org.itantra.app.speech.SpeechPackKind.TTS)
            if (hasNeuralVoice) {
                _uiState.update { it.copy(notice = "Playing speech in $langName...") }
            } else {
                val expectedPack = runCatching {
                    org.itantra.app.speech.SpeechModelCatalog.requireLanguage(spokenLanguage).preferredTtsEngine
                }.getOrDefault("Neural VITS")
                _uiState.update {
                    it.copy(notice = "Neural $langName voice model ($expectedPack) is missing — cannot speak without robotic fallback")
                }
            }
            _speechRequests.emit(
                SpeechRequest(
                    text = resolvedText,
                    languageCode = spokenLanguage,
                    emergency = message.priority == MessagePriority.EMERGENCY,
                    stctsProsody = if (spokenLanguage == "en" && !isLoc) message.semantic?.entities?.get(org.itantra.stcts.StctsSpeechCodec.ENTITY) else null,
                    messageId = message.id,
                    playbackSpeed = _uiState.value.voicePlaybackSpeed,
                )
            )
        }
    }

    fun updatePermissions(
        microphoneGranted: Boolean,
        nearbyGranted: Boolean,
        bluetoothGranted: Boolean,
        showResult: Boolean,
        wifiSsidGranted: Boolean = nearbyGranted,
        notificationGranted: Boolean = true,
    ) {
        _uiState.update {
            it.copy(
                hasMicrophonePermission = microphoneGranted,
                hasNearbyPermission = nearbyGranted,
                hasBluetoothPermission = bluetoothGranted,
                hasWifiSsidPermission = wifiSsidGranted,
                hasNotificationPermission = notificationGranted,
                notice = if (!showResult) it.notice else when {
                    microphoneGranted && nearbyGranted && bluetoothGranted && wifiSsidGranted ->
                        if (notificationGranted) "Microphone, Precise Location/Wi‑Fi and Bluetooth access enabled"
                        else "Radio & mic permissions enabled; enable Notifications for background iTantra Edge alerts"
                    nearbyGranted && !wifiSsidGranted ->
                        "Precise Location permission is needed on Android to read the \"iTantra Edge\" Wi-Fi SSID"
                    nearbyGranted -> "Wi‑Fi Direct enabled; microphone permission is still needed for voice"
                    microphoneGranted -> "Microphone enabled; nearby-device / Location permission is still needed for Wi‑Fi"
                    else -> "Microphone and Wi‑Fi/Location permissions were not granted"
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
            LinkKind.HUB_WIFI -> {
                wifiDirect.disconnect()
                bluetooth.disconnect()
                val hub = hubWifi.hubState.value
                val direct = hubWifi.state.value
                _uiState.update {
                    it.copy(
                        linkKind = kind,
                        linkStatus = when (direct.status) {
                            DirectLinkStatus.DISCOVERING, DirectLinkStatus.CONNECTING -> LinkStatus.SEARCHING
                            DirectLinkStatus.CONNECTED -> LinkStatus.CONNECTED
                            DirectLinkStatus.UNSUPPORTED -> LinkStatus.UNSUPPORTED
                            else -> LinkStatus.DISCONNECTED
                        },
                        peerName = direct.peerName,
                        linkDetail = hub.detail,
                        connectedPeers = direct.connectedPeers,
                        isRelayOwner = false,
                        activePeerAddress = direct.activePeerAddress,
                        wifiGroupFormed = direct.wifiGroupFormed,
                        appHandshakeComplete = direct.appHandshakeComplete,
                        hubConnectionState = hub,
                    )
                }
            }
            LinkKind.WIFI_DIRECT -> {
                bluetooth.disconnect()
                val direct = wifiDirect.state.value
                _uiState.update {
                    it.copy(
                        linkKind = kind,
                        linkStatus = when (direct.status) {
                            DirectLinkStatus.DISCOVERING, DirectLinkStatus.CONNECTING -> LinkStatus.SEARCHING
                            DirectLinkStatus.CONNECTED -> LinkStatus.CONNECTED
                            DirectLinkStatus.UNSUPPORTED -> LinkStatus.UNSUPPORTED
                            else -> LinkStatus.DISCONNECTED
                        },
                        peerName = direct.peerName,
                        linkDetail = direct.detail,
                        peers = wifiDirect.peers.value,
                        connectedPeers = direct.connectedPeers,
                        isRelayOwner = direct.isRelayOwner,
                        activePeerAddress = direct.activePeerAddress,
                        wifiGroupFormed = direct.wifiGroupFormed,
                        appHandshakeComplete = direct.appHandshakeComplete,
                    )
                }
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
                    languageCode = "en",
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
        rescuePreferences.edit().putString("role", DisasterRole.NORMAL.name).apply()
        hubWifi.setEmergencyLocationSharing(false)
        _uiState.update {
            it.copy(
                linkKind = LinkKind.WIFI_DIRECT,
                linkStatus = LinkStatus.SEARCHING,
                disasterRole = DisasterRole.NORMAL,
                linkDetail = "Starting peer discovery",
                notice = "Searching for nearby iTantra phones…",
            )
        }
        wifiDirect.discover()
    }

    fun startEmergencySearch() {
        // Broadcast / queue emergency message so it transmits immediately over LoRa,
        // or transmits as soon as Wi-Fi Direct or Bluetooth connects to a rescue station.
        send("EMERGENCY SOS: I AM IN DANGER. Immediate rescue required.", MessagePriority.EMERGENCY)

        if (_uiState.value.linkKind == LinkKind.LORA) {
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
        hubWifi.setEmergencyLocationSharing(true)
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
        val btManager = getApplication<Application>().getSystemService(android.content.Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val btAdapter = btManager?.adapter
        if (btAdapter != null && !btAdapter.isEnabled) {
            _systemUiRequests.tryEmit(SystemUiRequest.RequestBluetoothEnable)
            _uiState.update { it.copy(notice = "Please enable Bluetooth to discover nearby devices") }
            return
        }
        _uiState.update { it.copy(linkKind = LinkKind.BLUETOOTH, linkStatus = LinkStatus.SEARCHING, notice = "Scanning for compatible iTantra phones…") }
        bluetooth.discover()
    }

    fun onBluetoothEnableResult(allowed: Boolean) {
        if (allowed) {
            _uiState.update { it.copy(notice = "Bluetooth enabled · scanning for compatible iTantra devices…") }
            beginBluetoothSearch()
        } else {
            _uiState.update { it.copy(notice = "Bluetooth is required for offline Bluetooth link") }
        }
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
        val btManager = getApplication<Application>().getSystemService(android.content.Context.BLUETOOTH_SERVICE) as? android.bluetooth.BluetoothManager
        val btAdapter = btManager?.adapter
        if (btAdapter != null && !btAdapter.isEnabled) {
            _systemUiRequests.tryEmit(SystemUiRequest.RequestBluetoothEnable)
            _uiState.update { it.copy(notice = "Please enable Bluetooth to connect to ${peer.name}") }
            return
        }
        _uiState.update { it.copy(notice = "Connecting to ${peer.name} · approve pairing on both phones if asked") }
        bluetooth.connect(peer)
    }

    fun testLink() {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(linkTestRunning = true, linkTestResult = "Testing link…") }
            val started = when (_uiState.value.linkKind) {
                LinkKind.HUB_WIFI -> hubWifi.testLink()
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
            LinkKind.HUB_WIFI -> hubWifi.disconnect(userInitiated = true)
            LinkKind.WIFI_DIRECT -> wifiDirect.disconnect()
            LinkKind.BLUETOOTH -> bluetooth.disconnect()
            LinkKind.LORA -> lora.disconnect()
        }
        rescuePreferences.edit().putString("role", DisasterRole.NORMAL.name).apply()
        hubWifi.setEmergencyLocationSharing(false)
        _uiState.update {
            it.copy(
                linkStatus = LinkStatus.DISCONNECTED,
                wifiGroupFormed = false,
                appHandshakeComplete = false,
                peerName = "No peer connected",
                linkDetail = "Session ended · choose Create or Join to connect again",
                connectedPeers = 0,
                activePeerAddress = null,
                peers = emptyList(),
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
        val langCode = current.sourceLanguage.code
        if (offlineAsr.supports(langCode)) {
            if (current.asrStatus == AsrStatus.LOADING) {
                _uiState.update { it.copy(notice = "Speech model is loading (${current.sourceLanguage.englishName}) · please hold on a moment") }
                return
            } else if (current.asrStatus != AsrStatus.READY) {
                offlineAsr.prepare(langCode)
                _uiState.update { it.copy(notice = "Initializing ${current.sourceLanguage.englishName} speech model...") }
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
                    notice = "${current.sourceLanguage.englishName} voice input is not supported in this offline build.",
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

    fun sendCustomEmergency(text: String) {
        val trimmed = text.trim()
        if (trimmed.isEmpty()) return
        send(trimmed, MessagePriority.EMERGENCY)
    }

    fun runOfflineVerification(targetMessage: RadioMessage, currentMessages: List<RadioMessage>) {
        if (targetMessage.priority == MessagePriority.EMERGENCY) return
        viewModelScope.launch(Dispatchers.Default) {
            val evidence = org.itantra.app.verification.OfflineVerificationEngine.verify(targetMessage, currentMessages)
            if (evidence != null) {
                _uiState.update { state ->
                    state.copy(verificationMap = state.verificationMap + (targetMessage.id to evidence))
                }
            }
            val recent = currentMessages.filter {
                it.id != targetMessage.id &&
                it.priority != MessagePriority.EMERGENCY &&
                (System.currentTimeMillis() - it.sentAtMs) < 6 * 3600_000L
            }.takeLast(15)
            val updates = mutableMapOf<String, org.itantra.app.verification.VerificationEvidence>()
            for (other in recent) {
                val otherEv = org.itantra.app.verification.OfflineVerificationEngine.verify(other, currentMessages)
                if (otherEv != null) updates[other.id] = otherEv
            }
            if (updates.isNotEmpty()) {
                _uiState.update { state ->
                    state.copy(verificationMap = state.verificationMap + updates)
                }
            }
        }
    }

    fun sendLocationMessage() {
        viewModelScope.launch {
            val app = getApplication<Application>()
            if (!org.itantra.app.transport.RescueLocation.isLocationEnabled(app)) {
                _uiState.update { it.copy(notice = "⚠️ Location is disabled. Please turn ON GPS in device settings.") }
            }
            val loc = org.itantra.app.transport.RescueLocation.acquireBestLocation(app, timeoutMs = 3500L)
            val bat = org.itantra.app.transport.RescueBattery.getPercentage(app)
            val entities = buildMap {
                put("isLocation", "true")
                if (loc != null) {
                    put("latitude", String.format(java.util.Locale.US, "%.6f", loc.latitude))
                    put("longitude", String.format(java.util.Locale.US, "%.6f", loc.longitude))
                    put("accuracy", loc.accuracy.toInt().toString())
                    put("locationAt", loc.timestamp.toString())
                    if (loc.isLastKnown) put("isLastKnown", "true")
                } else {
                    put("locationUnavailable", "true")
                }
                if (bat >= 0) put("battery", bat.toString())
            }
            val seedPayload = SemanticPayload(
                intent = SemanticIntent.LOCATION_UPDATE,
                confidence = 0.96f,
                entities = entities,
            )
            val displayText = org.itantra.app.translation.LocationMessageFormatter.formatDisplay(
                text = "",
                semantic = seedPayload,
                targetLanguage = _uiState.value.sourceLanguage.code,
            )
            send(displayText, MessagePriority.NORMAL, prebuiltLocationEntities = entities)
        }
    }

    fun refreshReceiverLocation() {
        viewModelScope.launch {
            val loc = org.itantra.app.transport.RescueLocation.acquireBestLocation(getApplication(), timeoutMs = 2000L)
            _uiState.update { it.copy(receiverLocation = loc) }
        }
    }

    fun openOfflineMap(senderLocation: org.itantra.app.transport.EnhancedLocation?, battery: Int?, senderName: String) {
        refreshReceiverLocation()
        _uiState.update {
            it.copy(
                offlineMapOpen = true,
                selectedSosLocation = senderLocation,
                selectedSosBattery = battery,
                selectedSosSenderName = senderName
            )
        }
    }

    fun closeOfflineMap() {
        _uiState.update { it.copy(offlineMapOpen = false) }
    }

    fun setUiLanguage(code: String) {
        uiLanguagePreferences.edit().putString("language_code", code).apply()
        val matchedLang = SupportedLanguages.firstOrNull { it.code == code }
        val syncTarget = matchedLang?.takeIf { !_uiState.value.listeningLanguageExplicit }
        if (syncTarget != null) {
            io { chatStore.saveProfileLanguage(syncTarget.code, explicit = true) }
            wifiDirect.updatePreferredLanguage(syncTarget.code)
            hubWifi.setProfile(_uiState.value.profileName, syncTarget.code)
            bluetooth.updatePreferredLanguage(syncTarget.code)
            lora.updatePreferredLanguage(syncTarget.code)
        }
        _uiState.update {
            it.copy(
                uiLanguage = code,
                listeningLanguage = syncTarget ?: it.listeningLanguage,
                listeningLanguageExplicit = if (syncTarget != null) true else it.listeningLanguageExplicit,
                uiLanguagePickerOpen = false,
                notice = matchedLang?.let { lang -> "App interface language set to ${lang.englishName}" } ?: it.notice,
            )
        }
        if (syncTarget != null) {
            refreshModelAvailability(listeningCode = syncTarget.code)
            retranslateReceivedMessages(syncTarget.code)
        }
    }

    fun setUiLanguagePickerOpen(open: Boolean) {
        _uiState.update { it.copy(uiLanguagePickerOpen = open) }
    }

    /** Sends an image, voice audio file, or general binary file (<= 10 MiB) via durable HTTP outbox. */
    fun sendAttachment(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val resolver = context.contentResolver
            val detectedMime = resolver.getType(uri)?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
            val displayName = resolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }?.takeIf { it.isNotBlank() } ?: "attachment_${System.currentTimeMillis()}"

            val bytes = runCatching {
                resolver.openInputStream(uri)?.use { input ->
                    val out = java.io.ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val read = input.read(buf)
                        if (read <= 0) break
                        total += read
                        if (total > org.itantra.app.transport.DefaultUnoHttpHubClient.MAX_ATTACHMENT_BYTES) {
                            return@runCatching null
                        }
                        out.write(buf, 0, read)
                    }
                    out.toByteArray()
                }
            }.getOrNull()

            if (bytes == null) {
                _uiState.update { it.copy(notice = "Attachment exceeds 10 MiB limit or could not be read") }
                return@launch
            }

            val current = _uiState.value
            val msgId = org.itantra.app.model.generateUniqueMessageId()
            val dir = File(context.filesDir, "attachments").apply { mkdirs() }
            val safeName = displayName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val savedFile = File(dir, "${msgId}_$safeName").apply { writeBytes(bytes) }
            val localUri = Uri.fromFile(savedFile).toString()

            val msgType = when {
                detectedMime.startsWith("image/") -> "IMAGE"
                detectedMime.startsWith("audio/") -> "VOICE"
                else -> "FILE"
            }
            val label = when (msgType) {
                "IMAGE" -> "📷 $displayName"
                "VOICE" -> "🎙️ $displayName"
                else -> "📎 $displayName (${bytes.size / 1024} KB)"
            }
            val msg = RadioMessage(
                id = msgId,
                text = label,
                sourceLanguage = current.sourceLanguage.code,
                targetLanguage = current.sourceLanguage.code,
                direction = MessageDirection.SENT,
                state = if (hubWifi.isHttpModeActive()) DeliveryState.SENT else DeliveryState.QUEUED,
                packetBytes = bytes.size,
                imageUri = if (msgType == "IMAGE") localUri else null,
                mediaUrl = localUri,
                mediaMimeType = detectedMime,
                messageType = msgType,
                transferProgress = if (hubWifi.isHttpModeActive()) 1.0f else 0f,
                transferStatus = if (hubWifi.isHttpModeActive()) "Queued for UNO Q Hub" else "Offline · attachment saved in outbox",
                recipientId = current.selectedContactId,
                recipientName = current.selectedContactName,
                senderId = hubWifi.nodeId,
                senderName = current.profileName,
                sentAtMs = System.currentTimeMillis(),
                conversationId = hubWifi.conversationIdForPeer(current.selectedContactId),
                senderRole = current.hubSettings.hubRole.wireValue,
            )
            chatStore.saveMessage(msg)
            _uiState.update { state -> state.copy(messages = appendMessage(state.messages, msg)) }

            val queued = if (hubWifi.isHttpModeActive()) {
                hubWifi.sendMediaMessage(msg, bytes, displayName, detectedMime)
            } else {
                hubWifi.queueHttpOutboxOffline(msg, bytes, displayName, detectedMime)
            }
            if (queued) pendingMessages[msgId] = msg
            _uiState.update { state ->
                state.copy(
                    notice = if (hubWifi.isHttpModeActive()) "Uploading $displayName..." else "Offline · $displayName saved in iTantra outbox",
                )
            }
        }
    }

    fun sendImage(photoFile: File, caption: String = "") {
        if (caption.isNotBlank()) {
            send(caption.trim(), MessagePriority.NORMAL)
        }
        viewModelScope.launch(Dispatchers.IO) {
            val context = getApplication<Application>()
            val current = _uiState.value
            val isLora = current.linkKind == LinkKind.LORA
            val compressed = runCatching {
                if (isLora) {
                    // Ultra-compact resolution & compression: ~500-650 bytes total, transfers in ~2-3 seconds over LoRa
                    org.itantra.app.transport.RescueImageCodec.compressAndOptimize(photoFile, maxDimension = 80, quality = 18)
                } else {
                    org.itantra.app.transport.RescueImageCodec.compressAndOptimize(photoFile)
                }
            }.getOrNull()
            if (compressed == null) {
                _uiState.update { it.copy(notice = "Failed to process captured photo") }
                return@launch
            }
            val (compressedBytes, checksum) = compressed

            val myNodeId = when (current.linkKind) {
                LinkKind.HUB_WIFI -> hubWifi.nodeId
                LinkKind.WIFI_DIRECT -> wifiDirect.nodeId
                LinkKind.BLUETOOTH -> bluetooth.nodeId
                LinkKind.LORA -> lora.nodeId
            }

            val imageId = org.itantra.app.model.generateUniqueMessageId()
            val imagesDir = File(context.filesDir, "images").apply { mkdirs() }
            val savedFile = File(imagesDir, "sent_$imageId.jpg")
            savedFile.writeBytes(compressedBytes)
            val localUri = Uri.fromFile(savedFile).toString()

            val photoText = if (caption.isNotBlank()) "📷 Photo: ${caption.trim()}" else "📷 Photo"
            val initialMsg = RadioMessage(
                id = imageId,
                text = photoText,
                sourceLanguage = "en",
                targetLanguage = "en",
                direction = MessageDirection.SENT,
                state = DeliveryState.SENT,
                imageUri = localUri,
                transferProgress = 0f,
                transferStatus = if (isLora) "Transmitting over LoRa (865.2 MHz)... 0%" else "Sending photo... 0%",
                recipientId = current.selectedContactId,
                recipientName = current.selectedContactName,
                senderId = myNodeId,
                senderName = current.profileName,
                sentAtMs = System.currentTimeMillis(),
                conversationId = hubWifi.conversationIdForPeer(current.selectedContactId),
                messageType = "IMAGE",
                mediaMimeType = "image/jpeg",
            )
            io { chatStore.saveMessage(initialMsg) }
            _uiState.update { state ->
                state.copy(messages = appendMessage(state.messages, initialMsg))
            }

            if (current.linkKind == LinkKind.HUB_WIFI) {
                if (hubWifi.isHttpModeActive()) {
                    val queued = hubWifi.sendMediaMessage(
                        message = initialMsg,
                        mediaBytes = compressedBytes,
                        fileName = "photo_$imageId.jpg",
                        mimeType = "image/jpeg",
                    )
                    if (queued) pendingMessages[imageId] = initialMsg
                    pendingImageTransfers.remove(imageId)
                    _uiState.update { state ->
                        state.copy(
                            messages = state.messages.map { msg ->
                                if (msg.id == imageId) msg.copy(
                                    transferProgress = if (queued) 1.0f else 0f,
                                    transferStatus = if (queued) "Photo queued to UNO Q Hub" else "Photo upload failed",
                                ) else msg
                            },
                        )
                    }
                    return@launch
                } else if (hubWifi.hubState.value.phase != org.itantra.app.transport.HubConnectionPhase.READY) {
                    val queuedPhoto = initialMsg.copy(
                        state = DeliveryState.QUEUED,
                        transferStatus = "Offline · photo saved in outbox",
                    )
                    io { chatStore.saveMessage(queuedPhoto) }
                    pendingMessages[imageId] = queuedPhoto
                    _uiState.update { state ->
                        state.copy(
                            messages = state.messages.map { if (it.id == imageId) queuedPhoto else it },
                            notice = "Offline · photo saved in iTantra outbox with ID $imageId",
                        )
                    }
                    return@launch
                }
            }

            val chunkSize = if (isLora) 120 else org.itantra.app.transport.RescueImageCodec.CHUNK_SIZE
            val chunks = org.itantra.app.transport.RescueImageCodec.createChunks(
                transferId = imageId,
                imageBytes = compressedBytes,
                senderId = myNodeId,
                recipientId = current.selectedContactId,
                checksum = checksum,
                chunkSize = chunkSize,
            )
            pendingImageTransfers[imageId] = chunks.size
            var sentCount = 0
            var failed = false

            if (isLora) {
                // Tactical LoRa Simplex Multi-Pass Transmission:
                // To avoid half-duplex radio collisions on 865.2 MHz, chunks are sent in redundant passes.
                // Receiver stays in pure RX mode and reconstructs the image as soon as all chunks are received.
                val totalPasses = 3
                var passSuccess = false
                for (pass in 1..totalPasses) {
                    for ((index, chunk) in chunks.withIndex()) {
                        val ok = lora.sendImageChunk(chunk)
                        if (!ok) {
                            failed = true
                            break
                        }
                        sentCount++
                        val overallProgress = (sentCount.toFloat() / (chunks.size * totalPasses)).coerceAtMost(0.95f)
                        val statusText = "LoRa TX: chunk ${index + 1}/${chunks.size} (pass $pass/$totalPasses) ${(overallProgress * 100).toInt()}%"
                        _uiState.update { state ->
                            state.copy(messages = state.messages.map { msg ->
                                if (msg.id == imageId) msg.copy(
                                    transferProgress = overallProgress,
                                    transferStatus = statusText
                                ) else msg
                            })
                        }
                        // 240ms pacing ensures SX1262 transmitter buffer has completely sent the packet before next write
                        delay(240L)
                    }
                    if (failed) break
                    passSuccess = true
                    if (pass < totalPasses) delay(120L)
                }
                failed = !passSuccess
            } else {
                for (chunk in chunks) {
                    val ok = when (_uiState.value.linkKind) {
                        LinkKind.HUB_WIFI -> hubWifi.sendImageChunk(chunk)
                        LinkKind.WIFI_DIRECT -> wifiDirect.sendImageChunk(chunk)
                        LinkKind.BLUETOOTH -> bluetooth.sendImageChunk(chunk)
                        else -> false
                    }
                    if (!ok) {
                        failed = true
                        break
                    }
                    sentCount++
                    val progress = sentCount.toFloat() / chunks.size
                    val statusText = "Sending photo... ${(progress * 100).toInt()}%"
                    _uiState.update { state ->
                        state.copy(messages = state.messages.map { msg ->
                            if (msg.id == imageId) msg.copy(
                                transferProgress = progress,
                                transferStatus = statusText
                            ) else msg
                        })
                    }
                    delay(25L)
                }
            }

            val finalMsg = if (!failed) {
                initialMsg.copy(
                    transferProgress = 1.0f,
                    transferStatus = when {
                        isLora -> "Photo sent over LoRa · awaiting confirmation"
                        current.linkKind == LinkKind.HUB_WIFI -> "Photo sent to UNO Q · awaiting rescuer"
                        else -> "Photo sent · awaiting confirmation"
                    },
                    state = DeliveryState.SENT,
                )
            } else {
                initialMsg.copy(
                    transferProgress = (sentCount.toFloat() / (if (isLora) chunks.size * 3 else chunks.size)).coerceAtMost(1f),
                    transferStatus = if (isLora) "LoRa transmission interrupted" else "Photo transfer failed [RETRY]",
                    state = DeliveryState.QUEUED
                )
            }
            io { chatStore.saveMessage(finalMsg) }
            _uiState.update { state ->
                state.copy(
                    messages = state.messages.map { if (it.id == imageId) finalMsg else it },
                    notice = if (!failed) {
                        if (isLora) "Photo transmitted over LoRa SX1262 (${chunks.size} chunks in ~2s)" else "Photo sent successfully (${chunks.size} chunks)"
                    } else "Photo transfer interrupted"
                )
            }
            if (!failed) {
                runOfflineVerification(finalMsg, _uiState.value.messages)
            }
        }
    }

    fun retryImageSend(messageId: String) {
        val msg = _uiState.value.messages.firstOrNull { it.id == messageId } ?: return
        val uriStr = msg.imageUri ?: return
        val uri = Uri.parse(uriStr)
        val file = if (uri.scheme == "file") File(uri.path ?: "") else null
        if (file != null && file.exists()) {
            sendImage(file)
        } else {
            _uiState.update { it.copy(notice = "Original photo file not found for retry") }
        }
    }

    private fun handleIncomingImageChunk(chunk: org.itantra.app.transport.ImageChunkPacket) {
        val current = _uiState.value
        val myId = when (current.linkKind) {
            LinkKind.WIFI_DIRECT -> wifiDirect.nodeId
            LinkKind.BLUETOOTH -> bluetooth.nodeId
            LinkKind.LORA -> lora.nodeId
            else -> current.profileName
        }
        // Do NOT send per-chunk ACKs over LoRa to prevent half-duplex TX/RX radio collisions
        if (current.linkKind != LinkKind.LORA) {
            val ack = org.itantra.app.transport.ImageAckPacket(
                transferId = chunk.transferId,
                chunkIndex = chunk.chunkIndex,
                senderId = myId,
                recipientId = chunk.senderId,
            )
            when (current.linkKind) {
                LinkKind.HUB_WIFI -> hubWifi.sendImageAck(ack)
                LinkKind.WIFI_DIRECT -> wifiDirect.sendImageAck(ack)
                LinkKind.BLUETOOTH -> bluetooth.sendImageAck(ack)
                else -> {}
            }
        }

        // Check if image has already been fully received and assembled
        val existing = _uiState.value.messages.firstOrNull { it.id == chunk.transferId }
        if (existing?.imageUri != null && (existing.transferProgress ?: 0f) >= 1.0f) {
            // Already assembled and displayed; ignore duplicate redundant pass chunks
            return
        }

        val result = imageAssembler.processChunk(chunk)
        val senderContact = current.contacts.firstOrNull { it.id == chunk.senderId || it.name.equals(chunk.senderId, ignoreCase = true) }
        val senderId = senderContact?.id ?: chunk.senderId
        val senderName = senderContact?.name ?: chunk.senderId
        val recipientId = chunk.recipientId ?: current.selectedContactId ?: myId

        when (result) {
            is org.itantra.app.transport.AssemblyStatus.InProgress -> {
                val progressFloat = (result.percent / 100f).coerceAtMost(0.99f)
                val status = "Receiving photo... ${result.percent}% (${result.receivedCount}/${result.totalChunks})"
                if (existing != null) {
                    _uiState.update { state ->
                        state.copy(messages = state.messages.map { msg ->
                            if (msg.id == chunk.transferId) msg.copy(
                                transferProgress = progressFloat,
                                transferStatus = status,
                                senderId = senderId,
                                senderName = senderName,
                                recipientId = recipientId,
                            ) else msg
                        })
                    }
                } else {
                    val receivingMsg = RadioMessage(
                        id = chunk.transferId,
                        text = "📷 Photo",
                        sourceLanguage = "en",
                        targetLanguage = "en",
                        direction = MessageDirection.RECEIVED,
                        state = DeliveryState.ACKNOWLEDGED,
                        transferProgress = progressFloat,
                        transferStatus = status,
                        senderId = senderId,
                        senderName = senderName,
                        recipientId = recipientId,
                        sentAtMs = System.currentTimeMillis()
                    )
                    _uiState.update { state ->
                        state.copy(messages = appendMessage(state.messages, receivingMsg))
                    }
                }
            }
            is org.itantra.app.transport.AssemblyStatus.Complete -> {
                runCatching {
                    val imagesDir = File(getApplication<Application>().filesDir, "images").apply { mkdirs() }
                    val imageFile = File(imagesDir, "recv_${chunk.transferId}.jpg")
                    imageFile.writeBytes(result.imageBytes)
                    val localUri = Uri.fromFile(imageFile).toString()
                    val completedMsg = RadioMessage(
                        id = chunk.transferId,
                        text = "📷 Photo",
                        sourceLanguage = "en",
                        targetLanguage = "en",
                        direction = MessageDirection.RECEIVED,
                        state = DeliveryState.ACKNOWLEDGED,
                        imageUri = localUri,
                        transferProgress = 1.0f,
                        transferStatus = "Photo received",
                        senderId = senderId,
                        senderName = senderName,
                        recipientId = recipientId,
                        sentAtMs = System.currentTimeMillis()
                    )
                    io { chatStore.saveMessage(completedMsg) }
                    _uiState.update { state ->
                        val hasMsg = state.messages.any { it.id == chunk.transferId }
                        state.copy(
                            messages = if (hasMsg) {
                                state.messages.map { if (it.id == chunk.transferId) completedMsg else it }
                            } else {
                                appendMessage(state.messages, completedMsg)
                            },
                            notice = "Photo received and verified (CRC32 OK)"
                        )
                    }
                    runOfflineVerification(completedMsg, _uiState.value.messages)
                }.onFailure { err ->
                    _uiState.update { state ->
                        state.copy(notice = "Failed to save received photo: ${err.message}")
                    }
                }
            }
            is org.itantra.app.transport.AssemblyStatus.Failed -> {
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { msg ->
                            if (msg.id == chunk.transferId) msg.copy(
                                transferStatus = "Photo corrupted (${result.reason})"
                            ) else msg
                        },
                        notice = "Received photo failed integrity check: ${result.reason}"
                    )
                }
            }
        }
    }

    private fun handleImageAck(ack: org.itantra.app.transport.ImageAckPacket) {
        val totalChunks = pendingImageTransfers[ack.transferId] ?: return
        if (ack.chunkIndex >= totalChunks - 1) {
            pendingImageTransfers.remove(ack.transferId)
            acknowledge(ack.transferId)
            _uiState.update { state ->
                state.copy(
                    messages = state.messages.map { msg ->
                        if (msg.id == ack.transferId && msg.direction == MessageDirection.SENT) {
                            msg.copy(transferStatus = "Photo delivered to rescuer")
                        } else msg
                    },
                )
            }
        }
    }

    private fun send(
        text: String,
        priority: MessagePriority,
        stctsProsody: String? = null,
        recordedDurationMs: Int = 0,
        prebuiltLocationEntities: Map<String, String>? = null,
        audioFilePath: String? = null,
    ) {
        viewModelScope.launch {
            val current = _uiState.value
            val hubHttpReady = current.linkKind == LinkKind.HUB_WIFI && hubWifi.isHttpModeActive()
            val recipientAvailable = hubHttpReady ||
                priority == MessagePriority.EMERGENCY ||
                current.linkKind == LinkKind.LORA ||
                current.selectedContactId == null ||
                current.selectedContactId in current.onlineContactIds
            val canTransmitNow = (hubHttpReady || current.linkStatus == LinkStatus.CONNECTED) && recipientAvailable
            val analyzed = SemanticEngine.analyze(text, priority)

            // Attach location & battery telemetry ONLY for SOS / Emergency or manual location pin messages
            val isLocationIntent = prebuiltLocationEntities != null || priority == MessagePriority.EMERGENCY || text.startsWith("📍")
            val telemetryEntities = if (prebuiltLocationEntities != null) {
                buildMap {
                    putAll(analyzed.entities)
                    putAll(prebuiltLocationEntities)
                }
            } else if (isLocationIntent) {
                val loc = org.itantra.app.transport.RescueLocation.acquireBestLocation(getApplication(), timeoutMs = 1500L)
                val bat = org.itantra.app.transport.RescueBattery.getPercentage(getApplication())
                buildMap {
                    putAll(analyzed.entities)
                    if (text.startsWith("📍")) put("isLocation", "true")
                    if (loc != null) {
                        put("latitude", String.format(java.util.Locale.US, "%.6f", loc.latitude))
                        put("longitude", String.format(java.util.Locale.US, "%.6f", loc.longitude))
                        put("accuracy", loc.accuracy.toInt().toString())
                        put("locationAt", loc.timestamp.toString())
                        if (loc.isLastKnown) put("isLastKnown", "true")
                    } else {
                        put("locationUnavailable", "true")
                    }
                    if (bat >= 0) {
                        put("battery", bat.toString())
                    }
                }
            } else {
                analyzed.entities
            }
            val resolvedIntent = if (prebuiltLocationEntities != null || text.startsWith("📍")) {
                if (analyzed.intent == SemanticIntent.UNKNOWN) SemanticIntent.LOCATION_UPDATE else analyzed.intent
            } else analyzed.intent
            val analyzedWithTelemetry = analyzed.copy(intent = resolvedIntent, entities = telemetryEntities)

            val semanticWithProsody = if (stctsProsody != null && current.sourceLanguage.code == "en" &&
                current.selectedContactId != null && current.contacts.any { it.id == current.selectedContactId && it.stcts })
                analyzedWithTelemetry.copy(entities = analyzedWithTelemetry.entities + (org.itantra.stcts.StctsSpeechCodec.ENTITY to stctsProsody)) else analyzedWithTelemetry

            // Receiver-first architecture: always send the sender's original message in sourceLanguage
            // alongside srcText/telemetry metadata so every receiver translates into their own listening language.
            val outgoingLanguage = current.sourceLanguage.code
            val finalText = text
            val finalOriginal = text
            val finalSemantic = semanticWithProsody.copy(
                entities = semanticWithProsody.entities + ("srcText" to text),
            )

            val myNodeId = when (current.linkKind) {
                LinkKind.HUB_WIFI -> hubWifi.nodeId
                LinkKind.WIFI_DIRECT -> wifiDirect.nodeId
                LinkKind.BLUETOOTH -> bluetooth.nodeId
                LinkKind.LORA -> lora.nodeId
            }

            val voiceFile = audioFilePath?.let { java.io.File(it).takeIf { f -> f.exists() && f.length() > 44L } }
            val voiceBytes = if (current.linkKind == LinkKind.HUB_WIFI && voiceFile != null) {
                runCatching { voiceFile.readBytes() }.getOrNull()
            } else null

            val sent = RadioMessage(
                text = finalText,
                sourceLanguage = outgoingLanguage,
                targetLanguage = outgoingLanguage,
                priority = priority,
                direction = MessageDirection.SENT,
                state = if (canTransmitNow) DeliveryState.SENT else DeliveryState.QUEUED,
                semantic = finalSemantic,
                recipientId = current.selectedContactId,
                recipientName = current.selectedContactName,
                senderId = myNodeId,
                senderName = current.profileName,
                recordedDurationMs = recordedDurationMs,
                originalText = finalOriginal,
                translationMethod = TranslationMethod.NONE,
                translationConfidence = 1.0f,
                conversationId = if (current.linkKind == LinkKind.HUB_WIFI) hubWifi.conversationIdForPeer(current.selectedContactId) else null,
                senderRole = if (current.linkKind == LinkKind.HUB_WIFI) current.hubSettings.hubRole.wireValue else null,
                messageType = if (voiceBytes != null) "VOICE" else null,
                mediaMimeType = if (voiceBytes != null) "audio/wav" else null,
                mediaUrl = voiceFile?.toURI()?.toString(),
            )
            val encodedBytes = MessageCodec.encode(sent).toByteArray(Charsets.UTF_8).size
            val sentWithBytes = sent.copy(packetBytes = encodedBytes + (voiceBytes?.size ?: 0))
            _uiState.update { state ->
                state.copy(
                    draft = if (state.draft == text) "" else state.draft,
                    semanticPreview = if (state.draft == text) null else state.semanticPreview,
                    messages = appendMessage(state.messages, sentWithBytes),
                    metrics = state.metrics.copy(lastPacketBytes = sentWithBytes.packetBytes),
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
            val isHubHttpOutbox = current.linkKind == LinkKind.HUB_WIFI && !current.hubSettings.preferLegacyTcp
            if (!isHubHttpOutbox && (current.linkKind == LinkKind.WIFI_DIRECT || current.linkKind == LinkKind.HUB_WIFI)) {
                pendingMessages[sent.id] = sentWithBytes
                if (canTransmitNow) retrySchedule.attempted(sent.id, android.os.SystemClock.elapsedRealtime())
            }
            // Persist in local SQLite messages & serialized HTTP outbox BEFORE transmission
            withContext(Dispatchers.IO) { chatStore.saveMessage(sentWithBytes) }
            if (isHubHttpOutbox) {
                if (voiceBytes != null && hubHttpReady) {
                    hubWifi.sendMediaMessage(sentWithBytes, voiceBytes, "voice_${sent.id}.wav", "audio/wav")
                } else {
                    hubWifi.queueHttpOutboxOffline(
                        message = sentWithBytes,
                        mediaBytes = voiceBytes,
                        fileName = if (voiceBytes != null) "voice_${sent.id}.wav" else null,
                        mimeType = if (voiceBytes != null) "audio/wav" else null,
                    )
                }
            } else if (!canTransmitNow) {
                pendingMessages[sent.id] = sentWithBytes
            } else if (!activeSend(sentWithBytes)) {
                pendingMessages[sent.id] = sentWithBytes
                _uiState.update { state ->
                    state.copy(
                        messages = state.messages.map { if (it.id == sent.id) it.copy(state = DeliveryState.QUEUED) else it },
                        notice = "The link changed during transmission · message retained for retry",
                    )
                }
                io { chatStore.updateDelivery(sent.id, DeliveryState.QUEUED) }
            }

            if (priority != MessagePriority.EMERGENCY) {
                runOfflineVerification(sentWithBytes, _uiState.value.messages)
            } else {
                val currentHub = hubWifi.hubState.value
                if (org.itantra.app.transport.DefaultUnoPortalClient.shouldFallbackToPort80(
                        isHubWifiLink = current.linkKind == LinkKind.HUB_WIFI,
                        http8082Active = hubHttpReady,
                        wifiConnected = currentHub.wifiConnected,
                        unoPortalActive = currentHub.unoPortalActive,
                    ) &&
                    sosPortalSubmittedIds.add(sent.id)
                ) {
                    io {
                        val portalResult = hubWifi.submitEmergencyToUnoPortal(sentWithBytes)
                        if (portalResult?.ok == true && !portalResult.incidentId.isNullOrBlank()) {
                            chatStore.updateDeliveryIfPending(sent.id, DeliveryState.HUB_RECEIVED)
                            _uiState.update { state ->
                                state.copy(
                                    messages = state.messages.map { msg ->
                                        if (msg.id == sent.id && msg.state in setOf(DeliveryState.QUEUED, DeliveryState.SENT)) {
                                            msg.copy(state = DeliveryState.HUB_RECEIVED)
                                        } else msg
                                    },
                                    notice = "🚨 SOS saved via port 80 fallback (${portalResult.incidentId})",
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun flushPendingMessages() {
        if (pendingMessages.isEmpty()) return
        val now = android.os.SystemClock.elapsedRealtime()
        val exhausted = pendingMessages.values.filter { retrySchedule.isExhausted(it.id) }
        if (exhausted.isNotEmpty()) {
            val failedIds = exhausted.mapTo(hashSetOf()) { it.id }
            exhausted.forEach {
                pendingMessages.remove(it.id)
                io { chatStore.updateDelivery(it.id, DeliveryState.FAILED) }
            }
            _uiState.update { state ->
                state.copy(messages = state.messages.map { if (it.id in failedIds) it.copy(state = DeliveryState.FAILED) else it })
            }
        }
        val delivered = pendingMessages.values
            .sortedBy { if (it.priority == MessagePriority.EMERGENCY) 0 else 1 }
            .filter { msg ->
                if (_uiState.value.linkKind == LinkKind.HUB_WIFI &&
                    msg.recipientId != null && msg.recipientId != "*" &&
                    !hubWifi.hasEncryptionKeyFor(msg.recipientId)
                ) {
                    return@filter false
                }
                retrySchedule.due(msg.id, now) && activeSend(msg).also { success ->
                    if (success) retrySchedule.attempted(msg.id, now)
                }
            }
        if (delivered.isEmpty()) return
        if (_uiState.value.linkKind != LinkKind.WIFI_DIRECT && _uiState.value.linkKind != LinkKind.HUB_WIFI) {
            delivered.forEach { pendingMessages.remove(it.id) }
        }
        io { delivered.forEach { chatStore.updateDelivery(it.id, DeliveryState.SENT) } }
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
        io { chatStore.updateDeliveryIfNotRead(id, DeliveryState.ACKNOWLEDGED) }
        _uiState.update { state ->
            state.copy(messages = state.messages.map { message ->
                if (message.id == id &&
                    message.direction == MessageDirection.SENT &&
                    message.state != DeliveryState.READ &&
                    message.state != DeliveryState.SPOKEN
                ) {
                    message.copy(state = DeliveryState.ACKNOWLEDGED)
                } else message
            })
        }
    }

    private fun activeSend(message: RadioMessage): Boolean = when (_uiState.value.linkKind) {
        LinkKind.HUB_WIFI -> {
            val uri = message.imageUri
            if (message.messageType == "IMAGE" && !uri.isNullOrBlank() && message.attachmentId.isNullOrBlank() && hubWifi.isHttpModeActive()) {
                val fileBytes = runCatching {
                    val file = java.io.File(java.net.URI(uri))
                    if (file.exists()) file.readBytes() else null
                }.getOrNull()
                if (fileBytes != null) {
                    hubWifi.sendMediaMessage(message, fileBytes, "photo_${message.id}.jpg", message.mediaMimeType ?: "image/jpeg")
                } else {
                    hubWifi.send(message)
                }
            } else {
                hubWifi.send(message)
            }
        }
        LinkKind.WIFI_DIRECT -> wifiDirect.send(message)
        LinkKind.BLUETOOTH -> bluetooth.send(message)
        LinkKind.LORA -> lora.send(message)
    }

    private fun activeSendReadReceipts(ids: Collection<String>) = when (_uiState.value.linkKind) {
        LinkKind.HUB_WIFI -> hubWifi.sendReadReceipts(ids)
        LinkKind.WIFI_DIRECT -> wifiDirect.sendReadReceipts(ids)
        LinkKind.BLUETOOTH -> bluetooth.sendReadReceipts(ids)
        LinkKind.LORA -> lora.sendReadReceipts(ids.toList())
    }

    private suspend fun handleIncomingPacket(packet: org.itantra.app.transport.IncomingPacket, sendReceipt: (Collection<String>) -> Unit) {
        if (packet.originId.isNotBlank()) {
            val isVictimHubReply = _uiState.value.linkKind == LinkKind.HUB_WIFI &&
                _uiState.value.hubSettings.hubRole == org.itantra.app.transport.HubDeviceRole.VICTIM &&
                !packet.conversationId.isNullOrBlank()
            if (isVictimHubReply) {
                hubWifi.recordVictimConversationId(packet.conversationId)
            }
            val existing = _uiState.value.contacts.firstOrNull { it.id == packet.originId }
            val contact = existing?.copy(
                connected = true,
                name = packet.originName.ifBlank { existing.name },
                conversationId = packet.conversationId ?: existing.conversationId,
                role = packet.senderRole ?: existing.role,
            ) ?: DirectContact(
                id = packet.originId,
                name = packet.originName,
                languageCode = packet.sourceLanguage,
                connected = true,
                role = packet.senderRole,
                conversationId = packet.conversationId,
            )
            withContext(Dispatchers.IO) {
                runCatching { chatStore.upsertContact(contact) }
                if (isVictimHubReply && !packet.conversationId.isNullOrBlank()) {
                    runCatching {
                        chatStore.updateContactConversationId(
                            org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID,
                            packet.conversationId,
                        )
                    }
                }
            }
            _uiState.update { state ->
                val withOrigin = (state.contacts.filterNot { it.id == packet.originId } + contact).distinctBy { it.id }
                val updatedContacts = if (isVictimHubReply && !packet.conversationId.isNullOrBlank()) {
                    val hasRescueTeam = withOrigin.any { it.id == org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID }
                    if (hasRescueTeam) {
                        withOrigin.map {
                            if (it.id == org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID) {
                                it.copy(conversationId = packet.conversationId, connected = true)
                            } else it
                        }
                    } else {
                        withOrigin + DirectContact(
                            id = org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID,
                            name = org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_DISPLAY_NAME,
                            languageCode = "en",
                            connected = true,
                            role = "RESCUER",
                            conversationId = packet.conversationId,
                        )
                    }
                } else withOrigin
                state.copy(
                    contacts = updatedContacts,
                    onlineContactIds = state.onlineContactIds + packet.originId +
                        if (isVictimHubReply) setOf(org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID) else emptySet(),
                )
            }
        }
        // Item 6: Deduplicate against committed SQLite records; re-ACK retransmissions of committed messages.
        val committedInDb = withContext(Dispatchers.IO) { chatStore.hasCommittedMessage(packet.id) }
        if (committedInDb) {
            if (_uiState.value.linkKind == LinkKind.HUB_WIFI) {
                hubWifi.confirmIncomingPersisted(packet.id)
            }
            return
        }
        if (_uiState.value.messages.any { it.id == packet.id }) {
            if (_uiState.value.linkKind == LinkKind.HUB_WIFI) {
                hubWifi.confirmIncomingPersisted(packet.id)
            }
            return
        }
        if (phoneControl(packet)) return
        if (phone.state.value.phase == PhonePhase.ACTIVE && (phone.state.value.peerId == packet.originId || phone.state.value.peerId == "*")) {
            phone.keepAlive()
        }
        pausePhoneForPlayback()
        val latency = (System.currentTimeMillis() - packet.sentAtMs).coerceAtLeast(0)
        val hasSrcText = !packet.semantic?.entities?.get("srcText").isNullOrBlank()
        val effectiveTarget = org.itantra.app.translation.TranslationRouting.resolveEffectiveTargetLanguage(
            packetSourceLanguage = packet.sourceLanguage,
            packetTargetLanguage = packet.targetLanguage,
            listeningLanguage = _uiState.value.listeningLanguage.code,
            hasOriginalSourceText = hasSrcText,
            listeningLanguageExplicit = true,
        )
        val translation = translateIncoming(
            text = packet.text,
            source = packet.sourceLanguage,
            target = effectiveTarget,
            semantic = packet.semantic,
            messageId = packet.id,
        )
        val preservedOriginal = packet.semantic?.entities?.get("srcText")?.takeIf { it.isNotBlank() }
            ?: translation.originalText
            ?: packet.text
        val openConversation = packet.recipientId != null &&
            _uiState.value.screen == AppScreen.CONVERSATION &&
            (_uiState.value.selectedContactId == packet.originId ||
                (!packet.conversationId.isNullOrBlank() &&
                    _uiState.value.contacts.firstOrNull { it.id == _uiState.value.selectedContactId }?.conversationId == packet.conversationId))
        val received = RadioMessage(
            id = packet.id, text = translation.text, sourceLanguage = packet.sourceLanguage,
            targetLanguage = effectiveTarget, priority = packet.priority, direction = MessageDirection.RECEIVED,
            state = DeliveryState.ACKNOWLEDGED, sentAtMs = packet.sentAtMs, latencyMs = latency,
            packetBytes = packet.packetBytes, semantic = packet.semantic, recipientId = packet.recipientId,
            recipientName = packet.recipientName, senderId = packet.originId, senderName = packet.originName,
            readAtMs = if (openConversation) System.currentTimeMillis() else null,
            originalText = preservedOriginal, translationMethod = translation.method,
            translationConfidence = translation.confidence,
            imageUri = if (packet.messageType == "IMAGE") (packet.semantic?.entities?.get("localMediaUri") ?: packet.mediaUrl) else null,
            transferProgress = if (packet.semantic?.entities?.containsKey("localMediaUri") == true) 1.0f else null,
            transferStatus = when {
                packet.messageType == "IMAGE" && packet.semantic?.entities?.containsKey("localMediaUri") == true -> "Photo received from hub"
                packet.messageType == "VOICE" && packet.semantic?.entities?.containsKey("localMediaUri") == true -> "Voice clip received from hub"
                packet.messageType == "FILE" && packet.semantic?.entities?.containsKey("localMediaUri") == true -> "File received from hub"
                else -> null
            },
            conversationId = packet.conversationId,
            replyToMessageId = packet.replyToMessageId,
            attachmentId = packet.attachmentId,
            mediaUrl = packet.mediaUrl,
            mediaMimeType = packet.mediaMimeType,
            messageType = packet.messageType,
            senderRole = packet.senderRole,
        )
        val isLoc = org.itantra.app.translation.LocationMessageFormatter.isLocationMessage(translation.text, packet.semantic)
        val srcForCheck = packet.semantic?.entities?.get("srcText")?.takeIf { it.isNotBlank() } ?: packet.text
        val missingTransPacks = if (!isLoc &&
            packet.sourceLanguage != effectiveTarget &&
            translation.method == TranslationMethod.NONE &&
            !scriptMatchesLanguage(detectScriptLanguage(srcForCheck), effectiveTarget)
        ) {
            neuralTranslator.missingPacksFor(detectScriptLanguage(srcForCheck) ?: packet.sourceLanguage, effectiveTarget)
        } else emptyList()
        val incomingNotice = when {
            packet.priority == MessagePriority.EMERGENCY ->
                "🚨 ${org.itantra.app.ui.UiStrings.emergencyLabel(effectiveTarget)} (${packet.originName.ifBlank { "Unknown" }}): ${translation.text}"
            missingTransPacks.isNotEmpty() ->
                "Offline translation model (${missingTransPacks.joinToString()}) missing — showing original message"
            else -> null
        }

        // Item 7: Persist to SQLite FIRST and verify saveMessage() returns true BEFORE updating persistence-dependent state or ACKing.
        val persistedLocally = withContext(Dispatchers.IO) {
            chatStore.saveMessage(received)
        }
        if (!persistedLocally) {
            android.util.Log.e("ITantraViewModel", "SQLite saveMessage failed for ${received.id}; skipping UI commit & delivery ACK")
            return
        }

        _uiState.update { state -> state.copy(
            messages = appendMessage(state.messages, received),
            metrics = state.metrics.copy(lastPacketBytes = packet.packetBytes, lastLatencyMs = latency, messagesDelivered = state.metrics.messagesDelivered + 1),
            missingTranslationPacks = if (missingTransPacks.isNotEmpty()) missingTransPacks else state.missingTranslationPacks,
            notice = incomingNotice ?: state.notice,
        ) }
        val spokenLanguage = if (isLoc) {
            effectiveTarget
        } else {
            org.itantra.app.translation.TranslationRouting.resolveSpokenLanguage(
                textToSpeak = translation.text,
                preferredTargetLanguage = effectiveTarget,
                sourceLanguage = packet.sourceLanguage,
                translationMethod = translation.method,
            )
        }
        val textToSpeak = if (isLoc) {
            org.itantra.app.translation.LocationMessageFormatter.formatSpeech(translation.text, packet.semantic, spokenLanguage)
        } else {
            translation.text
        }
        android.util.Log.i(
            "iTantraTTS",
            "incoming_emit src=${packet.sourceLanguage} tgt=$effectiveTarget spoken=$spokenLanguage method=${translation.method} text=$textToSpeak",
        )
        val stctsProsody = if (spokenLanguage == "en" && !isLoc && translation.text == packet.text) {
            packet.semantic?.entities?.get(org.itantra.stcts.StctsSpeechCodec.ENTITY)
        } else null
        _speechRequests.emit(SpeechRequest(textToSpeak, spokenLanguage, packet.priority == MessagePriority.EMERGENCY, stctsProsody, packet.id, _uiState.value.voicePlaybackSpeed))
        if (_uiState.value.linkKind == LinkKind.HUB_WIFI) {
            hubWifi.confirmIncomingPersisted(received.id)
        }
        if (openConversation) sendReceipt(listOf(received.id))
        if (packet.priority != MessagePriority.EMERGENCY) {
            runOfflineVerification(received, _uiState.value.messages)
        }
    }

    private fun applyReadReceipt(messageId: String, readAtMs: Long) {
        io { chatStore.updateDelivery(messageId, DeliveryState.READ) }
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
        if (source == target) return TranslationResult(text, text, TranslationMethod.NONE, 1.0f)
        // Try instant (<1ms) exact/semantic offline translation before spinning up heavy ~700MB ONNX IndicTrans2 sessions.
        val fastOffline = OfflineTranslator.translate(text, source, target, semantic = semantic, allowSemanticSafety = true)
        if (fastOffline.method != TranslationMethod.NONE && fastOffline.confidence >= 0.85f && fastOffline.text.trim() != text.trim()) {
            return fastOffline
        }
        val neural = withContext(Dispatchers.Default) {
            runCatching { neuralTranslator.translate(text, source, target) }.getOrNull()
        }
        if (neural != null && neural.text.isNotBlank() && neural.text.trim() != text.trim()) {
            return TranslationResult(neural.text, text, TranslationMethod.NEURAL_INT8, .88f)
        }
        return fastOffline
    }

    private suspend fun translateIncoming(
        text: String,
        source: String,
        target: String,
        semantic: SemanticPayload?,
        messageId: String? = null,
    ): TranslationResult {
        val srcText = semantic?.entities?.get("srcText")?.takeIf { it.isNotBlank() }
        if (org.itantra.app.translation.LocationMessageFormatter.isLocationMessage(text, semantic)) {
            val formatted = org.itantra.app.translation.LocationMessageFormatter.formatDisplay(
                srcText ?: text,
                semantic,
                target,
            )
            val result = TranslationResult(
                text = formatted,
                originalText = srcText ?: text,
                method = if (source == target) TranslationMethod.NONE else TranslationMethod.PHRASEBOOK,
                confidence = 1.0f,
            )
            if (messageId != null) translationCache.put(messageId, target, result)
            return result
        }
        if (messageId != null) {
            translationCache.get(messageId, target)?.let { return it }
        }
        val detected = detectScriptLanguage(text)
        // If we have original source text and target matches packet source, restore original directly without re-translating.
        if (srcText != null && (source == target || scriptMatchesLanguage(detectScriptLanguage(srcText), target))) {
            return TranslationResult(srcText, srcText, TranslationMethod.NONE, 1.0f).also {
                if (messageId != null) translationCache.put(messageId, target, it)
            }
        }
        val scriptMatchesTarget = detected != null && scriptMatchesLanguage(detected, target)
        // If text is already in the target language script and matches same language, skip translation.
        if (scriptMatchesTarget && (source == target || srcText == null)) {
            val method = if (source == target) TranslationMethod.NONE else TranslationMethod.NEURAL_INT8
            return TranslationResult(text, srcText ?: text, method, 0.95f).also {
                if (messageId != null) translationCache.put(messageId, target, it)
            }
        }
        // Reuse sender's pre-translation only when text's own script already matches receiver's target language.
        if (srcText != null && scriptMatchesTarget) {
            return TranslationResult(text, srcText, TranslationMethod.PHRASEBOOK, 1.0f).also {
                if (messageId != null) translationCache.put(messageId, target, it)
            }
        }
        // Otherwise translate from source (preferring preserved original text when available) to receiver's listening language.
        val sourceText = srcText ?: text
        val detectedSrc = detectScriptLanguage(sourceText)
        val effectiveSource = if (srcText != null && detectedSrc == null) source else (detectedSrc ?: source)
        val computed = if (effectiveSource == target || scriptMatchesLanguage(detectedSrc, target)) {
            TranslationResult(sourceText, sourceText, TranslationMethod.NONE, 1.0f)
        } else {
            translateText(sourceText, effectiveSource, target, semantic)
        }
        if (messageId != null) translationCache.put(messageId, target, computed)
        return computed
    }

    private suspend fun applyLiveContacts(contacts: List<DirectContact>, isHub: Boolean = false) {
        val stored = withContext(Dispatchers.IO) {
            contacts.forEach(chatStore::upsertContact)
            chatStore.loadContacts()
        }
        val liveById = contacts.associateBy { it.id }
        val merged = (stored + contacts).distinctBy { it.id }.map { saved ->
            liveById[saved.id]?.copy(connected = true) ?: saved.copy(connected = false)
        }
        _uiState.update { state ->
            val isVictimHub = isHub && state.hubSettings.hubRole == org.itantra.app.transport.HubDeviceRole.VICTIM
            val rescueTeamId = org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID
            val singleLivePeer = if (liveById.size == 1) liveById.values.first() else null
            val preferredNonHub = if (isHub && !isVictimHub) {
                val hubId = state.hubConnectionState.hubNodeId
                val remotePhones = contacts.filter { it.id != hubId }
                if (remotePhones.size == 1) remotePhones.first() else null
            } else null
            val selectedLivePeer = when {
                isVictimHub && (state.selectedContactId == rescueTeamId || state.selectedContactId == null) ->
                    liveById[rescueTeamId] ?: merged.firstOrNull { it.id == rescueTeamId }
                state.selectedContactId != null && state.selectedContactId in liveById ->
                    liveById[state.selectedContactId]
                else -> preferredNonHub ?: singleLivePeer
            }
            state.copy(
                contacts = merged,
                onlineContactIds = liveById.keys,
                selectedContactId = selectedLivePeer?.id ?: state.selectedContactId,
                selectedContactName = selectedLivePeer?.name ?: state.selectedContactName,
                notice = if (state.screen == AppScreen.CONVERSATION && state.linkKind != LinkKind.LORA && state.selectedContactId != null && state.selectedContactId !in liveById) {
                    if (isHub) null else "Contact offline · new messages remain queued"
                } else state.notice,
            )
        }
        updateAsrKnownNames(_uiState.value.profileName, merged)
        if (contacts.isNotEmpty()) flushPendingMessages()
    }

    fun onAppForegroundChanged(visible: Boolean) {
        edgeAppForeground = visible
        if (visible) {
            edgeAutoLauncher.clearNotification()
            _uiState.update { it.copy(batteryOptimizationIgnored = isIgnoringBatteryOptimizations()) }
        }
    }

    fun refreshEdgeWifiState() {
        edgeWifiMonitor.refreshNow()
        _uiState.update { it.copy(batteryOptimizationIgnored = isIgnoringBatteryOptimizations()) }
    }

    fun openEdgeHubCommunicationScreen() {
        edgeAutoLauncher.clearNotification()
        if (_uiState.value.linkKind != LinkKind.HUB_WIFI) selectLink(LinkKind.HUB_WIFI)
        val current = _uiState.value
        if (current.hubSettings.hubRole == org.itantra.app.transport.HubDeviceRole.RESCUER) {
            _uiState.update { state ->
                state.copy(
                    linkKind = LinkKind.HUB_WIFI,
                    screen = if (state.screen == AppScreen.CONVERSATION && state.selectedContactId != null) {
                        AppScreen.CONVERSATION
                    } else {
                        AppScreen.CONTACTS
                    },
                    notice = if (state.hubConnectionState.isReady) {
                        "UNO Q Hub READY · select a victim conversation"
                    } else {
                        state.hubConnectionState.detail
                    },
                )
            }
            return
        }

        val rescueId = org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_CONTACT_ID
        val existingRescue = current.contacts.firstOrNull { it.id == rescueId }
        val resolvedConvId = hubWifi.activeVictimConversationId() ?: existingRescue?.conversationId
        val rescueContact = existingRescue?.copy(
            name = org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_DISPLAY_NAME,
            connected = current.hubConnectionState.isReady,
            role = "RESCUER",
            conversationId = resolvedConvId,
        ) ?: DirectContact(
            id = rescueId,
            name = org.itantra.app.transport.EdgeHubConfig.RESCUE_TEAM_DISPLAY_NAME,
            languageCode = "en",
            connected = current.hubConnectionState.isReady,
            binarySpeech = true,
            role = "RESCUER",
            conversationId = resolvedConvId,
        )
        io { chatStore.upsertContact(rescueContact) }
        val readAt = System.currentTimeMillis()
        val unreadIds = current.messages
            .conversationWith(rescueContact.id, conversationId = resolvedConvId)
            .filter { it.direction == MessageDirection.RECEIVED && it.readAtMs == null }
            .map { it.id }
        if (unreadIds.isNotEmpty()) {
            io { chatStore.markConversationRead(rescueContact.id, readAt) }
            hubWifi.sendReadReceipts(unreadIds)
        }
        _uiState.update { state ->
            val updatedContacts = (state.contacts.filterNot { it.id == rescueId } + rescueContact).distinctBy { it.id }
            state.copy(
                linkKind = LinkKind.HUB_WIFI,
                screen = AppScreen.CONVERSATION,
                contacts = updatedContacts,
                selectedContactId = rescueContact.id,
                selectedContactName = rescueContact.name,
                messages = if (unreadIds.isEmpty()) state.messages else state.messages.map { msg ->
                    if (msg.id in unreadIds) msg.copy(readAtMs = readAt) else msg
                },
                notice = if (state.hubConnectionState.isReady) {
                    "Connected to Rescue Team via ${org.itantra.app.transport.EdgeHubConfig.HARDWARE_AP_SSID}"
                } else null,
            )
        }
    }

    fun reconnectHub() {
        if (_uiState.value.linkKind != LinkKind.HUB_WIFI) selectLink(LinkKind.HUB_WIFI)
        edgeWifiMonitor.refreshNow()
        hubWifi.reconnectNow()
    }

    fun updateHubEndpointConfig(
        host: String,
        portText: String,
        pinnedKey: String,
        framingMode: org.itantra.app.transport.HubWireFramingMode = _uiState.value.hubSettings.framingMode,
        allowUnverifiedDevHub: Boolean = _uiState.value.hubSettings.allowUnverifiedDevHub,
        httpBaseUrl: String = _uiState.value.hubSettings.httpBaseUrl,
        httpPortText: String = _uiState.value.hubSettings.httpApiPort.toString(),
    ) {
        val port = portText.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: org.itantra.app.transport.EdgeHubConfig.DEFAULT_PORT
        val httpPort = httpPortText.trim().toIntOrNull()?.takeIf { it in 1..65535 } ?: org.itantra.app.transport.EdgeHubConfig.DEFAULT_HTTP_PORT
        edgeHubConfigStore.saveEndpoint(host, port, pinnedKey, framingMode, allowUnverifiedDevHub, httpBaseUrl, httpPort)
        val updated = edgeHubConfigStore.load()
        _uiState.update { it.copy(hubSettings = updated, notice = "Saved UNO Q hub settings · reconnecting") }
        if (updated.httpBaseUrl.isNotBlank() || updated.overrideHost.isNotBlank() || hubWifi.hubState.value.wifiConnected) {
            hubWifi.reconnectNow()
        }
    }

    fun updateHubRoleConfig(role: org.itantra.app.transport.HubDeviceRole, rescuerToken: String) {
        edgeHubConfigStore.saveHubRole(role, rescuerToken)
        val updated = edgeHubConfigStore.load()
        val mappedRole = if (role == org.itantra.app.transport.HubDeviceRole.RESCUER) DisasterRole.RESCUE_STATION else DisasterRole.NORMAL
        rescuePreferences.edit().putString("role", mappedRole.name).apply()
        hubWifi.setEmergencyLocationSharing(role == org.itantra.app.transport.HubDeviceRole.VICTIM && mappedRole == DisasterRole.NEED_RESCUE)
        _uiState.update {
            it.copy(
                hubSettings = updated,
                disasterRole = mappedRole,
                notice = "Hub role set to ${role.label} · registering with UNO Q",
            )
        }
        if (hubWifi.hubState.value.wifiConnected) {
            hubWifi.reconnectNow()
        }
    }

    fun clearTrustedHubs() {
        edgeHubConfigStore.clearTrustedHubs()
        _uiState.update {
            it.copy(
                hubSettings = edgeHubConfigStore.load(),
                notice = "Cleared pinned/remembered UNO Q hub keys",
            )
        }
        hubWifi.reconnectNow()
    }

    fun setEmergencyReadyEnabled(enabled: Boolean) {
        edgeHubConfigStore.setEmergencyReadyEnabled(enabled)
        _uiState.update {
            it.copy(
                emergencyReadyEnabled = enabled,
                hubSettings = edgeHubConfigStore.load(),
                batteryOptimizationIgnored = isIgnoringBatteryOptimizations(),
                notice = if (enabled) {
                    "Emergency Ready mode enabled · monitoring iTantra Edge while app stays active"
                } else {
                    "Emergency Ready background preference disabled"
                },
            )
        }
    }

    fun openBatteryOptimizationSettings() {
        _systemUiRequests.tryEmit(SystemUiRequest.OpenBatteryOptimizationSettings)
    }

    fun openWifiSettings() {
        _systemUiRequests.tryEmit(SystemUiRequest.OpenWifiSettings)
    }

    private fun isIgnoringBatteryOptimizations(): Boolean {
        val pm = getApplication<Application>().getSystemService(android.os.PowerManager::class.java)
        return pm?.isIgnoringBatteryOptimizations(getApplication<Application>().packageName) == true
    }

    override fun onCleared() {
        updateCallAudio(false)
        offlineAsr.close()
        neuralTranslator.close()
        edgeWifiMonitor.stop()
        hubWifi.shutdown()
        wifiDirect.close()
        bluetooth.close()
        bleProximityRanger.stop()
        locateSessionManager.release()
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
