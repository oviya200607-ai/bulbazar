package org.itantra.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import org.itantra.app.BuildConfig
import org.itantra.app.model.ConversationMode
import org.itantra.app.model.DeliveryState
import org.itantra.app.model.EmergencyPresets
import org.itantra.app.model.LanguageOption
import org.itantra.app.model.LinkKind
import org.itantra.app.model.MessageDirection
import org.itantra.app.model.MessagePriority
import org.itantra.app.model.OfflineVoiceLanguages
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.model.SupportedLanguages
import org.itantra.app.model.conversationWith
import org.itantra.app.semantic.SemanticEngine
import org.itantra.app.speech.AsrStatus
import org.itantra.app.ui.theme.Alert
import org.itantra.app.ui.theme.Aqua
import org.itantra.app.ui.theme.DeepSpace
import org.itantra.app.ui.theme.Mist
import org.itantra.app.ui.theme.Muted
import org.itantra.app.ui.theme.Panel
import org.itantra.app.ui.theme.PanelLifted
import org.itantra.app.ui.theme.Saffron
import org.itantra.app.transport.DirectPeer
import org.itantra.app.transport.DirectPeerState
import org.itantra.app.transport.DirectContact
import org.itantra.app.translation.TranslationMethod

@Composable
fun ITantraApp(
    viewModel: ITantraViewModel,
    requestPermissions: () -> Unit,
    requestBluetoothHost: () -> Unit,
) {
    val state by viewModel.uiState.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    var emergencyOpen by remember { mutableStateOf(false) }
    var sourcePickerOpen by remember { mutableStateOf(false) }
    var targetPickerOpen by remember { mutableStateOf(false) }
    var profileOpen by remember { mutableStateOf(false) }

    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeNotice()
        }
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.linearGradient(listOf(Color(0xFF101216), Color(0xFF24262B), Color(0xFF111316)))
        )
    ) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Saffron.copy(alpha = .17f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * .92f, size.height * .16f),
                    radius = size.width * .58f,
                ),
                radius = size.width * .58f,
                center = androidx.compose.ui.geometry.Offset(size.width * .92f, size.height * .16f),
            )
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(Color.White.copy(alpha = .08f), Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * .05f, size.height * .72f),
                    radius = size.width * .52f,
                ),
                radius = size.width * .52f,
                center = androidx.compose.ui.geometry.Offset(size.width * .05f, size.height * .72f),
            )
        }
        Scaffold(
            containerColor = Color.Transparent,
            snackbarHost = {
                SnackbarHost(
                    hostState = snackbar,
                    modifier = Modifier.padding(
                        bottom = if (state.screen == AppScreen.RADIO || state.screen == AppScreen.CONVERSATION) 136.dp else 0.dp,
                    ),
                )
            },
            topBar = { AppHeader(state) },
            bottomBar = {
                if (state.screen != AppScreen.CONVERSATION) {
                    BottomNavigation(
                        selected = state.screen,
                        onSelected = viewModel::navigate,
                    )
                }
            },
        ) { padding ->
            when (state.screen) {
            AppScreen.RADIO -> RadioScreen(
                state = state,
                modifier = Modifier.padding(padding),
                onSourcePicker = { sourcePickerOpen = true },
                onTargetPicker = { targetPickerOpen = true },
                onMode = viewModel::setMode,
                onDraft = viewModel::updateDraft,
                onSend = viewModel::sendDraft,
                onTalkStart = viewModel::startTalking,
                onTalkStop = viewModel::stopTalking,
                onEmergency = { emergencyOpen = true },
                onOpenLink = { viewModel.navigate(AppScreen.LINK) },
                onOpenContacts = { viewModel.navigate(AppScreen.CONTACTS) },
            )
            AppScreen.CONTACTS -> ContactsScreen(
                state = state,
                modifier = Modifier.padding(padding),
                onSelect = viewModel::selectContact,
                onOpenLink = { viewModel.navigate(AppScreen.LINK) },
                onSearch = viewModel::updateChatSearch,
                onEditProfile = { profileOpen = true },
            )
            AppScreen.CONVERSATION -> ConversationScreen(
                state = state,
                modifier = Modifier.padding(padding),
                onBack = { viewModel.navigate(AppScreen.CONTACTS) },
                onSourcePicker = { sourcePickerOpen = true },
                onTargetPicker = { targetPickerOpen = true },
                onDraft = viewModel::updateDraft,
                onSend = viewModel::sendDraft,
                onTalkStart = viewModel::startTalking,
                onTalkStop = viewModel::stopTalking,
                onEmergency = { emergencyOpen = true },
            )
            AppScreen.LINK -> LinkScreen(
                state = state,
                modifier = Modifier.padding(padding),
                onSelectTransport = viewModel::selectLink,
                onSearch = viewModel::beginWifiSearch,
                onHostRelay = viewModel::hostWifiRelay,
                onEmergencySearch = viewModel::startEmergencySearch,
                onRescueStation = viewModel::startRescueStation,
                onConnect = viewModel::connectToPeer,
                onBluetoothScan = viewModel::beginBluetoothSearch,
                onBluetoothHost = requestBluetoothHost,
                onBluetoothConnect = viewModel::connectBluetoothPeer,
                onTestLink = viewModel::testLink,
                onOpenContacts = { viewModel.navigate(AppScreen.CONTACTS) },
                onDisconnect = viewModel::disconnectLink,
                requestPermissions = requestPermissions,
            )
            AppScreen.METRICS -> MetricsScreen(state, Modifier.padding(padding), viewModel::testAllTtsVoices)
            }
        }
    }

    if (sourcePickerOpen) LanguageDialog(
        title = "I am speaking",
        selected = state.sourceLanguage,
        onDismiss = { sourcePickerOpen = false },
        onSelect = { viewModel.setSourceLanguage(it); sourcePickerOpen = false },
    )
    if (targetPickerOpen) LanguageDialog(
        title = "Receiver will hear",
        selected = state.targetLanguage,
        onDismiss = { targetPickerOpen = false },
        onSelect = { viewModel.setTargetLanguage(it); targetPickerOpen = false },
    )
    if (emergencyOpen) EmergencyDialog(
        onDismiss = { emergencyOpen = false },
        onSend = { viewModel.sendEmergency(it); emergencyOpen = false },
    )
    if (profileOpen) ProfileDialog(
        currentName = state.profileName,
        currentLanguage = state.listeningLanguage,
        onDismiss = { profileOpen = false },
        onSave = { name, language -> viewModel.updateProfile(name, language); profileOpen = false },
    )
}

@Composable
private fun ConversationScreen(
    state: AppUiState,
    modifier: Modifier,
    onBack: () -> Unit,
    onSourcePicker: () -> Unit,
    onTargetPicker: () -> Unit,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onTalkStart: () -> Unit,
    onTalkStop: () -> Unit,
    onEmergency: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val screenFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { screenFocus.requestFocus() }
    val contactId = state.selectedContactId
    val contactOnline = contactId != null && contactId in state.onlineContactIds
    val messages = state.messages.conversationWith(contactId)
    Column(modifier.fillMaxSize().imePadding().focusRequester(screenFocus).focusable().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Panel)
                .border(1.dp, PanelLifted, RoundedCornerShape(16.dp)).padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(
                Modifier.size(38.dp).clip(CircleShape).clickable(onClick = onBack).background(Saffron.copy(alpha = .13f)),
                contentAlignment = Alignment.Center,
            ) { Text("‹", color = Saffron, fontSize = 28.sp, fontWeight = FontWeight.Light) }
            Spacer(Modifier.width(11.dp))
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(Aqua.copy(alpha = .14f)),
                contentAlignment = Alignment.Center,
            ) { Text(state.selectedContactName.take(1).uppercase(), color = Aqua, fontWeight = FontWeight.Bold) }
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(state.selectedContactName, color = Mist, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                Text(
                    if (state.appHandshakeComplete && contactOnline) "Online · end-to-end sealed channel" else "Offline · messages will remain queued",
                    color = if (state.appHandshakeComplete && contactOnline) Aqua else Saffron,
                    fontSize = 9.sp,
                )
            }
            Text(state.targetLanguage.englishName.uppercase(), color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.height(8.dp))
        LanguageRoute(state.sourceLanguage, state.targetLanguage, onSourcePicker, onTargetPicker)
        Text(
            "You choose both languages · ${state.selectedContactName} receives translated text and hears ${state.targetLanguage.englishName}.",
            color = Muted,
            fontSize = 9.sp,
            lineHeight = 13.sp,
            modifier = Modifier.padding(horizontal = 4.dp, vertical = 6.dp),
        )
        if (messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Private conversation ready", color = Mist, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(5.dp))
                    Text("Text and voice transcripts for this contact appear here.", color = Muted, fontSize = 10.sp)
                }
            }
        } else {
            MessageTimeline(messages, Modifier.weight(1f))
        }
        AnimatedVisibility(state.isHoldingToTalk) { ListeningStrip(state.partialTranscript) }
        Composer(state, onDraft, onSend, onTalkStart, onTalkStop, onEmergency)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AppHeader(state: AppUiState) {
    val compact = LocalConfiguration.current.screenHeightDp < 700
    val headerBackground = Color(0xE61D1F22)
    val statusColor = if (state.linkStatus == LinkStatus.CONNECTED) Aqua else Muted
    Row(
        modifier = Modifier.fillMaxWidth().background(headerBackground).statusBarsPadding()
            .padding(horizontal = 18.dp, vertical = if (compact) 9.dp else 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(if (compact) 34.dp else 40.dp).shadow(8.dp, RoundedCornerShape(13.dp))
                .clip(RoundedCornerShape(13.dp)).background(
                    Brush.linearGradient(
                        listOf(Color(0xFF70675A), Saffron)
                    )
                ),
            contentAlignment = Alignment.Center,
        ) { Text("iT", color = Color.White, fontSize = 14.sp, fontWeight = FontWeight.Black, letterSpacing = (-.5).sp) }
        Spacer(Modifier.width(11.dp))
        Column(Modifier.weight(1f)) {
            Text("iTantra", color = Mist, fontWeight = FontWeight.Bold, fontSize = if (compact) 17.sp else 19.sp, letterSpacing = (-.3).sp)
            if (!compact) Text("VOICE BEYOND NETWORKS", color = Muted, fontSize = 7.sp, letterSpacing = 1.45.sp, fontWeight = FontWeight.SemiBold)
        }
        Row(
            Modifier.clip(CircleShape).background(statusColor.copy(alpha = .11f))
                .border(1.dp, statusColor.copy(alpha = .25f), CircleShape)
                .padding(horizontal = 10.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(statusColor))
            Spacer(Modifier.width(6.dp))
            Text(if (state.linkStatus == LinkStatus.CONNECTED) "LIVE" else "OFFLINE", color = statusColor, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = .7.sp)
        }
    }
}

@Composable
private fun RadioScreen(
    state: AppUiState,
    modifier: Modifier,
    onSourcePicker: () -> Unit,
    onTargetPicker: () -> Unit,
    onMode: (ConversationMode) -> Unit,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onTalkStart: () -> Unit,
    onTalkStop: () -> Unit,
    onEmergency: () -> Unit,
    onOpenLink: () -> Unit,
    onOpenContacts: () -> Unit,
) {
    val compact = LocalConfiguration.current.screenHeightDp < 700
    val screenFocus = remember { FocusRequester() }
    val listState = rememberLazyListState()
    val groupMessages = state.messages.conversationWith(null)
    val leadingItems = 4 + if (state.semanticPreview != null) 1 else 0
    LaunchedEffect(Unit) { screenFocus.requestFocus() }
    LaunchedEffect(groupMessages.size, leadingItems) {
        if (groupMessages.isNotEmpty()) {
            listState.animateScrollToItem(leadingItems + groupMessages.lastIndex)
        }
    }
    Column(modifier.fillMaxSize().imePadding().focusRequester(screenFocus).focusable().padding(horizontal = 16.dp)) {
        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            state = listState,
            contentPadding = PaddingValues(bottom = 6.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            item(key = "connection") {
                ConnectionBanner(state, onOpenLink, compact)
            }
            item(key = "recipient") { RecipientBanner(state, onOpenContacts) }
            item(key = "language") {
                Column {
                    LanguageRoute(state.sourceLanguage, state.targetLanguage, onSourcePicker, onTargetPicker)
                    if (state.sourceLanguage.code != state.targetLanguage.code) {
                        Text(
                            "Receiver translates locally. Safety meaning uses verified templates; ordinary speech uses the offline translation pack when installed.",
                            color = Muted,
                            fontSize = 9.sp,
                            lineHeight = 13.sp,
                            modifier = Modifier.padding(top = 6.dp, start = 4.dp, end = 4.dp),
                        )
                    }
                }
            }
            item(key = "mode") {
                ModeSelector(state.mode, enabled = !state.isHoldingToTalk, onMode = onMode)
            }
            state.semanticPreview?.let { semantic ->
                item(key = "semantic") {
                    SemanticInsightCard(
                        intent = semantic.intent,
                        confidence = semantic.confidence,
                        compactBytes = semantic.compactBytes,
                        preview = SemanticEngine.reconstruct(semantic, state.targetLanguage.code, state.draft),
                        safetyFlags = semantic.safetyFlags,
                    )
                }
            }
            if (groupMessages.isEmpty()) {
                item(key = "empty") {
                    RadioEmptyState(state, Modifier.height(if (compact) 56.dp else 132.dp))
                }
            } else {
                items(groupMessages, key = { it.id }) { message -> MessageBubble(message) }
            }
        }
        AnimatedVisibility(state.isHoldingToTalk) { ListeningStrip(state.partialTranscript) }
        Composer(state, onDraft, onSend, onTalkStart, onTalkStop, onEmergency)
    }
}

@Composable
private fun RecipientBanner(state: AppUiState, onOpenContacts: () -> Unit) {
    val privateRecipient = state.selectedContactId != null
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable(onClick = onOpenContacts)
            .background(Panel).border(1.dp, Color.White.copy(alpha = .13f), RoundedCornerShape(10.dp))
            .padding(horizontal = 13.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text("TO", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .9.sp)
        Spacer(Modifier.width(10.dp))
        Text(state.selectedContactName, color = Mist, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(if (privateRecipient) "E2E SEALED" else "GROUP", color = if (privateRecipient) Aqua else Saffron, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun SemanticInsightCard(
    intent: SemanticIntent,
    confidence: Float,
    compactBytes: Int,
    preview: String,
    safetyFlags: Set<String>,
) {
    val recognized = intent != SemanticIntent.UNKNOWN
    val accent = if (recognized) Aqua else Muted
    val review = when {
        "LOW_CONFIDENCE" in safetyFlags || "UNCLASSIFIED" in safetyFlags -> "REVIEW MEANING"
        "VERIFY_NUMBER" in safetyFlags -> "VERIFY COUNT"
        "LOCATION_MISSING" in safetyFlags -> "ADD LOCATION"
        else -> null
    }
    Row(
        Modifier.fillMaxWidth().padding(top = 6.dp).shadow(2.dp, RoundedCornerShape(11.dp))
            .clip(RoundedCornerShape(11.dp)).background(Panel)
            .border(1.dp, accent.copy(alpha = .24f), RoundedCornerShape(11.dp)).padding(11.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f)) {
            Text("SEMANTIC CORE · ${intent.displayName.uppercase()}", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .6.sp)
            Text(preview, color = Mist, fontSize = 10.sp, maxLines = 2, lineHeight = 14.sp)
        }
        Column(horizontalAlignment = Alignment.End) {
            Text("${(confidence * 100).toInt()}%", color = accent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
            Text("$compactBytes B CORE", color = Muted, fontSize = 7.sp, fontWeight = FontWeight.SemiBold)
            review?.let { Text(it, color = Alert, fontSize = 7.sp, fontWeight = FontWeight.Bold) }
        }
    }
}

@Composable
private fun ConnectionBanner(state: AppUiState, onOpenLink: () -> Unit, compact: Boolean, modifier: Modifier = Modifier) {
    val connected = state.linkStatus == LinkStatus.CONNECTED
    val color = if (connected) Aqua else Saffron
    val peerCount = state.connectedPeers.coerceAtLeast(1)
    val pulseTransition = rememberInfiniteTransition(label = "linkPulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = .45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "linkPulseAlpha",
    )
    Card(
        modifier = modifier.fillMaxWidth().clickable(onClick = onOpenLink).border(1.dp, PanelLifted, RoundedCornerShape(10.dp)),
        colors = CardDefaults.cardColors(containerColor = Panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        shape = RoundedCornerShape(10.dp),
    ) {
        Row(Modifier.padding(horizontal = 13.dp, vertical = if (compact) 8.dp else 10.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(8.dp).alpha(if (connected || state.linkStatus == LinkStatus.SEARCHING) pulse else 1f).clip(CircleShape).background(color))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(if (connected) "LINK ACTIVE" else "LINK NOT ESTABLISHED", color = Mist, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = .8.sp)
                if (!compact && connected) Text("$peerCount peer${if (peerCount == 1) "" else "s"} connected", color = Muted, fontSize = 9.sp)
            }
            Text(if (connected) "View" else "Configure", color = color, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun RadioEmptyState(state: AppUiState, modifier: Modifier) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(horizontal = 28.dp)) {
            Text("No messages in this session", color = Mist, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(4.dp))
            Text(
                if (state.linkStatus == LinkStatus.CONNECTED) "Press and hold to transmit" else "Speech can be transcribed before a link is configured",
                color = Muted,
                fontSize = 10.sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

@Composable
private fun LanguageRoute(source: LanguageOption, target: LanguageOption, onSource: () -> Unit, onTarget: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().shadow(3.dp, RoundedCornerShape(14.dp)).clip(RoundedCornerShape(14.dp))
            .background(Panel).border(1.dp, Color.White.copy(alpha = .14f), RoundedCornerShape(14.dp)),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LanguageField("INPUT", source, Modifier.weight(1f), onSource)
        Text("TO", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
        LanguageField("OUTPUT", target, Modifier.weight(1f), onTarget)
    }
}

@Composable
private fun LanguageField(label: String, language: LanguageOption, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, color = Muted, fontSize = 8.sp, letterSpacing = 1.1.sp)
        Text(language.nativeName, color = Mist, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(language.englishName, color = Muted, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun ModeSelector(mode: ConversationMode, enabled: Boolean, onMode: (ConversationMode) -> Unit) {
    Row(Modifier.fillMaxWidth().shadow(2.dp, RoundedCornerShape(12.dp)).clip(RoundedCornerShape(12.dp)).background(Panel).padding(4.dp)) {
        ModeOption("Push to talk", mode == ConversationMode.PUSH_TO_TALK, enabled, Modifier.weight(1f)) { onMode(ConversationMode.PUSH_TO_TALK) }
        ModeOption("Auto conversation", mode == ConversationMode.CONTINUOUS, enabled, Modifier.weight(1f)) { onMode(ConversationMode.CONTINUOUS) }
    }
}

@Composable
private fun ModeOption(label: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val background by animateColorAsState(if (selected) Saffron.copy(alpha = .17f) else Color.Transparent, tween(220), label = "modeBackground")
    val foreground by animateColorAsState(if (selected) Mist else Muted, tween(220), label = "modeForeground")
    Box(
        modifier.clip(RoundedCornerShape(7.dp)).clickable(enabled = enabled, onClick = onClick).alpha(if (enabled) 1f else .55f)
            .background(background).padding(vertical = 9.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = foreground, fontSize = 11.sp, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal)
    }
}

@Composable
private fun MessageTimeline(messages: List<RadioMessage>, modifier: Modifier) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(messages, key = { it.id }) { MessageBubble(it) }
    }
}

@Composable
private fun MessageBubble(message: RadioMessage) {
    if (message.direction == MessageDirection.SYSTEM) {
        Text(
            message.text,
            color = Muted,
            textAlign = TextAlign.Center,
            fontSize = 11.sp,
            modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        )
        return
    }
    val sent = message.direction == MessageDirection.SENT
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (sent) Arrangement.End else Arrangement.Start) {
        Column(
            Modifier.fillMaxWidth(.84f).clip(
                RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 18.dp,
                    bottomStart = if (sent) 18.dp else 4.dp,
                    bottomEnd = if (sent) 4.dp else 18.dp,
                )
            ).background(
                when {
                    message.priority == MessagePriority.EMERGENCY -> Alert.copy(alpha = .20f)
                    sent -> Saffron.copy(alpha = .18f)
                    else -> PanelLifted
                }
            ).border(
                1.dp,
                if (message.priority == MessagePriority.EMERGENCY) Alert.copy(alpha = .6f) else Color.Transparent,
                RoundedCornerShape(18.dp),
            ).padding(13.dp)
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                if (message.priority == MessagePriority.EMERGENCY) Text("EMERGENCY", color = Alert, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                message.semantic?.takeIf { it.intent != SemanticIntent.UNKNOWN }?.let {
                    Text("SEMANTIC · ${it.intent.displayName.uppercase()}", color = Aqua, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
            Text(message.text, color = Mist, fontSize = 14.sp, lineHeight = 20.sp)
            message.originalText?.takeIf { it != message.text }?.let { original ->
                Spacer(Modifier.height(7.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(PanelLifted))
                Spacer(Modifier.height(6.dp))
                Text(
                    when (message.translationMethod) {
                        TranslationMethod.SEMANTIC_SAFETY -> "OFFLINE SAFETY TRANSLATION · ${(message.translationConfidence * 100).toInt()}%"
                        TranslationMethod.NEURAL_INT8 -> "INDICTRANS2 · INT8 · OFFLINE"
                        TranslationMethod.PHRASEBOOK -> "OFFLINE PHRASE TRANSLATION · REVIEW"
                        TranslationMethod.NONE -> "ORIGINAL"
                    },
                    color = if (message.translationMethod == TranslationMethod.SEMANTIC_SAFETY) Aqua else Saffron,
                    fontSize = 7.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = .5.sp,
                )
                Text("Original: $original", color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
            }
            Spacer(Modifier.height(5.dp))
            Text(
                buildString {
                    append(formatChatTime(message.sentAtMs))
                    append("  •  ${message.packetBytes} B  •  ")
                    append(when (message.state) {
                        DeliveryState.QUEUED -> "○ queued"
                        DeliveryState.EXTERNAL_HANDOFF -> "↗ handed off"
                        DeliveryState.SENT -> "✓ sent"
                        DeliveryState.ACKNOWLEDGED -> "✓✓ delivered"
                        DeliveryState.READ -> "✓✓ read"
                        DeliveryState.SPOKEN -> "played"
                    })
                    message.semantic?.takeIf { it.intent != SemanticIntent.UNKNOWN }?.let { append("  •  ${it.compactBytes} B core") }
                },
                color = if (message.state == DeliveryState.READ) Aqua else if (sent) Saffron else Aqua,
                fontSize = 9.sp,
            )
        }
    }
}

@Composable
private fun ListeningStrip(partialTranscript: String) {
    val transition = rememberInfiniteTransition(label = "listening")
    val pulse by transition.animateFloat(
        initialValue = .35f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(550), RepeatMode.Reverse),
        label = "pulse",
    )
    Row(
        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(8.dp)).background(Panel).border(1.dp, PanelLifted, RoundedCornerShape(8.dp)).padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(9.dp).alpha(pulse).clip(CircleShape).background(Saffron))
        Spacer(Modifier.width(9.dp))
        Text(
            partialTranscript.ifBlank { "Listening — pause or release to finish" },
            color = Mist,
            fontSize = 11.sp,
            maxLines = 2,
        )
    }
}

@Composable
private fun Composer(
    state: AppUiState,
    onDraft: (String) -> Unit,
    onSend: () -> Unit,
    onTalkStart: () -> Unit,
    onTalkStop: () -> Unit,
    onEmergency: () -> Unit,
) {
    val haptic = LocalHapticFeedback.current
    val talkCorner by animateDpAsState(if (state.isHoldingToTalk) 31.dp else 16.dp, spring(), label = "talkCorner")
    val talkScale by animateFloatAsState(if (state.isHoldingToTalk) .97f else 1f, spring(), label = "talkScale")
    val talkColor by animateColorAsState(if (state.isHoldingToTalk) Saffron else Panel, tween(180), label = "talkColor")
    val talkShape = RoundedCornerShape(talkCorner)
    val talkInteraction = if (state.mode == ConversationMode.CONTINUOUS) {
        Modifier.clickable {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (state.isHoldingToTalk) onTalkStop() else onTalkStart()
        }
    } else {
        Modifier.pointerInput(Unit) {
            detectTapGestures(onPress = {
                haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                onTalkStart()
                tryAwaitRelease()
                onTalkStop()
            })
        }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = onDraft,
                placeholder = { Text("Message", color = Muted, fontSize = 13.sp) },
                modifier = Modifier.weight(1f).shadow(2.dp, RoundedCornerShape(14.dp)),
                shape = RoundedCornerShape(10.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Saffron.copy(alpha = .45f),
                    unfocusedBorderColor = Color.White.copy(alpha = .16f),
                    cursorColor = Saffron,
                    focusedContainerColor = Panel,
                    unfocusedContainerColor = Panel,
                ),
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
            )
            Button(
                onClick = onSend,
                enabled = state.draft.isNotBlank(),
                modifier = Modifier.width(64.dp).height(52.dp).semantics { contentDescription = "Send typed message" },
                contentPadding = PaddingValues(0.dp),
                shape = RoundedCornerShape(10.dp),
            ) { Text("SEND", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = .5.sp) }
        }
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onEmergency,
                colors = ButtonDefaults.buttonColors(containerColor = PanelLifted.copy(alpha = .78f), contentColor = Alert),
                modifier = Modifier.height(62.dp).shadow(3.dp, RoundedCornerShape(16.dp)).border(1.dp, Alert.copy(alpha = .16f), RoundedCornerShape(16.dp)).semantics { contentDescription = "Open emergency priority messages" },
                shape = RoundedCornerShape(16.dp),
            ) { Text("SOS", fontWeight = FontWeight.Black) }
            Box(
                modifier = Modifier.weight(1f).height(62.dp).graphicsLayer { scaleX = talkScale; scaleY = talkScale }
                    .shadow(if (state.isHoldingToTalk) 10.dp else 3.dp, talkShape).clip(talkShape)
                    .background(talkColor).border(1.dp, if (state.isHoldingToTalk) Saffron else Color.White.copy(alpha = .16f), talkShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = when {
                            state.mode == ConversationMode.CONTINUOUS && state.isHoldingToTalk -> "Stop automatic conversation"
                            state.mode == ConversationMode.CONTINUOUS -> "Start automatic conversation"
                            state.linkStatus == LinkStatus.CONNECTED -> "Hold to speak and send"
                            else -> "Hold to transcribe speech offline"
                        }
                    }
                    .then(talkInteraction),
                contentAlignment = Alignment.Center,
            ) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center) {
                    AnimatedVisibility(state.isHoldingToTalk) {
                        Row { VoiceWaveform(Color.White); Spacer(Modifier.width(12.dp)) }
                    }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            when {
                                state.mode == ConversationMode.CONTINUOUS && state.isHoldingToTalk -> "TAP TO STOP"
                                state.mode == ConversationMode.CONTINUOUS -> "START CONVERSATION"
                                state.isHoldingToTalk && state.linkStatus == LinkStatus.CONNECTED -> "RELEASE TO TRANSMIT"
                                state.isHoldingToTalk -> "RELEASE TO TRANSCRIBE"
                                else -> "PRESS AND HOLD"
                            },
                            color = if (state.isHoldingToTalk) Color.White else Mist,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            when (state.asrStatus) {
                                AsrStatus.READY -> "${state.sourceLanguage.englishName} speech engine ready"
                                AsrStatus.LOADING -> "Loading speech engine"
                                AsrStatus.LISTENING -> "Transcribing speech"
                                AsrStatus.PROCESSING -> "Finalizing transcript"
                                AsrStatus.UNSUPPORTED -> "Voice pack unavailable · type to send"
                                AsrStatus.ERROR -> "Speech engine error"
                            },
                            color = if (state.isHoldingToTalk) Color.White.copy(alpha = .78f) else Muted,
                            fontSize = 9.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceWaveform(color: Color) {
    val transition = rememberInfiniteTransition(label = "voiceWave")
    val phase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 6.283f,
        animationSpec = infiniteRepeatable(tween(780), RepeatMode.Restart),
        label = "voiceWavePhase",
    )
    Canvas(Modifier.width(42.dp).height(22.dp)) {
        val bars = 6
        val barWidth = 3.dp.toPx()
        val gap = (size.width - bars * barWidth) / (bars - 1)
        repeat(bars) { index ->
            val ratio = .25f + .75f * kotlin.math.abs(kotlin.math.sin(phase + index * .82f))
            val barHeight = size.height * ratio
            drawRoundRect(
                color = color,
                topLeft = androidx.compose.ui.geometry.Offset(index * (barWidth + gap), (size.height - barHeight) / 2f),
                size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
            )
        }
    }
}

@Composable
private fun ContactsScreen(
    state: AppUiState,
    modifier: Modifier,
    onSelect: (DirectContact?) -> Unit,
    onOpenLink: () -> Unit,
    onSearch: (String) -> Unit,
    onEditProfile: () -> Unit,
) {
    val screenFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { screenFocus.requestFocus() }
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val selectContact: (DirectContact?) -> Unit = { contact ->
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
        onSelect(contact)
    }
    val query = state.chatSearch.trim()
    val recentContacts = state.contacts.map { contact ->
        val conversation = state.messages.conversationWith(contact.id)
        val last = conversation.lastOrNull()
        val unread = conversation.count { it.direction == MessageDirection.RECEIVED && it.readAtMs == null }
        Triple(contact, last, unread)
    }.filter { (contact, _, _) ->
        query.isBlank() || contact.name.contains(query, ignoreCase = true) ||
            state.messages.conversationWith(contact.id).any { it.text.contains(query, ignoreCase = true) }
    }.sortedWith(compareByDescending<Triple<DirectContact, RadioMessage?, Int>> { it.second?.sentAtMs ?: 0L }
        .thenByDescending { it.first.connected })
    LazyColumn(
        modifier.fillMaxSize().focusRequester(screenFocus).focusable().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Chats", color = Mist, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
                    Text("Private, offline conversation history", color = Muted, fontSize = 12.sp)
                }
                TextButton(onClick = onEditProfile) { Text("PROFILE") }
            }
        }
        item {
            Card(
                modifier = Modifier.fillMaxWidth().clickable(onClick = onEditProfile),
                colors = CardDefaults.cardColors(containerColor = Panel),
                shape = RoundedCornerShape(14.dp),
            ) {
                Row(Modifier.padding(13.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background(Saffron.copy(alpha = .15f)), contentAlignment = Alignment.Center) {
                        Text(state.profileName.take(1).uppercase(), color = Saffron, fontWeight = FontWeight.Black)
                    }
                    Spacer(Modifier.width(11.dp))
                    Column(Modifier.weight(1f)) {
                        Text(state.profileName, color = Mist, fontWeight = FontWeight.Bold)
                        Text("Receives voice in ${state.listeningLanguage.englishName} · tap to edit", color = Muted, fontSize = 9.sp)
                    }
                    Text("EDIT", color = Saffron, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
        item {
            OutlinedTextField(
                value = state.chatSearch,
                onValueChange = onSearch,
                modifier = Modifier.fillMaxWidth(),
                singleLine = true,
                placeholder = { Text("Search contacts and messages") },
                shape = RoundedCornerShape(14.dp),
            )
        }
        item {
            ContactCard(
                name = "Everyone",
                detail = "Broadcast to the complete relay group",
                language = state.targetLanguage.englishName,
                selected = state.selectedContactId == null,
                accent = Saffron,
                connected = state.appHandshakeComplete,
                onClick = { selectContact(null) },
            )
        }
        if (recentContacts.isEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), elevation = CardDefaults.cardElevation(2.dp)) {
                    Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(if (query.isBlank()) "No iTantra chats yet" else "No matching chats", color = Mist, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(5.dp))
                        Text("Create a Wi‑Fi Direct link. Connected phones exchange identity and listening language automatically.", color = Muted, fontSize = 10.sp, textAlign = TextAlign.Center, lineHeight = 15.sp)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = onOpenLink) { Text("OPEN LINK") }
                    }
                }
            }
        } else {
            item { Text("RECENT", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp) }
            items(recentContacts, key = { it.first.id }) { (contact, last, unread) ->
                ContactCard(
                    name = contact.name,
                    detail = last?.text ?: if (contact.publicKey != null) "End-to-end sealed chat" else "Legacy contact · update required",
                    language = SupportedLanguages.firstOrNull { it.code == contact.languageCode }?.englishName ?: contact.languageCode,
                    selected = state.selectedContactId == contact.id,
                    accent = Aqua,
                    connected = contact.connected,
                    timestamp = last?.sentAtMs,
                    unread = unread,
                    delivery = last?.takeIf { it.direction == MessageDirection.SENT }?.state,
                    onClick = { selectContact(contact) },
                )
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Aqua.copy(alpha = .08f)), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Language-aware delivery", color = Aqua, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    Text("You choose the receiver output language inside each chat. The contact's profile language is shown only as a suggestion; it never overrides your selection. Translated text is stored and spoken at the receiver.", color = Mist, fontSize = 10.sp, lineHeight = 15.sp)
                }
            }
        }
    }
}

@Composable
private fun ContactCard(
    name: String,
    detail: String,
    language: String,
    selected: Boolean,
    accent: Color,
    connected: Boolean = true,
    timestamp: Long? = null,
    unread: Int = 0,
    delivery: DeliveryState? = null,
    onClick: () -> Unit,
) {
    Card(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick)
            .border(1.dp, if (selected) accent.copy(alpha = .7f) else PanelLifted, RoundedCornerShape(14.dp)),
        colors = CardDefaults.cardColors(containerColor = Panel),
        elevation = CardDefaults.cardElevation(if (selected) 4.dp else 2.dp),
        shape = RoundedCornerShape(14.dp),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(38.dp).clip(CircleShape).background(accent.copy(alpha = .14f)), contentAlignment = Alignment.Center) {
                Text(name.take(1).uppercase(), color = accent, fontWeight = FontWeight.Black)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = Mist, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(detail, color = Muted, fontSize = 9.sp, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(timestamp?.let(::formatChatTime) ?: language.uppercase(), color = if (unread > 0) Aqua else Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.height(3.dp))
                when {
                    unread > 0 -> Box(Modifier.size(20.dp).clip(CircleShape).background(Aqua), contentAlignment = Alignment.Center) {
                        Text(unread.coerceAtMost(99).toString(), color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                    delivery != null -> Text(when (delivery) {
                        DeliveryState.READ -> "✓✓ READ"
                        DeliveryState.ACKNOWLEDGED -> "✓✓ DELIVERED"
                        DeliveryState.SENT -> "✓ SENT"
                        DeliveryState.QUEUED -> "○ QUEUED"
                        else -> delivery.name
                    }, color = if (delivery == DeliveryState.READ) Aqua else Muted, fontSize = 7.sp)
                    else -> Text(if (connected) "ONLINE" else "OFFLINE", color = if (connected) Aqua else Muted, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}

@Composable
private fun LinkScreen(
    state: AppUiState,
    modifier: Modifier,
    onSelectTransport: (LinkKind) -> Unit,
    onSearch: () -> Unit,
    onHostRelay: () -> Unit,
    onEmergencySearch: () -> Unit,
    onRescueStation: () -> Unit,
    onConnect: (DirectPeer) -> Unit,
    onBluetoothScan: () -> Unit,
    onBluetoothHost: () -> Unit,
    onBluetoothConnect: (DirectPeer) -> Unit,
    onTestLink: () -> Unit,
    onOpenContacts: () -> Unit,
    onDisconnect: () -> Unit,
    requestPermissions: () -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        TransportSelector(state.linkKind, onSelectTransport)
        Spacer(Modifier.height(12.dp))
        if (state.appHandshakeComplete) {
            ConnectedLinkDashboard(state, Modifier.weight(1f), onTestLink, onOpenContacts, onDisconnect)
        } else if (state.linkKind == LinkKind.BLUETOOTH) {
            BluetoothSetupDashboard(
                state, Modifier.weight(1f), onBluetoothScan, onBluetoothHost,
                onBluetoothConnect, requestPermissions,
            )
        } else {
            ConnectionSetupDashboard(
                state, Modifier.weight(1f), onSearch, onHostRelay,
                onEmergencySearch, onRescueStation, onConnect, requestPermissions,
            )
        }
    }
}

@Composable
private fun TransportSelector(selected: LinkKind, onSelect: (LinkKind) -> Unit) {
    Column(Modifier.padding(horizontal = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Offline connection", color = Mist, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            Text("v${BuildConfig.VERSION_NAME}", color = Aqua, fontSize = 9.sp, fontWeight = FontWeight.Bold)
        }
        Text("Choose one radio path. Your chats stay in the same inbox.", color = Muted, fontSize = 11.sp)
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
            FilterChip(
                selected = selected == LinkKind.WIFI_DIRECT,
                onClick = { onSelect(LinkKind.WIFI_DIRECT) },
                label = { Text("Wi‑Fi Direct") },
                modifier = Modifier.weight(1f),
            )
            FilterChip(
                selected = selected == LinkKind.BLUETOOTH,
                onClick = { onSelect(LinkKind.BLUETOOTH) },
                label = { Text("Bluetooth") },
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun BluetoothSetupDashboard(
    state: AppUiState,
    modifier: Modifier,
    onScan: () -> Unit,
    onHost: () -> Unit,
    onConnect: (DirectPeer) -> Unit,
    requestPermissions: () -> Unit,
) {
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
    ) {
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Panel),
                border = androidx.compose.foundation.BorderStroke(1.dp, Aqua.copy(alpha = .35f)),
                shape = RoundedCornerShape(18.dp),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Bluetooth phone-to-phone", color = Mist, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("No Wi‑Fi and no internet. Assign the two roles below once.", color = Muted, fontSize = 10.sp)
                    Spacer(Modifier.height(14.dp))
                    LinkStage("1", "Bluetooth radio socket", state.wifiGroupFormed, "Not connected", "Connected")
                    Spacer(Modifier.height(8.dp))
                    LinkStage("2", "Encrypted iTantra handshake", state.appHandshakeComplete, "Waiting for app", "Verified")
                    Spacer(Modifier.height(10.dp))
                    Text(state.linkDetail, color = if (state.linkStatus == LinkStatus.UNSUPPORTED) Alert else Muted, fontSize = 10.sp)
                }
            }
        }
        if (!state.hasBluetoothPermission) item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.padding(15.dp)) {
                    Text("Nearby devices permission needed", color = Mist, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(9.dp))
                    Button(onClick = requestPermissions, modifier = Modifier.fillMaxWidth()) { Text("ENABLE BLUETOOTH ACCESS") }
                }
            }
        } else {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Aqua.copy(alpha = .07f)), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("PHONE B · RECEIVE", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Black)
                        Text("Make this phone visible and wait", color = Mist, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Android will ask for visibility for five minutes.", color = Muted, fontSize = 9.sp)
                        Spacer(Modifier.height(11.dp))
                        Button(
                            onClick = onHost,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Aqua, contentColor = DeepSpace),
                        ) { Text("WAIT FOR PHONE A", fontWeight = FontWeight.Bold) }
                    }
                }
            }
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Saffron.copy(alpha = .07f)), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("PHONE A · CONNECT", color = Saffron, fontSize = 10.sp, fontWeight = FontWeight.Black)
                        Text("Find Phone B", color = Mist, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("First tap Wait on Phone B, then scan here.", color = Muted, fontSize = 9.sp)
                        Spacer(Modifier.height(11.dp))
                        Button(onClick = onScan, modifier = Modifier.fillMaxWidth().height(48.dp)) {
                            Text(if (state.linkStatus == LinkStatus.SEARCHING) "SCANNING…" else "SCAN FOR PHONE B", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        if (state.peers.isNotEmpty()) {
            item {
                Text("Phones found", color = Mist, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Paired phones are included so reconnection is faster.", color = Muted, fontSize = 9.sp)
            }
            items(state.peers, key = { it.address }) { peer -> BluetoothPeerCard(peer, onConnect) }
        }
        item { SetupNotice("Both phones need iTantra", "Bluetooth pairing alone cannot exchange iTantra messages. Keep this app open on Phone A and Phone B.", Aqua) }
    }
}

@Composable
private fun BluetoothPeerCard(peer: DirectPeer, onConnect: (DirectPeer) -> Unit) {
    val paired = peer.state == DirectPeerState.CONNECTED
    Card(
        modifier = Modifier.fillMaxWidth().clickable { onConnect(peer) },
        colors = CardDefaults.cardColors(containerColor = Panel),
        border = androidx.compose.foundation.BorderStroke(1.dp, Aqua.copy(alpha = .3f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (paired) Aqua else Saffron))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(peer.name, color = Mist, fontWeight = FontWeight.SemiBold)
                Text(if (paired) "Previously paired" else "New nearby phone", color = Muted, fontSize = 9.sp)
            }
            Text("CONNECT", color = Aqua, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ConnectionSetupDashboard(
    state: AppUiState,
    modifier: Modifier,
    onSearch: () -> Unit,
    onHostRelay: () -> Unit,
    onEmergencySearch: () -> Unit,
    onRescueStation: () -> Unit,
    onConnect: (DirectPeer) -> Unit,
    requestPermissions: () -> Unit,
) {
    var showConnectionHelp by remember { mutableStateOf(false) }
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
    ) {
        item {
            Text("Disaster connection", color = Mist, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text("Choose your real-world role. iTantra handles the radio role automatically.", color = Muted, fontSize = 12.sp)
        }
        item { ConnectionProgressPanel(state) }
        when {
            state.linkStatus == LinkStatus.UNSUPPORTED -> item {
                SetupNotice("Physical phone required", "Android emulators cannot discover Wi‑Fi Direct devices.", Alert)
            }
            !state.hasNearbyPermission -> item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Permission required", color = Mist, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(5.dp))
                        Text("Nearby-device access lets iTantra discover phones without internet.", color = Muted, fontSize = 10.sp)
                        Spacer(Modifier.height(12.dp))
                        Button(onClick = requestPermissions, modifier = Modifier.fillMaxWidth()) { Text("ENABLE ACCESS") }
                    }
                }
            }
            else -> {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Alert.copy(alpha = .09f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Alert.copy(alpha = .38f)),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("I AM IN DANGER", color = Alert, fontSize = 10.sp, fontWeight = FontWeight.Black)
                            Text("Send SOS to the nearest rescue link", color = Mist, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "The emergency message is saved first, then transmitted automatically when a rescue station is reached.",
                                color = Muted, fontSize = 10.sp, lineHeight = 15.sp,
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = onEmergencySearch,
                                modifier = Modifier.fillMaxWidth().height(54.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Alert, contentColor = Color.White),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(
                                    if (state.disasterRole == DisasterRole.NEED_RESCUE && state.linkStatus == LinkStatus.SEARCHING) "SOS SEARCH ACTIVE…" else "I NEED RESCUE",
                                    fontWeight = FontWeight.Black,
                                )
                            }
                        }
                    }
                }
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Aqua.copy(alpha = .08f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Aqua.copy(alpha = .32f)),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("RESCUE TEAM / SAFE RELAY", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Black)
                            Text("Keep a receiving station available", color = Mist, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text(
                                "Nearby SOS phones select this station automatically. Keep iTantra open and the phone powered.",
                                color = Muted, fontSize = 10.sp, lineHeight = 15.sp,
                            )
                            Spacer(Modifier.height(12.dp))
                            Button(
                                onClick = onRescueStation,
                                modifier = Modifier.fillMaxWidth().height(50.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = Aqua, contentColor = DeepSpace),
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(
                                    if (state.disasterRole == DisasterRole.RESCUE_STATION) "RESCUE STATION ACTIVE" else "START RESCUE STATION",
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                        }
                    }
                }
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Panel),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Saffron.copy(alpha = .32f)),
                        shape = RoundedCornerShape(18.dp),
                    ) {
                        Column(Modifier.padding(16.dp)) {
                            Text("Standard nearby connection", color = Mist, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Spacer(Modifier.height(5.dp))
                            Text(
                                "Use this only for normal phone-to-phone chat. Disaster mode above assigns the radio roles automatically.",
                                color = Muted,
                                fontSize = 10.sp,
                                lineHeight = 15.sp,
                            )
                            Spacer(Modifier.height(13.dp))
                            Button(
                                onClick = onSearch,
                                modifier = Modifier.fillMaxWidth().height(52.dp),
                                enabled = state.linkStatus != LinkStatus.SEARCHING,
                                shape = RoundedCornerShape(14.dp),
                            ) {
                                Text(if (state.linkStatus == LinkStatus.SEARCHING) "SEARCHING…" else "START CONNECTION", fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }
                item {
                    TextButton(onClick = { showConnectionHelp = !showConnectionHelp }, modifier = Modifier.fillMaxWidth()) {
                        Text(if (showConnectionHelp) "HIDE CONNECTION HELP" else "REQUEST NOT APPEARING?", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    }
                }
                if (showConnectionHelp) item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = Aqua.copy(alpha = .07f)),
                        border = androidx.compose.foundation.BorderStroke(1.dp, Aqua.copy(alpha = .25f)),
                        shape = RoundedCornerShape(16.dp),
                    ) {
                        Column(Modifier.padding(15.dp)) {
                            Text("Compatibility mode", color = Mist, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Only if normal connection fails: tap the button below on the newer Narzo. Then tap Start Connection on the Sony and select the Narzo.",
                                color = Muted,
                                fontSize = 9.sp,
                                lineHeight = 14.sp,
                            )
                            Spacer(Modifier.height(11.dp))
                            Button(
                                onClick = onHostRelay,
                                modifier = Modifier.fillMaxWidth(),
                                colors = ButtonDefaults.buttonColors(containerColor = Aqua, contentColor = DeepSpace),
                            ) { Text("MAKE THIS PHONE THE HOST", fontSize = 10.sp, fontWeight = FontWeight.Bold) }
                        }
                    }
                }
            }
        }
        if (state.peers.isNotEmpty()) {
            item {
                Text("Select your other phone", color = Mist, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Only devices found in the current scan are shown; old addresses are discarded.", color = Muted, fontSize = 9.sp)
            }
            items(state.peers, key = { it.address }) { peer -> NearbyPeerCard(state, peer, onConnect) }
        } else if (state.linkStatus == LinkStatus.SEARCHING) {
            item { SetupNotice("Searching nearby", "Keep iTantra open on both phones. The host may take several seconds to appear.", Saffron) }
        }
        item {
            SetupNotice(
                "Two checks before messaging",
                "1. Android Wi‑Fi Direct must show PAIRED.  2. iTantra handshake must show VERIFIED.",
                Aqua,
            )
        }
    }
}

@Composable
private fun ConnectedLinkDashboard(
    state: AppUiState,
    modifier: Modifier,
    onTestLink: () -> Unit,
    onOpenContacts: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val isBluetooth = state.linkKind == LinkKind.BLUETOOTH
    LazyColumn(
        modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 18.dp),
    ) {
        item {
            Text("Connection", color = Mist, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
            Text("Your private ${if (isBluetooth) "Bluetooth" else "Wi‑Fi Direct"} session is ready.", color = Muted, fontSize = 12.sp)
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = Aqua.copy(alpha = .09f)),
                border = androidx.compose.foundation.BorderStroke(1.dp, Aqua.copy(alpha = .55f)),
                elevation = CardDefaults.cardElevation(4.dp),
                shape = RoundedCornerShape(20.dp),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).clip(CircleShape).background(Aqua), contentAlignment = Alignment.Center) {
                            Text("✓", color = DeepSpace, fontSize = 21.sp, fontWeight = FontWeight.Black)
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("ITANTRA LINK ACTIVE", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = .8.sp)
                            Text(state.peerName, color = Mist, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        Text("NO INTERNET NEEDED", color = Aqua, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                    Spacer(Modifier.height(16.dp))
                    ConnectionFact(if (isBluetooth) "Bluetooth RFCOMM" else "Wi‑Fi Direct", "PAIRED", true)
                    Spacer(Modifier.height(8.dp))
                    ConnectionFact("iTantra handshake", "VERIFIED", true)
                    Spacer(Modifier.height(8.dp))
                    ConnectionFact(
                        "This phone",
                        if (isBluetooth) {
                            if (state.isRelayOwner) "RECEIVER · WAIT ROLE" else "CONNECTOR · SCAN ROLE"
                        } else if (state.isRelayOwner) "RELAY OWNER · ${state.connectedPeers} PEER${if (state.connectedPeers == 1) "" else "S"}" else "RELAY CLIENT",
                        true,
                    )
                }
            }
        }
        item {
            Button(
                onClick = onOpenContacts,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
            ) { Text("OPEN CONTACTS & MESSAGE", fontWeight = FontWeight.Bold) }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("Connection health", color = Mist, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(5.dp))
                    Text("Send a silent round-trip packet before an important message.", color = Muted, fontSize = 10.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onTestLink,
                        enabled = !state.linkTestRunning,
                        modifier = Modifier.fillMaxWidth(),
                        colors = ButtonDefaults.buttonColors(containerColor = Aqua, contentColor = DeepSpace),
                    ) { Text(if (state.linkTestRunning) "TESTING…" else "TEST CONNECTION", fontWeight = FontWeight.Bold) }
                    state.linkTestResult?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = if (it.startsWith("Verified")) Aqua else Saffron, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (state.contacts.isNotEmpty()) {
            item {
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(18.dp)) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Active participants", color = Mist, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(10.dp))
                        state.contacts.take(4).forEachIndexed { index, contact ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(Aqua))
                                Spacer(Modifier.width(9.dp))
                                Text(contact.name, color = Mist, fontSize = 11.sp, modifier = Modifier.weight(1f))
                                Text(contact.languageCode.uppercase(), color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                            }
                            if (index != state.contacts.take(4).lastIndex) Spacer(Modifier.height(9.dp))
                        }
                    }
                }
            }
        }
        item {
            TextButton(onClick = onDisconnect, modifier = Modifier.fillMaxWidth()) {
                Text("DISCONNECT SESSION", color = Alert, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun NearbyPeerCard(state: AppUiState, peer: DirectPeer, onConnect: (DirectPeer) -> Unit) {
    val selected = state.activePeerAddress == peer.address
    val wifiPaired = peer.state == DirectPeerState.CONNECTED
    val connecting = peer.state == DirectPeerState.CONNECTING || selected || wifiPaired
    val enabled = !connecting && peer.state !in setOf(DirectPeerState.UNAVAILABLE, DirectPeerState.FAILED)
    val accent = if (connecting) Saffron else if (enabled) Aqua else Muted
    Card(
        modifier = Modifier.fillMaxWidth().clickable(enabled = enabled) { onConnect(peer) },
        colors = CardDefaults.cardColors(containerColor = Panel),
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = .35f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(peer.name, color = Mist, fontWeight = FontWeight.SemiBold)
                Text("Device address …${peer.address.takeLast(5)}", color = Muted, fontSize = 9.sp)
            }
            Text(if (wifiPaired) "PAIRED" else if (connecting) "CONNECTING…" else "CONNECT", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun SetupNotice(title: String, detail: String, accent: Color) {
    Card(
        colors = CardDefaults.cardColors(containerColor = accent.copy(alpha = .07f)),
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = .22f)),
        shape = RoundedCornerShape(16.dp),
    ) {
        Column(Modifier.padding(15.dp)) {
            Text(title, color = Mist, fontWeight = FontWeight.Bold, fontSize = 11.sp)
            Spacer(Modifier.height(4.dp))
            Text(detail, color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
        }
    }
}

@Composable
private fun ConnectionFact(label: String, value: String, complete: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(if (complete) Aqua else Muted))
        Spacer(Modifier.width(9.dp))
        Text(label, color = Mist, fontSize = 10.sp, modifier = Modifier.weight(1f))
        Text(value, color = if (complete) Aqua else Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun ConnectionProgressPanel(state: AppUiState) {
    val working = state.linkStatus == LinkStatus.SEARCHING
    val accent = when {
        working -> Saffron
        state.linkStatus == LinkStatus.UNSUPPORTED -> Alert
        else -> Muted
    }
    val title = when {
        working -> "CONNECTING"
        state.linkStatus == LinkStatus.UNSUPPORTED -> "NOT SUPPORTED"
        else -> "NOT CONNECTED"
    }
    val action = when {
        working -> "PLEASE WAIT"
        state.linkStatus == LinkStatus.UNSUPPORTED -> "USE A REAL PHONE"
        else -> "DISCOVER A PHONE"
    }
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = Panel),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp),
        border = androidx.compose.foundation.BorderStroke(1.dp, accent.copy(alpha = .55f)),
        shape = RoundedCornerShape(18.dp),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(11.dp).clip(CircleShape).background(accent))
                Spacer(Modifier.width(10.dp))
                Text(title, color = accent, fontSize = 11.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                Spacer(Modifier.weight(1f))
                Text(action, color = accent, fontSize = 8.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.height(12.dp))
            Text(state.peerName, color = Mist, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            Spacer(Modifier.height(3.dp))
            Text(state.linkDetail, color = Muted, fontSize = 10.sp, lineHeight = 15.sp)
            Spacer(Modifier.height(14.dp))
            LinkStage(
                number = "1",
                title = "Android Wi‑Fi Direct",
                complete = state.wifiGroupFormed,
                waitingText = "Not paired",
                completeText = "Paired",
            )
            Spacer(Modifier.height(8.dp))
            LinkStage(
                number = "2",
                title = "iTantra app handshake",
                complete = state.appHandshakeComplete,
                waitingText = if (state.wifiGroupFormed) "Waiting for other app" else "Waiting for Wi‑Fi",
                completeText = "Verified",
            )
        }
    }
}

@Composable
private fun LinkStage(
    number: String,
    title: String,
    complete: Boolean,
    waitingText: String,
    completeText: String,
) {
    val color = if (complete) Aqua else Muted
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier.size(22.dp).clip(CircleShape).background(color.copy(alpha = .14f)),
            contentAlignment = Alignment.Center,
        ) { Text(if (complete) "✓" else number, color = color, fontSize = 10.sp, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(9.dp))
        Text(title, color = Mist, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text(if (complete) completeText.uppercase() else waitingText.uppercase(), color = color, fontSize = 8.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
private fun MetricsScreen(state: AppUiState, modifier: Modifier, onTestVoices: () -> Unit) {
    val metrics = state.metrics
    val healthAccent = Color(0xFFD9B477)
    val healthSilver = Color(0xFFE8E5DF)
    val healthInk = Color(0xFFF7F5F1)
    val healthMuted = Color(0xFFB8B5B0)
    val healthBackground = Color(0xFF17191C)
    val healthCard = Color(0xC42A2D31)
    val speechReady = state.asrStatus == AsrStatus.READY
    val coreReadyCount = listOf(true, true, speechReady, state.ttsReady).count { it }
    val overallProgress = coreReadyCount / 4f
    val linkSummary = when {
        state.appHandshakeComplete -> "Connected and verified"
        state.wifiGroupFormed -> "Phone paired · verifying iTantra"
        state.linkStatus == LinkStatus.SEARCHING -> "Searching for a nearby phone"
        else -> "Ready when you start a link"
    }
    LazyColumn(
        modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(healthBackground, Color(0xFF242529), Color(0xFF111316)))
        ).padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 22.dp),
    ) {
        item {
            Text("System health", color = healthInk, fontSize = 24.sp, fontWeight = FontWeight.Black)
            Text("A simple view of what is ready and what needs attention.", color = healthMuted, fontSize = 12.sp)
        }
        item {
            Card(
                colors = CardDefaults.cardColors(containerColor = healthCard),
                elevation = CardDefaults.cardElevation(defaultElevation = 7.dp),
                shape = RoundedCornerShape(26.dp),
            ) {
                Row(Modifier.fillMaxWidth().padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val stroke = 12.dp.toPx()
                            drawCircle(
                                color = Color.White.copy(alpha = .12f),
                                radius = size.minDimension / 2f - stroke,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                            )
                            drawArc(
                                brush = Brush.sweepGradient(listOf(healthSilver, healthAccent, healthSilver)),
                                startAngle = -90f,
                                sweepAngle = 360f * overallProgress,
                                useCenter = false,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${(overallProgress * 100).toInt()}%", color = healthAccent, fontSize = 23.sp, fontWeight = FontWeight.Black)
                            Text("READY", color = healthMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        }
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (overallProgress == 1f) "Core systems ready" else "Almost ready", color = healthInk, fontSize = 18.sp, fontWeight = FontWeight.Black)
                        Spacer(Modifier.height(5.dp))
                        Text(linkSummary, color = healthAccent, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(7.dp))
                        Text(
                            "Connection, rescue messaging, speech and voice playback are checked locally. Internet is not required.",
                            color = healthMuted,
                            fontSize = 10.sp,
                            lineHeight = 15.sp,
                        )
                    }
                }
            }
        }
        item {
            Text("MESSAGING", color = healthAccent, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("MESSAGE SIZE", if (metrics.lastPacketBytes == 0) "Not sent" else "${metrics.lastPacketBytes} B", "Data used by the latest message", healthAccent, Modifier.weight(1f))
                MetricCard("LINK DELAY", if (metrics.lastLatencyMs == 0L) "Not tested" else "${metrics.lastLatencyMs} ms", "Lower means a faster response", healthSilver, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("DELIVERED", metrics.messagesDelivered.toString(), "Messages confirmed by a phone", healthSilver, Modifier.weight(1f))
                MetricCard("SUCCESS RATE", if (metrics.messagesDelivered == 0) "No data" else "${metrics.deliveryRate}%", "How reliably messages arrived", healthAccent, Modifier.weight(1f))
            }
        }
        item {
            Text("VOICE", color = healthAccent, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("SPEECH TO TEXT", if (state.lastRecognitionMs == 0L) "Not used" else "${state.lastRecognitionMs} ms", "Time to understand your speech", healthSilver, Modifier.weight(1f))
                MetricCard("VOICE MODEL", if (speechReady) "Ready" else "Preparing", if (state.modelLoadMs == 0L) state.asrDetail else "Loaded in ${state.modelLoadMs} ms", healthAccent, Modifier.weight(1f))
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                MetricCard("VOICE OUTPUT", if (state.lastTtsSynthesisMs == 0L) "Not used" else "${state.lastTtsSynthesisMs} ms", "Time to create spoken audio", healthAccent, Modifier.weight(1f))
                MetricCard("PLAYBACK SPEED", if (state.lastTtsRtf == 0f) "Not tested" else String.format("%.2fx", state.lastTtsRtf), "Below 1.0 is faster than real time", healthSilver, Modifier.weight(1f))
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = healthCard), elevation = CardDefaults.cardElevation(defaultElevation = 6.dp), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text("Ready to use", color = healthInk, fontSize = 17.sp, fontWeight = FontWeight.Black)
                    Text("Full bars are ready. Shorter bars are still preparing.", color = healthMuted, fontSize = 10.sp)
                    Spacer(Modifier.height(14.dp))
                    ReadinessRow("Offline connection engine", 1f, healthAccent)
                    ReadinessRow("Emergency rescue messages", 1f, healthAccent)
                    ReadinessRow("Wi‑Fi Direct phone link", if (state.wifiGroupFormed) 1f else .58f, if (state.wifiGroupFormed) healthAccent else healthSilver)
                    ReadinessRow("Offline speech recognition", if (speechReady) 1f else .58f, if (speechReady) healthAccent else healthSilver)
                    ReadinessRow("Offline voice playback", if (state.ttsReady) 1f else .42f, if (state.ttsReady) healthAccent else healthSilver)
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = healthCard), shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text("Test all offline voices", color = healthAccent, fontSize = 16.sp, fontWeight = FontWeight.Black)
                    Spacer(Modifier.height(5.dp))
                    Text("Play one short safety sentence in all 10 languages. This works without internet or Android's voice service.", color = healthMuted, fontSize = 11.sp, lineHeight = 16.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onTestVoices,
                        enabled = state.ttsReady,
                        modifier = Modifier.fillMaxWidth().height(50.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = healthAccent, contentColor = Color(0xFF18191C)),
                        shape = RoundedCornerShape(15.dp),
                    ) {
                        Text(if (state.ttsReady) "PLAY ALL 10 OFFLINE VOICES" else "PREPARING VOICE DATA", fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = Color.White.copy(alpha = .08f)), shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(18.dp)) {
                    Text("How to check two phones", color = healthInk, fontSize = 15.sp, fontWeight = FontWeight.Black)
                    Text("1. Connect both phones in Link.  2. Send one message.  3. Return here to see delivery, message size and delay.", color = healthMuted, fontSize = 11.sp, lineHeight = 17.sp)
                }
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, caption: String, color: Color, modifier: Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Color(0xC42A2D31)), elevation = CardDefaults.cardElevation(defaultElevation = 5.dp), shape = RoundedCornerShape(20.dp)) {
        Column(Modifier.padding(15.dp)) {
            Text(label, color = Color(0xFFB8B5B0), fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
            Spacer(Modifier.height(4.dp))
            Text(value, color = color, fontSize = 19.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(3.dp))
            Text(caption, color = Color(0xFFB8B5B0), fontSize = 9.sp, lineHeight = 13.sp)
        }
    }
}

@Composable
private fun ReadinessRow(label: String, progress: Float, color: Color) {
    Column(Modifier.padding(vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, color = Color(0xFFF7F5F1), fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(if (progress == 1f) "READY" else "PREPARING", color = color, fontSize = 8.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.height(5.dp))
        Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(Color(0xFF46484C))) {
            Box(Modifier.fillMaxWidth(progress).height(7.dp).clip(CircleShape).background(color))
        }
    }
}

@Composable
private fun BottomNavigation(selected: AppScreen, onSelected: (AppScreen) -> Unit) {
    Surface(color = Color(0xE617191C), shadowElevation = 14.dp) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xE61D1F22)).navigationBarsPadding()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            NavItem("Chats", selected == AppScreen.CONTACTS, Modifier.weight(1f)) { onSelected(AppScreen.CONTACTS) }
            NavItem("Link", selected == AppScreen.LINK, Modifier.weight(1f)) { onSelected(AppScreen.LINK) }
            NavItem("Health", selected == AppScreen.METRICS, Modifier.weight(1f)) { onSelected(AppScreen.METRICS) }
        }
    }
}

@Composable
private fun NavItem(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val tint by animateColorAsState(if (selected) Saffron else Muted, label = "navTint")
    val background by animateColorAsState(if (selected) Saffron.copy(alpha = .13f) else Color.Transparent, label = "navBackground")
    Column(
        modifier.clip(RoundedCornerShape(15.dp)).background(background).clickable(onClick = onClick)
            .semantics { role = Role.Tab; contentDescription = "$label tab" }
            .padding(horizontal = 8.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NavGlyph(label, tint)
        Spacer(Modifier.height(3.dp))
        Text(label, color = tint, fontSize = 9.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}

@Composable
private fun NavGlyph(label: String, tint: Color) {
    Canvas(Modifier.size(20.dp)) {
        val stroke = 1.8.dp.toPx()
        when (label) {
            "Radio" -> {
                drawCircle(tint, radius = size.minDimension * .16f)
                drawArc(tint, -55f, 110f, false, topLeft = androidx.compose.ui.geometry.Offset(size.width * .20f, size.height * .20f), size = androidx.compose.ui.geometry.Size(size.width * .60f, size.height * .60f), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round))
                drawArc(tint, -55f, 110f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round))
            }
            "Chats" -> {
                drawRoundRect(tint, size = androidx.compose.ui.geometry.Size(size.width, size.height * .75f), cornerRadius = androidx.compose.ui.geometry.CornerRadius(5.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                drawLine(tint, androidx.compose.ui.geometry.Offset(size.width * .25f, size.height * .75f), androidx.compose.ui.geometry.Offset(size.width * .18f, size.height), stroke, StrokeCap.Round)
            }
            "Link" -> {
                drawCircle(tint, size.width * .19f, androidx.compose.ui.geometry.Offset(size.width * .28f, size.height * .5f), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                drawCircle(tint, size.width * .19f, androidx.compose.ui.geometry.Offset(size.width * .72f, size.height * .5f), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                drawLine(tint, androidx.compose.ui.geometry.Offset(size.width * .43f, size.height * .5f), androidx.compose.ui.geometry.Offset(size.width * .57f, size.height * .5f), stroke, StrokeCap.Round)
            }
            else -> {
                drawLine(tint, androidx.compose.ui.geometry.Offset(0f, size.height * .55f), androidx.compose.ui.geometry.Offset(size.width * .22f, size.height * .55f), stroke, StrokeCap.Round)
                drawLine(tint, androidx.compose.ui.geometry.Offset(size.width * .22f, size.height * .55f), androidx.compose.ui.geometry.Offset(size.width * .36f, size.height * .25f), stroke, StrokeCap.Round)
                drawLine(tint, androidx.compose.ui.geometry.Offset(size.width * .36f, size.height * .25f), androidx.compose.ui.geometry.Offset(size.width * .55f, size.height * .78f), stroke, StrokeCap.Round)
                drawLine(tint, androidx.compose.ui.geometry.Offset(size.width * .55f, size.height * .78f), androidx.compose.ui.geometry.Offset(size.width * .72f, size.height * .44f), stroke, StrokeCap.Round)
                drawLine(tint, androidx.compose.ui.geometry.Offset(size.width * .72f, size.height * .44f), androidx.compose.ui.geometry.Offset(size.width, size.height * .44f), stroke, StrokeCap.Round)
            }
        }
    }
}

private fun formatChatTime(timestamp: Long): String {
    val sameDay = SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date(timestamp)) ==
        SimpleDateFormat("yyyyMMdd", Locale.getDefault()).format(Date())
    return SimpleDateFormat(if (sameDay) "h:mm a" else "dd MMM", Locale.getDefault()).format(Date(timestamp))
}

@Composable
private fun ProfileDialog(
    currentName: String,
    currentLanguage: LanguageOption,
    onDismiss: () -> Unit,
    onSave: (String, LanguageOption) -> Unit,
) {
    var name by remember(currentName) { mutableStateOf(currentName) }
    var listeningLanguage by remember(currentLanguage) { mutableStateOf(currentLanguage) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Your iTantra identity") },
        text = {
            Column {
                Text("This name is exchanged locally with nearby contacts. No account or internet is required.", color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Display name") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(12.dp))
                Text("I want to hear messages in", color = Mist, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                LazyColumn(Modifier.fillMaxWidth().height(190.dp)) {
                    items(OfflineVoiceLanguages) { language ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(9.dp))
                                .clickable { listeningLanguage = language }
                                .background(if (listeningLanguage.code == language.code) Aqua.copy(alpha = .12f) else Color.Transparent)
                                .padding(horizontal = 10.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(language.nativeName, color = Mist, modifier = Modifier.weight(1f))
                            Text(language.englishName.uppercase(), color = if (listeningLanguage.code == language.code) Aqua else Muted, fontSize = 8.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name, listeningLanguage) }) { Text("SAVE") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL") } },
    )
}

@Composable
private fun LanguageDialog(title: String, selected: LanguageOption, onDismiss: () -> Unit, onSelect: (LanguageOption) -> Unit) {
    val compact = LocalConfiguration.current.screenHeightDp < 700
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column {
                Text(
                    "Six offline voice languages are installed. No internet is needed for speech input or playback.",
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(if (compact) 330.dp else 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(OfflineVoiceLanguages) { language ->
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (language == selected) Saffron.copy(alpha = .16f) else Color.Transparent)
                                .clickable { onSelect(language) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(language.nativeName, color = Mist, fontWeight = FontWeight.SemiBold)
                                if (language.nativeName != language.englishName) Text(language.englishName, color = Muted, fontSize = 10.sp)
                            }
                            Text(
                                if (language.code in setOf("en", "hi")) "FAST OFFLINE" else "OFFLINE AI",
                                color = Aqua,
                                fontSize = 8.sp,
                                fontWeight = FontWeight.Bold,
                                letterSpacing = .6.sp,
                                modifier = Modifier.clip(CircleShape)
                                    .background(Aqua.copy(alpha = .10f))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun EmergencyDialog(onDismiss: () -> Unit, onSend: (org.itantra.app.model.EmergencyPreset) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Priority alert", color = Alert) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Sends immediately with highest transport priority.", color = Muted, fontSize = 12.sp)
                EmergencyPresets.forEach { preset ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { onSend(preset) },
                        colors = CardDefaults.cardColors(containerColor = Alert.copy(alpha = .12f)),
                    ) {
                        Column(Modifier.padding(12.dp)) {
                            Text("${preset.code.toString().padStart(2, '0')}  ${preset.title}", color = Alert, fontWeight = FontWeight.Bold)
                            Text(preset.text, color = Mist, fontSize = 11.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
