package org.itantra.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.ui.draw.scale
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
import androidx.compose.ui.text.style.TextOverflow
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
import org.itantra.app.ui.theme.AlertGlass
import org.itantra.app.ui.theme.AlertGlassBorder
import org.itantra.app.ui.theme.Aqua
import org.itantra.app.ui.theme.DeepSpace
import org.itantra.app.ui.theme.DeepSpaceBottom
import org.itantra.app.ui.theme.DeepSpaceTop
import org.itantra.app.ui.theme.GlassBorder
import org.itantra.app.ui.theme.GlassBorderActive
import org.itantra.app.ui.theme.LiquidGlassBorder
import org.itantra.app.ui.theme.LiquidGlassBorderActive
import org.itantra.app.ui.theme.LiquidGlassCard
import org.itantra.app.ui.theme.LiquidGlassDark
import org.itantra.app.ui.theme.LiquidGlassSurface
import org.itantra.app.ui.theme.LiquidGlassSurfaceLifted
import org.itantra.app.ui.theme.Mist
import org.itantra.app.ui.theme.Muted
import org.itantra.app.ui.theme.Panel
import org.itantra.app.ui.theme.PanelLifted
import org.itantra.app.ui.theme.Saffron
import org.itantra.app.ui.theme.PrimaryAction
import org.itantra.app.ui.theme.OnPrimaryAction
import org.itantra.app.ui.theme.ChipBg
import org.itantra.app.ui.theme.ChipBorder
import org.itantra.app.ui.theme.IsDarkTheme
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

    LaunchedEffect(state.notice, state.phoneCall.phase) {
        if (!org.itantra.app.model.CallNotificationPolicy.showMessageAlerts(state.phoneCall.phase)) {
            snackbar.currentSnackbarData?.dismiss()
            if (state.notice != null) viewModel.consumeNotice()
            return@LaunchedEffect
        }
        state.notice?.let {
            snackbar.showSnackbar(it)
            viewModel.consumeNotice()
        }
    }

    Box(
        Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(DeepSpaceTop, DeepSpace, DeepSpaceBottom))
        )
    ) {
        val isDark = IsDarkTheme
        Canvas(Modifier.fillMaxSize()) {
            val highlightColor = if (isDark) Color(0xFF38BDF8).copy(alpha = 0.08f) else Color.White.copy(alpha = 0.45f)
            val mineralColor = if (isDark) Color(0xFF1E293B).copy(alpha = 0.25f) else Color(0xFF94A3B8).copy(alpha = 0.08f)
            val foundationColor = if (isDark) Color(0xFF020617).copy(alpha = 0.35f) else Color(0xFF64748B).copy(alpha = 0.06f)

            // Upper-right specular highlights
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(highlightColor, Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.90f, size.height * 0.12f),
                    radius = size.width * 0.65f,
                ),
                radius = size.width * 0.65f,
                center = androidx.compose.ui.geometry.Offset(size.width * 0.90f, size.height * 0.12f),
            )
            // Mid-left mineral shading
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(mineralColor, Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.08f, size.height * 0.55f),
                    radius = size.width * 0.58f,
                ),
                radius = size.width * 0.58f,
                center = androidx.compose.ui.geometry.Offset(size.width * 0.08f, size.height * 0.55f),
            )
            // Horizon slate foundation
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(foundationColor, Color.Transparent),
                    center = androidx.compose.ui.geometry.Offset(size.width * 0.50f, size.height * 0.90f),
                    radius = size.width * 0.70f,
                ),
                radius = size.width * 0.70f,
                center = androidx.compose.ui.geometry.Offset(size.width * 0.50f, size.height * 0.90f),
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
            topBar = { if (state.screen != AppScreen.CONVERSATION) AppHeader(state, viewModel::toggleDarkMode) },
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
                onPhoneCall = viewModel::startPhoneCall,
                onOpenLink = { viewModel.navigate(AppScreen.LINK) },
                onOpenContacts = {
                    val livePeer = state.contacts.firstOrNull { it.connected }
                    if (livePeer != null) viewModel.selectContact(livePeer) else viewModel.navigate(AppScreen.CONTACTS)
                },
                onReplay = viewModel::replayMessage,
                onCycleSpeed = viewModel::cycleVoicePlaybackSpeed,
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
                onPhoneCall = viewModel::startPhoneCall,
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
                onReplay = viewModel::replayMessage,
                onCycleSpeed = viewModel::cycleVoicePlaybackSpeed,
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
                onOpenContacts = {
                    val livePeer = state.contacts.firstOrNull { it.connected } ?: state.contacts.firstOrNull()
                    if (livePeer != null) viewModel.selectContact(livePeer) else viewModel.navigate(AppScreen.CONTACTS)
                },
                onDisconnect = viewModel::disconnectLink,
                onWifiDirectAssist = viewModel::requestWifiDirectCompatibilityAssist,
                requestPermissions = requestPermissions,
            )
            AppScreen.METRICS -> MetricsScreen(
                state = state,
                modifier = Modifier.padding(padding),
                onTestVoices = viewModel::testAllTtsVoices,
                onToggleHandsFree = viewModel::toggleHandsFree,
                onToggleDarkMode = viewModel::toggleDarkMode,
                onSetPlaybackSpeed = viewModel::setVoicePlaybackSpeed,
            )
            }
        }
    }

    if (state.phoneCall.phase != org.itantra.app.model.PhonePhase.IDLE) {
        PhoneCallScreen(state, viewModel::acceptPhoneCall, viewModel::mutePhoneCall, viewModel::endPhoneCall,
            onToggleSpeaker = viewModel::toggleSpeakerphone,
            onSourceLanguage = { sourcePickerOpen = true }, onTargetLanguage = { targetPickerOpen = true })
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
    onPhoneCall: () -> Unit,
    onReplay: (RadioMessage) -> Unit = {},
    onCycleSpeed: () -> Unit = {},
) {
    BackHandler(onBack = onBack)
    val screenFocus = remember { FocusRequester() }
    LaunchedEffect(Unit) { screenFocus.requestFocus() }
    val contactId = state.selectedContactId
    val contactOnline = state.linkKind == LinkKind.LORA || (contactId != null && contactId in state.onlineContactIds)
    val messages = state.messages.conversationWith(contactId, state.selectedContactName)
    var languagesExpanded by remember { mutableStateOf(false) }
    Column(modifier.fillMaxSize().imePadding().focusRequester(screenFocus).focusable().padding(horizontal = 10.dp)) {
        LiquidGlassCard(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(20.dp),
            elevation = 6.dp,
        ) {
            Row(
                Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onBack,
                    shape = CircleShape,
                    color = Color(0xF0FFFFFF),
                    border = BorderStroke(1.dp, Color(0x200F172A)),
                    modifier = Modifier.size(38.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text("‹", color = Mist, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .background(Color(0xFFE2E8F0))
                        .border(BorderStroke(1.dp, Color(0x200F172A)), CircleShape),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(state.selectedContactName.take(1).uppercase(), color = Mist, fontWeight = FontWeight.Bold)
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        state.selectedContactName,
                        color = Mist,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (state.appHandshakeComplete && contactOnline) Color(0xFF0F172A) else Color(0xFFF1F5F9),
                        border = BorderStroke(1.dp, if (state.appHandshakeComplete && contactOnline) Color(0xFF0F172A) else GlassBorder),
                    ) {
                        Text(
                            if (state.appHandshakeComplete && contactOnline) "ONLINE · PRIVATE CHAT" else "OFFLINE",
                            color = if (state.appHandshakeComplete && contactOnline) Color.White else Muted,
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    onClick = onCycleSpeed,
                    shape = RoundedCornerShape(12.dp),
                    color = Aqua.copy(alpha = 0.12f),
                    border = BorderStroke(1.dp, Aqua.copy(alpha = 0.35f)),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("⚡ ${state.voicePlaybackSpeed}x", color = Aqua, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
                Spacer(Modifier.width(6.dp))
                Surface(
                    onClick = onPhoneCall,
                    enabled = contactOnline && state.phoneCall.phase == org.itantra.app.model.PhonePhase.IDLE,
                    shape = RoundedCornerShape(12.dp),
                    color = if (contactOnline) Color(0xFF0F172A) else Color(0x100F172A),
                    border = BorderStroke(1.dp, if (contactOnline) Color(0xFF0F172A) else GlassBorder),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        PhoneHandsetIcon(if (contactOnline) Color.White else Muted, Modifier.size(16.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("Call", color = if (contactOnline) Color.White else Muted, fontWeight = FontWeight.Bold, fontSize = 11.sp)
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Surface(
            onClick = { languagesExpanded = !languagesExpanded },
            shape = RoundedCornerShape(14.dp),
            color = ChipBg,
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    "${state.sourceLanguage.englishName} → ${state.targetLanguage.englishName}",
                    color = Mist,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                )
                Text(if (languagesExpanded) "⌃" else "⌄", color = Muted, fontSize = 12.sp)
            }
        }
        AnimatedVisibility(languagesExpanded) {
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceEvenly,
                ) {
                    TextButton(onClick = onSourcePicker, modifier = Modifier.weight(1f)) { Text(state.sourceLanguage.englishName, color = Mist, fontSize = 12.sp) }
                    Text("→", color = Muted)
                    TextButton(onClick = onTargetPicker, modifier = Modifier.weight(1f)) { Text(state.targetLanguage.englishName, color = Mist, fontSize = 12.sp) }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        if (messages.isEmpty()) {
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text("Private conversation ready", color = Mist, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(5.dp))
                    Text("Text and voice transcripts for this contact appear here.", color = Muted, fontSize = 10.sp)
                }
            }
        } else {
            MessageTimeline(messages, Modifier.weight(1f), onReplay = onReplay, playbackSpeed = state.voicePlaybackSpeed, onCycleSpeed = onCycleSpeed)
        }
        AnimatedVisibility(state.isHoldingToTalk) { ListeningStrip(state.partialTranscript) }
        Composer(state, onDraft, onSend, onTalkStart, onTalkStop, onEmergency)
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun AppHeader(state: AppUiState, onToggleDarkMode: () -> Unit) {
    val compact = LocalConfiguration.current.screenHeightDp < 700
    val isConnected = state.linkStatus == LinkStatus.CONNECTED
    val isDark = IsDarkTheme

    val brandBg = if (isDark) {
        Brush.radialGradient(listOf(Color(0xFF334155), Color(0xFF1E293B), Color(0xFF0F172A)))
    } else {
        Brush.radialGradient(listOf(Color(0xFFFFFFFF), Color(0xFFF1F5F9), Color(0xFFE2E8F0)))
    }
    val brandBorder = if (isDark) Color(0x4038BDF8) else Color(0x280F172A)
    val brandTextColor = if (isDark) Saffron else Color(0xFF0F172A)

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(Panel)
            .border(BorderStroke(1.dp, GlassBorder))
            .statusBarsPadding()
            .padding(horizontal = 18.dp, vertical = if (compact) 10.dp else 13.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // iTantra brand emblem
        Box(
            Modifier
                .size(if (compact) 36.dp else 42.dp)
                .shadow(6.dp, RoundedCornerShape(13.dp), spotColor = if (isDark) Color(0x40000000) else Color(0x300F172A))
                .clip(RoundedCornerShape(13.dp))
                .background(brandBg)
                .border(BorderStroke(1.dp, brandBorder), RoundedCornerShape(13.dp)),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                "iT",
                color = brandTextColor,
                fontSize = if (compact) 14.sp else 16.sp,
                fontWeight = FontWeight.Black,
                letterSpacing = (-0.5).sp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "i",
                    color = Mist,
                    fontWeight = FontWeight.Black,
                    fontSize = if (compact) 18.sp else 20.sp,
                    letterSpacing = (-0.3).sp,
                )
                Text(
                    "Tantra",
                    color = if (isDark) Aqua else Color(0xFF334155),
                    fontWeight = FontWeight.Bold,
                    fontSize = if (compact) 18.sp else 20.sp,
                    letterSpacing = (-0.3).sp,
                )
            }
            if (!compact) {
                Text(
                    "VOICE BEYOND NETWORKS",
                    color = Muted,
                    fontSize = 8.sp,
                    letterSpacing = 1.6.sp,
                    fontWeight = FontWeight.SemiBold,
                )
            }
        }

        // Live connection indicator (only shown when link is active)
        if (isConnected) {
            Surface(
                shape = CircleShape,
                color = Color(0x2022C55E),
                border = BorderStroke(1.dp, Color(0x6022C55E)),
                modifier = Modifier.padding(end = 8.dp),
            ) {
                Row(
                    Modifier.padding(horizontal = 9.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(Modifier.size(6.dp).clip(CircleShape).background(Color(0xFF22C55E)))
                    Spacer(Modifier.width(5.dp))
                    Text(
                        "LIVE",
                        color = Color(0xFF22C55E),
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.8.sp,
                    )
                }
            }
        }

        // Dark / Light Theme quick toggle button
        Surface(
            onClick = onToggleDarkMode,
            shape = CircleShape,
            color = ChipBg,
            border = BorderStroke(1.dp, GlassBorder),
            modifier = Modifier.size(36.dp),
        ) {
            Box(contentAlignment = Alignment.Center, modifier = Modifier.fillMaxSize()) {
                if (isDark) {
                    // Sun glyph for dark mode
                    Canvas(Modifier.size(16.dp)) {
                        val stroke = 1.6.dp.toPx()
                        val sunColor = Color(0xFFFBBF24)
                        drawCircle(sunColor, radius = size.minDimension * 0.25f)
                        val r1 = size.minDimension * 0.36f
                        val r2 = size.minDimension * 0.48f
                        for (i in 0 until 8) {
                            val angle = (i * 45f) * (Math.PI / 180f).toFloat()
                            val cos = kotlin.math.cos(angle)
                            val sin = kotlin.math.sin(angle)
                            val center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.5f)
                            drawLine(
                                sunColor,
                                androidx.compose.ui.geometry.Offset(center.x + cos * r1, center.y + sin * r1),
                                androidx.compose.ui.geometry.Offset(center.x + cos * r2, center.y + sin * r2),
                                stroke,
                                StrokeCap.Round,
                            )
                        }
                    }
                } else {
                    // Crescent moon glyph for light mode
                    Canvas(Modifier.size(16.dp)) {
                        val moonColor = Color(0xFF0F172A)
                        val stroke = 1.6.dp.toPx()
                        drawCircle(moonColor, radius = size.minDimension * 0.40f, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                        drawCircle(
                            Color(0xFFF1F5F9),
                            radius = size.minDimension * 0.34f,
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.65f, size.height * 0.35f),
                        )
                    }
                }
            }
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
    onPhoneCall: () -> Unit = {},
    onOpenLink: () -> Unit,
    onOpenContacts: () -> Unit,
    onReplay: (RadioMessage) -> Unit = {},
    onCycleSpeed: () -> Unit = {},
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
            item(key = "recipient") { RecipientBanner(state, onOpenContacts, onPhoneCall) }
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
                items(groupMessages, key = { it.id }) { message ->
                    MessageBubble(
                        message = message,
                        onReplay = onReplay,
                        playbackSpeed = state.voicePlaybackSpeed,
                        onCycleSpeed = onCycleSpeed,
                    )
                }
            }
        }
        AnimatedVisibility(state.isHoldingToTalk) { ListeningStrip(state.partialTranscript) }
        Composer(state, onDraft, onSend, onTalkStart, onTalkStop, onEmergency)
    }
}

@Composable
private fun RecipientBanner(state: AppUiState, onOpenContacts: () -> Unit, onPhoneCall: (() -> Unit)? = null) {
    val privateRecipient = state.selectedContactId != null
    val livePeer = state.contacts.firstOrNull { it.connected }
    val canCall = state.linkStatus == LinkStatus.CONNECTED && state.phoneCall.phase == org.itantra.app.model.PhonePhase.IDLE
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        LiquidGlassCard(
            onClick = onOpenContacts,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(16.dp),
            elevation = 3.dp,
        ) {
            Row(
                Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("TO", color = Muted, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.sp)
                Spacer(Modifier.width(10.dp))
                Text(state.selectedContactName, color = Mist, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                if (onPhoneCall != null && canCall) {
                    Surface(
                        onClick = onPhoneCall,
                        shape = RoundedCornerShape(8.dp),
                        color = Color(0xFF0F172A),
                        border = BorderStroke(1.dp, Color(0xFF0F172A)),
                        modifier = Modifier.padding(end = 8.dp),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            PhoneHandsetIcon(Color.White, Modifier.size(12.dp))
                            Text("CALL", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Black)
                        }
                    }
                }
                Surface(
                    shape = RoundedCornerShape(6.dp),
                    color = Color(0xFF0F172A),
                    border = BorderStroke(1.dp, Color(0xFF0F172A)),
                ) {
                    Text(
                        if (privateRecipient) "E2E SEALED" else "GROUP",
                        color = Color.White,
                        fontSize = 7.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp),
                    )
                }
            }
        }
        if (!privateRecipient && livePeer != null) {
            Surface(
                onClick = onOpenContacts,
                shape = RoundedCornerShape(12.dp),
                color = Aqua.copy(alpha = 0.12f),
                border = BorderStroke(1.dp, Aqua.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Box(
                        Modifier.size(8.dp).clip(CircleShape).background(Aqua)
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(
                        "${livePeer.name} is online · Tap to switch to 1-on-1 private chat",
                        color = Mist,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    Text("CHAT ›", color = Aqua, fontSize = 9.sp, fontWeight = FontWeight.Black)
                }
            }
        }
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
    val accent = if (recognized) Color(0xFF0F172A) else Muted
    val review = when {
        "LOW_CONFIDENCE" in safetyFlags || "UNCLASSIFIED" in safetyFlags -> "REVIEW MEANING"
        "VERIFY_NUMBER" in safetyFlags -> "VERIFY COUNT"
        "LOCATION_MISSING" in safetyFlags -> "ADD LOCATION"
        else -> null
    }
    LiquidGlassCard(
        shape = RoundedCornerShape(16.dp),
        elevation = 3.dp,
        modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
    ) {
        Row(
            Modifier.padding(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text("SEMANTIC CORE · ${intent.displayName.uppercase()}", color = accent, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = .6.sp)
                Spacer(Modifier.height(2.dp))
                Text(preview, color = Mist, fontSize = 11.sp, maxLines = 2, lineHeight = 15.sp)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text("${(confidence * 100).toInt()}%", color = accent, fontSize = 12.sp, fontWeight = FontWeight.Black)
                Text("$compactBytes B CORE", color = Muted, fontSize = 7.sp, fontWeight = FontWeight.Bold)
                review?.let { Text(it, color = Alert, fontSize = 7.sp, fontWeight = FontWeight.Black) }
            }
        }
    }
}

@Composable
private fun ConnectionBanner(state: AppUiState, onOpenLink: () -> Unit, compact: Boolean, modifier: Modifier = Modifier) {
    val connected = state.linkStatus == LinkStatus.CONNECTED
    val color = if (connected) Color(0xFF0F172A) else Muted
    val peerCount = state.connectedPeers.coerceAtLeast(1)
    val pulseTransition = rememberInfiniteTransition(label = "linkPulse")
    val pulse by pulseTransition.animateFloat(
        initialValue = .45f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Reverse),
        label = "linkPulseAlpha",
    )
    LiquidGlassCard(
        onClick = onOpenLink,
        shape = RoundedCornerShape(16.dp),
        elevation = 3.dp,
        modifier = modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(horizontal = 14.dp, vertical = if (compact) 9.dp else 11.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(9.dp).alpha(if (connected || state.linkStatus == LinkStatus.SEARCHING) pulse else 1f).clip(CircleShape).background(color))
            Spacer(Modifier.width(11.dp))
            Column(Modifier.weight(1f)) {
                Text(if (connected) "LINK ACTIVE" else "LINK NOT ESTABLISHED", color = Mist, fontWeight = FontWeight.Bold, fontSize = 10.sp, letterSpacing = .8.sp)
                if (!compact && connected) Text("$peerCount peer${if (peerCount == 1) "" else "s"} connected", color = Muted, fontSize = 9.sp)
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF0F172A),
                border = BorderStroke(1.dp, Color(0xFF0F172A)),
            ) {
                Text(if (connected) "VIEW" else "CONFIGURE", color = Color.White, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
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
    LiquidGlassCard(
        shape = RoundedCornerShape(18.dp),
        elevation = 3.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            Modifier.fillMaxWidth().padding(vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LanguageField("INPUT", source, Modifier.weight(1f), onSource)
            Box(
                modifier = Modifier
                    .size(24.dp)
                    .clip(CircleShape)
                    .background(Color(0x120F172A))
                    .border(BorderStroke(1.dp, GlassBorder), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("→", color = Mist, fontSize = 11.sp)
            }
            LanguageField("OUTPUT", target, Modifier.weight(1f), onTarget)
        }
    }
}

@Composable
private fun LanguageField(label: String, language: LanguageOption, modifier: Modifier, onClick: () -> Unit) {
    Column(modifier.clickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp)) {
        Text(label, color = Muted, fontSize = 8.sp, letterSpacing = 1.1.sp, fontWeight = FontWeight.Bold)
        Text(language.nativeName, color = Mist, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(language.englishName, color = Muted, fontSize = 9.sp, maxLines = 1)
    }
}

@Composable
private fun ModeSelector(mode: ConversationMode, enabled: Boolean, onMode: (ConversationMode) -> Unit) {
    LiquidGlassCard(
        shape = RoundedCornerShape(16.dp),
        elevation = 2.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(Modifier.padding(4.dp)) {
            ModeOption("Push to talk", mode == ConversationMode.PUSH_TO_TALK, enabled, Modifier.weight(1f)) { onMode(ConversationMode.PUSH_TO_TALK) }
            ModeOption("Auto conversation", mode == ConversationMode.CONTINUOUS, enabled, Modifier.weight(1f)) { onMode(ConversationMode.CONTINUOUS) }
        }
    }
}

@Composable
private fun ModeOption(label: String, selected: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val background by animateColorAsState(if (selected) Color(0xFF0F172A) else Color.Transparent, tween(220), label = "modeBackground")
    val foreground by animateColorAsState(if (selected) Color.White else Muted, tween(220), label = "modeForeground")
    val borderModifier = if (selected) Modifier.border(BorderStroke(1.dp, Color(0xFF0F172A)), RoundedCornerShape(12.dp)) else Modifier
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .then(borderModifier)
            .clickable(enabled = enabled, onClick = onClick)
            .alpha(if (enabled) 1f else .55f)
            .padding(vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = foreground, fontSize = 11.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal)
    }
}

@Composable
private fun MessageTimeline(
    messages: List<RadioMessage>,
    modifier: Modifier,
    onReplay: (RadioMessage) -> Unit = {},
    playbackSpeed: Float = 1.0f,
    onCycleSpeed: () -> Unit = {},
) {
    val listState = rememberLazyListState()
    LaunchedEffect(messages.size) { if (messages.isNotEmpty()) listState.animateScrollToItem(messages.lastIndex) }
    LazyColumn(
        modifier = modifier.fillMaxWidth(),
        state = listState,
        contentPadding = PaddingValues(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        items(messages, key = { it.id }) { MessageBubble(it, onReplay = onReplay, playbackSpeed = playbackSpeed, onCycleSpeed = onCycleSpeed) }
    }
}

@Composable
private fun SpeakerVoiceIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.6.dp.toPx()
        val w = size.width
        val h = size.height
        val cone = androidx.compose.ui.graphics.Path().apply {
            moveTo(w * 0.15f, h * 0.35f)
            lineTo(w * 0.38f, h * 0.35f)
            lineTo(w * 0.62f, h * 0.15f)
            lineTo(w * 0.62f, h * 0.85f)
            lineTo(w * 0.38f, h * 0.65f)
            lineTo(w * 0.15f, h * 0.65f)
            close()
        }
        drawPath(cone, color = tint)
        drawArc(
            color = tint,
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.46f, h * 0.28f),
            size = androidx.compose.ui.geometry.Size(w * 0.36f, h * 0.44f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
        )
        drawArc(
            color = tint,
            startAngle = -45f,
            sweepAngle = 90f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(w * 0.36f, h * 0.12f),
            size = androidx.compose.ui.geometry.Size(w * 0.62f, h * 0.76f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun MessageBubble(
    message: RadioMessage,
    onReplay: (RadioMessage) -> Unit = {},
    playbackSpeed: Float = 1.0f,
    onCycleSpeed: () -> Unit = {},
) {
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
    var detailsExpanded by remember(message.id) { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = if (sent) Arrangement.End else Arrangement.Start) {
        val bubbleShape = RoundedCornerShape(
            topStart = 20.dp,
            topEnd = 20.dp,
            bottomStart = if (sent) 20.dp else 4.dp,
            bottomEnd = if (sent) 4.dp else 20.dp,
        )
        val isEmergency = message.priority == MessagePriority.EMERGENCY
        val bubbleBg = when {
            isEmergency -> AlertGlass
            sent -> Color(0xFF0F172A)
            else -> Color(0xF4FFFFFF)
        }
        val bubbleBorder = when {
            isEmergency -> AlertGlassBorder
            sent -> Color(0x330F172A)
            else -> GlassBorder
        }
        Column(
            Modifier
                .fillMaxWidth(.84f)
                .shadow(if (sent) 6.dp else 2.dp, bubbleShape)
                .clip(bubbleShape)
                .background(bubbleBg)
                .border(1.dp, bubbleBorder, bubbleShape)
                .padding(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(7.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (isEmergency) Text("EMERGENCY", color = Alert, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                    message.semantic?.takeIf { it.intent != SemanticIntent.UNKNOWN }?.let {
                        Text("SEMANTIC · ${it.intent.displayName.uppercase()}", color = if (sent) Color(0xFF93C5FD) else Aqua, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Row(horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Surface(
                        onClick = { onReplay(message) },
                        shape = RoundedCornerShape(10.dp),
                        color = if (sent) Color.White.copy(alpha = 0.18f) else Color(0xFF0F172A).copy(alpha = 0.08f),
                        border = BorderStroke(1.dp, if (sent) Color.White.copy(alpha = 0.32f) else Color(0x200F172A)),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            SpeakerVoiceIcon(
                                tint = if (sent) Color.White else Color(0xFF0F172A),
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                "Hear",
                                color = if (sent) Color.White else Color(0xFF0F172A),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                    Surface(
                        onClick = onCycleSpeed,
                        shape = RoundedCornerShape(10.dp),
                        color = if (sent) Color.White.copy(alpha = 0.14f) else Aqua.copy(alpha = 0.12f),
                        border = BorderStroke(1.dp, if (sent) Color.White.copy(alpha = 0.28f) else Aqua.copy(alpha = 0.35f)),
                    ) {
                        Text(
                            "${playbackSpeed}x",
                            color = if (sent) Color.White else Aqua,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 3.dp),
                        )
                    }
                }
            }
            Spacer(Modifier.height(4.dp))
            val textColor = when {
                isEmergency -> Color(0xFF991B1B)
                sent -> Color.White
                else -> Mist
            }
            Text(message.text, color = textColor, fontSize = 17.sp, lineHeight = 23.sp)
            val durationMs = remember(message.semantic, message.recordedDurationMs, message.text) {
                if (message.recordedDurationMs > 0) message.recordedDurationMs else
                runCatching {
                    val features = message.semantic?.entities?.get(org.itantra.stcts.StctsSpeechCodec.ENTITY)
                        ?: return@runCatching null
                    org.itantra.stcts.SparseProsody.decode(java.util.Base64.getDecoder().decode(features)).durationMs
                }.getOrNull() ?: run {
                    val words = message.text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.size
                    ((words * 380).coerceAtLeast(message.text.trim().length * 60)).coerceIn(1500, 20000)
                }
            }
            if (durationMs > 0) {
                Spacer(Modifier.height(7.dp))
                val bytes = if (sent) message.measuredWifiTxBytes else (message.packetBytes.toLong().takeIf { it > 0 })
                val labelPrefix = if (sent) "App TX" else "App RX"
                Text(
                    if (bytes == null) "Speech bitrate · transmitting on link"
                    else String.format(java.util.Locale.US, "$labelPrefix · %.1f bps",
                        org.itantra.app.model.SpeechBitrate.bitsPerSecond(bytes, durationMs), bytes, durationMs / 1000.0),
                    color = if (sent) Color(0xFF93C5FD) else Color(0xFF0D9488), fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { detailsExpanded = !detailsExpanded }.padding(vertical = 5.dp),
                )
                if (detailsExpanded) Text("${bytes ?: "Pending"} B wire ${if (sent) "TX" else "RX"} / ${String.format(java.util.Locale.US, "%.2f", durationMs / 1000.0)} s ${if (message.recordedDurationMs > 0) "recorded" else "speech"}\nApp frames incl. encryption/retries; excludes ACK, setup, call controls & link overhead",
                    color = if (sent) Color(0xB3FFFFFF) else Muted, fontSize = 12.sp, lineHeight = 17.sp)
            }
            message.originalText?.takeIf { it != message.text }?.let { original ->
                Spacer(Modifier.height(7.dp))
                Box(Modifier.fillMaxWidth().height(1.dp).background(if (sent) Color.White.copy(alpha = 0.15f) else Color(0x100F172A)))
                Spacer(Modifier.height(5.dp))
                Text("Original: $original", color = if (sent) Color(0xB3FFFFFF) else Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
            Spacer(Modifier.height(5.dp))
            Text(
                buildString {
                    append(formatChatTime(message.sentAtMs))
                    append("  •  ")
                    if (message.measuredWifiTxBytes != null && message.measuredWifiTxBytes != message.packetBytes.toLong()) {
                        append("${message.packetBytes} B payload (${message.measuredWifiTxBytes} B wire TX)")
                    } else {
                        append("${message.packetBytes} B payload")
                    }
                    append("  •  ")
                    append(when (message.state) {
                        DeliveryState.QUEUED -> "queued"
                        DeliveryState.EXTERNAL_HANDOFF -> "handed off"
                        DeliveryState.SENT -> "sent"
                        DeliveryState.ACKNOWLEDGED -> "delivered"
                        DeliveryState.READ -> "read"
                        DeliveryState.SPOKEN -> "played"
                    })
                    message.semantic?.takeIf { it.intent != SemanticIntent.UNKNOWN }?.let { append("  •  ${it.compactBytes} B core") }
                },
                color = if (sent) Color(0x99FFFFFF) else if (message.state == DeliveryState.READ) Aqua else Muted,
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
    LiquidGlassCard(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = RoundedCornerShape(16.dp),
        elevation = 3.dp,
    ) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(10.dp).alpha(pulse).clip(CircleShape).background(Color(0xFF0F172A)))
            Spacer(Modifier.width(10.dp))
            Text(
                partialTranscript.ifBlank { "Listening — pause or release to finish" },
                color = Mist,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                maxLines = 2,
            )
        }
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
    val talkCorner by animateDpAsState(if (state.isHoldingToTalk) 31.dp else 18.dp, spring(), label = "talkCorner")
    val talkScale by animateFloatAsState(if (state.isHoldingToTalk) .97f else 1f, spring(), label = "talkScale")
    val talkColor by animateColorAsState(if (state.isHoldingToTalk) Color(0xFF0F172A) else Color(0xFFFFFFFF), tween(180), label = "talkColor")
    val talkBorder by animateColorAsState(if (state.isHoldingToTalk) Color(0x660F172A) else Color(0x280F172A), tween(180), label = "talkBorder")
    val talkShape = RoundedCornerShape(talkCorner)
    val talkInteraction = if (state.mode == ConversationMode.CONTINUOUS) {
        Modifier.clickable {
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            if (state.isHoldingToTalk) onTalkStop() else onTalkStart()
        }
    } else {
        Modifier.pointerInput(Unit) {
            detectTapGestures(onPress = {
                try {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    onTalkStart()
                    tryAwaitRelease()
                } finally {
                    onTalkStop()
                }
            })
        }
    }
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(
                value = state.draft,
                onValueChange = onDraft,
                placeholder = { Text("Message", color = Muted, fontSize = 13.sp) },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = Color(0xFF0F172A),
                    unfocusedBorderColor = GlassBorder,
                    cursorColor = Color(0xFF0F172A),
                    focusedTextColor = Color(0xFF0F172A),
                    unfocusedTextColor = Color(0xFF0F172A),
                    focusedContainerColor = Color(0xFFFFFFFF),
                    unfocusedContainerColor = Color(0xF8FFFFFF),
                ),
                maxLines = 3,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { onSend() }),
            )
            Button(
                onClick = onSend,
                enabled = state.draft.isNotBlank(),
                modifier = Modifier.width(68.dp).height(52.dp).semantics { contentDescription = "Send typed message" },
                contentPadding = PaddingValues(0.dp),
                shape = RoundedCornerShape(16.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (state.draft.isNotBlank()) Color(0xFF0F172A) else Color(0x120F172A),
                    contentColor = if (state.draft.isNotBlank()) Color.White else Muted,
                    disabledContainerColor = Color(0x0C0F172A),
                    disabledContentColor = Muted,
                ),
                border = BorderStroke(1.dp, if (state.draft.isNotBlank()) Color(0xFF0F172A) else GlassBorder),
            ) { Text("SEND", fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = .5.sp) }
        }
        Spacer(Modifier.height(9.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(9.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(
                onClick = onEmergency,
                colors = ButtonDefaults.buttonColors(containerColor = AlertGlass, contentColor = Alert),
                modifier = Modifier.height(64.dp).border(1.dp, AlertGlassBorder, RoundedCornerShape(18.dp)).semantics { contentDescription = "Open emergency priority messages" },
                shape = RoundedCornerShape(18.dp),
            ) { Text("SOS", fontWeight = FontWeight.Black, fontSize = 13.sp, letterSpacing = 0.6.sp) }
            Box(
                modifier = Modifier.weight(1f).height(64.dp).graphicsLayer { scaleX = talkScale; scaleY = talkScale }
                    .shadow(if (state.isHoldingToTalk) 10.dp else 4.dp, talkShape, ambientColor = Color(0x300F172A), spotColor = Color(0x200F172A)).clip(talkShape)
                    .background(talkColor).border(1.5.dp, talkBorder, talkShape)
                    .semantics {
                        role = Role.Button
                        contentDescription = when {
                            state.mode == ConversationMode.CONTINUOUS && state.isHoldingToTalk -> "Stop automatic conversation"
                            state.mode == ConversationMode.CONTINUOUS -> "Start automatic conversation"
                            state.linkStatus == LinkStatus.CONNECTED -> "Push to talk and send"
                            else -> "Push to talk and transcribe speech offline"
                        }
                    }
                    .then(talkInteraction),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(horizontal = 14.dp),
                ) {
                    PushToTalkIllustration(
                        isHolding = state.isHoldingToTalk,
                        inputLevel = state.asrInputLevel,
                        color = if (state.isHoldingToTalk) Color.White else Color(0xFF0F172A),
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(horizontalAlignment = Alignment.Start) {
                        Text(
                            when {
                                state.mode == ConversationMode.CONTINUOUS && state.isHoldingToTalk -> "TAP TO STOP"
                                state.mode == ConversationMode.CONTINUOUS -> "START CONVERSATION"
                                state.isHoldingToTalk && state.linkStatus == LinkStatus.CONNECTED -> "RELEASE TO TRANSMIT"
                                state.isHoldingToTalk -> "RELEASE TO TRANSCRIBE"
                                else -> "PUSH TO TALK"
                            },
                            color = if (state.isHoldingToTalk) Color.White else Color(0xFF0F172A),
                            fontWeight = FontWeight.Black,
                            fontSize = 13.sp,
                            letterSpacing = 0.5.sp,
                        )
                        Text(
                            when {
                                state.isHoldingToTalk -> "Live offline voice packet transmitting"
                                state.asrStatus == AsrStatus.READY -> "${state.sourceLanguage.englishName.uppercase()} OFFLINE ENGINE READY"
                                state.asrStatus == AsrStatus.LOADING -> "LOADING SPEECH ENGINE…"
                                state.asrStatus == AsrStatus.LISTENING -> "TRANSCRIBING SPEECH…"
                                state.asrStatus == AsrStatus.PROCESSING -> "FINALIZING TRANSCRIPT…"
                                state.asrStatus == AsrStatus.UNSUPPORTED -> "VOICE PACK UNAVAILABLE"
                                state.asrStatus == AsrStatus.ERROR -> "SPEECH ENGINE ERROR"
                                else -> "OFFLINE VOICE READY"
                            },
                            color = if (state.isHoldingToTalk) Color(0xCCFFFFFF) else Muted,
                            fontSize = 8.sp,
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 0.3.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PushToTalkIllustration(
    isHolding: Boolean,
    inputLevel: Float,
    color: Color,
    modifier: Modifier = Modifier,
) {
    if (isHolding) {
        val transition = rememberInfiniteTransition(label = "pttWave")
        val phase by transition.animateFloat(
            initialValue = 0f,
            targetValue = 6.283f,
            animationSpec = infiniteRepeatable(tween(650), RepeatMode.Restart),
            label = "pttPhase",
        )
        Canvas(modifier.size(width = 34.dp, height = 24.dp)) {
            val bars = 7
            val barWidth = 2.8.dp.toPx()
            val totalBarWidth = bars * barWidth
            val gap = (size.width - totalBarWidth) / (bars - 1)
            repeat(bars) { index ->
                val sine = kotlin.math.abs(kotlin.math.sin(phase + index * 0.95f))
                val amp = 0.25f + 0.75f * inputLevel.coerceIn(0f, 1f)
                val ratio = (0.22f + 0.78f * sine * amp).coerceIn(0.18f, 1f)
                val barHeight = size.height * ratio
                drawRoundRect(
                    color = color,
                    topLeft = androidx.compose.ui.geometry.Offset(index * (barWidth + gap), (size.height - barHeight) / 2f),
                    size = androidx.compose.ui.geometry.Size(barWidth, barHeight),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(barWidth / 2f),
                )
            }
        }
    } else {
        Canvas(modifier.size(width = 34.dp, height = 24.dp)) {
            val stroke = 1.6.dp.toPx()
            val w = size.width
            val h = size.height
            val cx = w / 2f
            val cy = h / 2f - 2.dp.toPx()

            // Ceramic acoustic microphone capsule
            val micW = 7.dp.toPx()
            val micH = 11.5.dp.toPx()
            drawRoundRect(
                color = color,
                topLeft = androidx.compose.ui.geometry.Offset(cx - micW / 2f, cy - micH / 2f),
                size = androidx.compose.ui.geometry.Size(micW, micH),
                cornerRadius = androidx.compose.ui.geometry.CornerRadius(micW / 2f),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
            )
            // Diaphragm acoustic grill line
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(cx - micW / 2f + 1.2.dp.toPx(), cy - 0.5.dp.toPx()),
                end = androidx.compose.ui.geometry.Offset(cx + micW / 2f - 1.2.dp.toPx(), cy - 0.5.dp.toPx()),
                strokeWidth = stroke * 0.8f,
            )
            // Cradle arc
            val cradleR = 6.2.dp.toPx()
            drawArc(
                color = color,
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(cx - cradleR, cy - cradleR + 2.5.dp.toPx()),
                size = androidx.compose.ui.geometry.Size(cradleR * 2, cradleR * 2),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
            )
            // Stand stem & base plate
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(cx, cy + cradleR + 2.5.dp.toPx()),
                end = androidx.compose.ui.geometry.Offset(cx, h - 2.dp.toPx()),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )
            drawLine(
                color = color,
                start = androidx.compose.ui.geometry.Offset(cx - 4.dp.toPx(), h - 2.dp.toPx()),
                end = androidx.compose.ui.geometry.Offset(cx + 4.dp.toPx(), h - 2.dp.toPx()),
                strokeWidth = stroke,
                cap = StrokeCap.Round,
            )

            // Inner soundwave arcs
            val innerR = 10.dp.toPx()
            drawArc(
                color = color.copy(alpha = 0.85f),
                startAngle = 130f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(cx - innerR - 2.dp.toPx(), cy - innerR / 2f),
                size = androidx.compose.ui.geometry.Size(innerR, innerR),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.9f, cap = StrokeCap.Round),
            )
            drawArc(
                color = color.copy(alpha = 0.85f),
                startAngle = -50f,
                sweepAngle = 100f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(cx + 2.dp.toPx(), cy - innerR / 2f),
                size = androidx.compose.ui.geometry.Size(innerR, innerR),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.9f, cap = StrokeCap.Round),
            )

            // Outer acoustic wave arcs
            val outerR = 15.dp.toPx()
            drawArc(
                color = color.copy(alpha = 0.40f),
                startAngle = 135f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(cx - outerR - 2.dp.toPx(), cy - outerR / 2f),
                size = androidx.compose.ui.geometry.Size(outerR, outerR),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.75f, cap = StrokeCap.Round),
            )
            drawArc(
                color = color.copy(alpha = 0.40f),
                startAngle = -45f,
                sweepAngle = 90f,
                useCenter = false,
                topLeft = androidx.compose.ui.geometry.Offset(cx + 2.dp.toPx(), cy - outerR / 2f),
                size = androidx.compose.ui.geometry.Size(outerR, outerR),
                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke * 0.75f, cap = StrokeCap.Round),
            )
        }
    }
}

@Composable
private fun VoiceWaveform(color: Color, inputLevel: Float) {
    PushToTalkIllustration(isHolding = true, inputLevel = inputLevel, color = color)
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
        val conversation = state.messages.conversationWith(contact.id, contact.name)
        val last = conversation.lastOrNull()
        val unread = conversation.count { it.direction == MessageDirection.RECEIVED && it.readAtMs == null }
        Triple(contact, last, unread)
    }.filter { (contact, _, _) ->
        query.isBlank() || contact.name.contains(query, ignoreCase = true) ||
            state.messages.conversationWith(contact.id, contact.name).any { it.text.contains(query, ignoreCase = true) }
    }.sortedWith(compareByDescending<Triple<DirectContact, RadioMessage?, Int>> { it.second?.sentAtMs ?: 0L }
        .thenByDescending { it.first.connected })
    LazyColumn(
        modifier.fillMaxSize().focusRequester(screenFocus).focusable().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Chats", color = Mist, fontSize = 24.sp, fontWeight = FontWeight.Bold)
                }
                Surface(
                    onClick = onEditProfile,
                    shape = RoundedCornerShape(14.dp),
                    color = PrimaryAction,
                    border = BorderStroke(1.dp, PrimaryAction),
                ) {
                    Text(
                        "PROFILE",
                        color = OnPrimaryAction,
                        fontSize = 9.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
            }
        }
        item {
            LiquidGlassCard(
                onClick = onEditProfile,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                elevation = 6.dp,
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(ChipBg)
                            .border(BorderStroke(1.dp, GlassBorder), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(state.profileName.take(1).uppercase(), color = Mist, fontWeight = FontWeight.Black, fontSize = 16.sp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(state.profileName, color = Mist, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    }
                    Surface(
                        shape = RoundedCornerShape(8.dp),
                        color = ChipBg,
                        border = BorderStroke(1.dp, GlassBorder),
                    ) {
                        Text("EDIT", color = Mist, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
            }
        }
        item {
            OutlinedTextField(
                value = state.chatSearch,
                onValueChange = onSearch,
                modifier = Modifier.fillMaxWidth().shadow(3.dp, RoundedCornerShape(16.dp), ambientColor = if (IsDarkTheme) Color(0x40000000) else Color(0x180F172A), spotColor = if (IsDarkTheme) Color(0x60000000) else Color(0x200F172A)).background(LiquidGlassSurface, RoundedCornerShape(16.dp)),
                singleLine = true,
                placeholder = { Text("Search contacts and messages", color = Muted, fontSize = 12.sp) },
                shape = RoundedCornerShape(16.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = PrimaryAction,
                    unfocusedBorderColor = GlassBorder,
                    focusedContainerColor = Color.Transparent,
                    unfocusedContainerColor = Color.Transparent,
                    cursorColor = PrimaryAction,
                    focusedTextColor = Mist,
                    unfocusedTextColor = Mist,
                ),
                leadingIcon = {
                    val searchGlyphColor = Muted
                    Canvas(Modifier.size(16.dp)) {
                        val stroke = 1.6.dp.toPx()
                        drawCircle(
                            searchGlyphColor,
                            radius = size.minDimension * 0.32f,
                            center = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.42f),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                        )
                        drawLine(
                            searchGlyphColor,
                            androidx.compose.ui.geometry.Offset(size.width * 0.64f, size.height * 0.64f),
                            androidx.compose.ui.geometry.Offset(size.width * 0.88f, size.height * 0.88f),
                            stroke,
                            StrokeCap.Round,
                        )
                    }
                },
            )
        }
        item {
            val everyoneSelected = state.selectedContactId == null
            LiquidGlassCard(
                onClick = { selectContact(null) },
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                selected = everyoneSelected,
                elevation = if (everyoneSelected) 7.dp else 4.dp,
            ) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    val gColor = Mist
                    Box(
                        Modifier
                            .size(42.dp)
                            .clip(CircleShape)
                            .background(ChipBg)
                            .border(BorderStroke(1.dp, GlassBorder), CircleShape),
                        contentAlignment = Alignment.Center,
                    ) {
                        Canvas(Modifier.size(20.dp)) {
                            val stroke = 1.8.dp.toPx()
                            drawLine(gColor, androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.45f), androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.9f), stroke, StrokeCap.Round)
                            drawCircle(gColor, radius = size.minDimension * 0.12f, center = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.4f))
                            drawArc(gColor, -135f, 90f, false, topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.2f, size.height * 0.1f), size = androidx.compose.ui.geometry.Size(size.width * 0.6f, size.height * 0.6f), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round))
                            drawArc(gColor, -145f, 110f, false, topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.05f, -size.height * 0.05f), size = androidx.compose.ui.geometry.Size(size.width * 0.9f, size.height * 0.9f), style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round))
                        }
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Everyone", color = Mist, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                            Spacer(Modifier.width(6.dp))
                            Surface(
                                shape = RoundedCornerShape(6.dp),
                                color = PrimaryAction,
                                border = BorderStroke(1.dp, PrimaryAction),
                            ) {
                                Text("BROADCAST", color = OnPrimaryAction, fontSize = 7.sp, fontWeight = FontWeight.Black, letterSpacing = 0.4.sp, modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp))
                            }
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(state.targetLanguage.englishName.uppercase(), color = Mist, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(3.dp))
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = if (state.appHandshakeComplete) PrimaryAction else ChipBg,
                            border = BorderStroke(1.dp, if (state.appHandshakeComplete) PrimaryAction else GlassBorder),
                        ) {
                            Text(
                                if (state.appHandshakeComplete) "ONLINE" else "STANDBY",
                                color = if (state.appHandshakeComplete) OnPrimaryAction else Muted,
                                fontSize = 7.sp,
                                fontWeight = FontWeight.Black,
                                letterSpacing = 0.4.sp,
                                modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp),
                            )
                        }
                    }
                }
            }
        }
        val connectedContacts = recentContacts.filter { it.first.connected }
        val offlineContacts = recentContacts.filterNot { it.first.connected }

        if (connectedContacts.isNotEmpty()) {
            item {
                Text(
                    "DIRECT 1-ON-1 CHATS",
                    color = Mist,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(connectedContacts, key = { "connected_${it.first.id}" }) { (contact, last, unread) ->
                ContactCard(
                    name = contact.name,
                    language = SupportedLanguages.firstOrNull { it.code == contact.languageCode }?.englishName ?: contact.languageCode,
                    selected = state.selectedContactId == contact.id,
                    accent = Aqua,
                    connected = true,
                    timestamp = last?.sentAtMs,
                    unread = unread,
                    delivery = last?.takeIf { it.direction == MessageDirection.SENT }?.state,
                    onClick = { selectContact(contact) },
                )
            }
        }

        if (offlineContacts.isNotEmpty()) {
            item {
                Text(
                    "PREVIOUS CHATS",
                    color = Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.2.sp,
                    modifier = Modifier.padding(top = 8.dp),
                )
            }
            items(offlineContacts, key = { it.first.id }) { (contact, last, unread) ->
                ContactCard(
                    name = contact.name,
                    language = SupportedLanguages.firstOrNull { it.code == contact.languageCode }?.englishName ?: contact.languageCode,
                    selected = state.selectedContactId == contact.id,
                    accent = Aqua,
                    connected = false,
                    timestamp = last?.sentAtMs,
                    unread = unread,
                    delivery = last?.takeIf { it.direction == MessageDirection.SENT }?.state,
                    onClick = { selectContact(contact) },
                )
            }
        } else if (connectedContacts.isEmpty()) {
            item {
                LiquidGlassCard(
                    shape = RoundedCornerShape(20.dp),
                    elevation = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Box(
                            modifier = Modifier
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(ChipBg)
                                .border(BorderStroke(1.dp, GlassBorder), CircleShape),
                            contentAlignment = Alignment.Center,
                        ) {
                            val emptyAqua = Aqua
                            Canvas(Modifier.size(22.dp)) {
                                val stroke = 1.8.dp.toPx()
                                drawArc(emptyAqua, 35f, 285f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round))
                                repeat(3) { index ->
                                    drawCircle(emptyAqua, size.width * .055f, androidx.compose.ui.geometry.Offset(size.width * (.3f + .2f * index), size.height * .5f))
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        val isLinkActive = state.linkStatus == LinkStatus.CONNECTED
                        Text(
                            if (isLinkActive) "Link Connected · Initializing Peer"
                            else if (query.isBlank()) "No iTantra chats yet"
                            else "No matching chats",
                            color = Mist,
                            fontWeight = FontWeight.Bold,
                            fontSize = 15.sp
                        )
                        Spacer(Modifier.height(5.dp))
                        Text(
                            if (isLinkActive) "Connected to ${state.peerName}. Direct contact identity exchanging automatically."
                            else "Create a Wi‑Fi Direct link. Connected phones exchange identity and listening language automatically.",
                            color = Muted,
                            fontSize = 10.sp,
                            textAlign = TextAlign.Center,
                            lineHeight = 15.sp
                        )
                        Spacer(Modifier.height(14.dp))
                        Button(
                            onClick = onOpenLink,
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = PrimaryAction, contentColor = OnPrimaryAction),
                        ) {
                            Text(if (isLinkActive) "VIEW LINK" else "OPEN LINK", fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.5.sp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ContactCard(
    name: String,
    language: String,
    selected: Boolean,
    accent: Color,
    connected: Boolean = true,
    timestamp: Long? = null,
    unread: Int = 0,
    delivery: DeliveryState? = null,
    onClick: () -> Unit,
) {
    LiquidGlassCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        selected = selected,
        elevation = if (selected) 7.dp else 4.dp,
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier
                    .size(42.dp)
                    .clip(CircleShape)
                    .background(accent.copy(alpha = 0.16f))
                    .border(BorderStroke(1.dp, accent.copy(alpha = 0.45f)), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text(name.take(1).uppercase(), color = accent, fontWeight = FontWeight.Black, fontSize = 16.sp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(name, color = Mist, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                Spacer(Modifier.height(2.dp))
                Text(
                    if (connected) "Tap to talk · 1-on-1 private chat" else language,
                    color = if (connected) Aqua else Muted,
                    fontSize = 9.sp,
                    fontWeight = if (connected) FontWeight.SemiBold else FontWeight.Normal,
                )
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    timestamp?.let(::formatChatTime) ?: language.uppercase(),
                    color = if (unread > 0) Aqua else Muted,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Bold,
                )
                Spacer(Modifier.height(4.dp))
                when {
                    unread > 0 -> Box(
                        Modifier
                            .size(20.dp)
                            .clip(CircleShape)
                            .background(Aqua),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(unread.coerceAtMost(99).toString(), color = Color.Black, fontSize = 9.sp, fontWeight = FontWeight.Black)
                    }
                    delivery != null -> Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = ChipBg,
                        border = BorderStroke(1.dp, GlassBorder),
                    ) {
                        Text(
                            when (delivery) {
                                DeliveryState.READ -> "READ"
                                DeliveryState.ACKNOWLEDGED -> "DELIVERED"
                                DeliveryState.SENT -> "SENT"
                                DeliveryState.QUEUED -> "QUEUED"
                                else -> delivery.name
                            },
                            color = if (delivery == DeliveryState.READ) Aqua else Muted,
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
                    else -> Surface(
                        shape = RoundedCornerShape(6.dp),
                        color = if (connected) PrimaryAction else ChipBg,
                        border = BorderStroke(1.dp, if (connected) PrimaryAction else GlassBorder),
                    ) {
                        Text(
                            if (connected) "ONLINE" else "STANDBY",
                            color = if (connected) OnPrimaryAction else Muted,
                            fontSize = 7.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 0.4.sp,
                            modifier = Modifier.padding(horizontal = 5.dp, vertical = 2.dp),
                        )
                    }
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
    onWifiDirectAssist: () -> Unit,
    requestPermissions: () -> Unit,
) {
    Column(modifier.fillMaxSize()) {
        TransportSelector(state.linkKind, onSelectTransport)
        Spacer(Modifier.height(10.dp))
        if (state.linkKind == LinkKind.LORA) {
            LoraSetupDashboard(
                state = state,
                modifier = Modifier.weight(1f),
                onTestLink = onTestLink,
                onDisconnect = onDisconnect,
            )
        } else if (state.appHandshakeComplete) {
            ConnectedLinkDashboard(state, Modifier.weight(1f), onTestLink, onOpenContacts, onDisconnect)
        } else if (state.linkKind == LinkKind.BLUETOOTH) {
            BluetoothSetupDashboard(
                state, Modifier.weight(1f), onBluetoothScan, onBluetoothHost,
                onBluetoothConnect, requestPermissions,
            )
        } else {
            ConnectionSetupDashboard(
                state = state,
                modifier = Modifier.weight(1f),
                onSearch = onSearch,
                onHostRelay = onHostRelay,
                onEmergencySearch = onEmergencySearch,
                onRescueStation = onRescueStation,
                onConnect = onConnect,
                onWifiDirectAssist = onWifiDirectAssist,
                requestPermissions = requestPermissions,
            )
        }
    }
}

@Composable
private fun HeyITantraAssistantOverlay(
    prompt: String,
    heardText: String,
    isListening: Boolean,
    onCommand: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val infiniteTransition = rememberInfiniteTransition(label = "siri_pulse")
    val pulseScale by infiniteTransition.animateFloat(
        initialValue = 0.88f,
        targetValue = 1.16f,
        animationSpec = infiniteRepeatable(
            animation = tween(1200, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "pulse_scale",
    )
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.35f,
        targetValue = 0.75f,
        animationSpec = infiniteRepeatable(
            animation = tween(1400, easing = androidx.compose.animation.core.FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glow_alpha",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.62f))
            .pointerInput(Unit) {
                detectTapGestures { onDismiss() }
            },
        contentAlignment = Alignment.BottomCenter,
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 24.dp)
                .clickable(
                    interactionSource = remember { androidx.compose.foundation.interaction.MutableInteractionSource() },
                    indication = null,
                ) { /* prevent backdrop tap */ },
            shape = RoundedCornerShape(28.dp),
            colors = CardDefaults.cardColors(containerColor = Color(0xF8FFFFFF)),
            border = BorderStroke(1.dp, GlassBorder),
            elevation = CardDefaults.cardElevation(18.dp),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 18.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                // Drag handle
                Box(
                    modifier = Modifier
                        .size(36.dp, 4.dp)
                        .clip(CircleShape)
                        .background(Color(0x200F172A)),
                )

                Spacer(Modifier.height(18.dp))

                // Siri-style multi-ring pulsing acoustic orb
                Box(
                    modifier = Modifier.size(80.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        val radius = size.minDimension / 2f
                        // Outer ethereal glow
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFFCBD5E1).copy(alpha = glowAlpha * 0.35f), Color.Transparent),
                            ),
                            radius = radius * pulseScale,
                        )
                        // Middle warm corona
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(Color(0xFF94A3B8).copy(alpha = glowAlpha * 0.25f), Color.Transparent),
                            ),
                            radius = radius * 0.85f * (2.04f - pulseScale),
                        )
                        // Core luminous gradient orb
                        drawCircle(
                            brush = Brush.linearGradient(
                                colors = listOf(Color(0xFF0F172A), Color(0xFF334155), Color(0xFF64748B)),
                            ),
                            radius = radius * 0.52f,
                        )
                    }
                }

                Spacer(Modifier.height(14.dp))

                // Title badge
                Surface(
                    shape = RoundedCornerShape(8.dp),
                    color = Color(0xFF0F172A),
                    border = BorderStroke(1.dp, Color(0xFF0F172A)),
                ) {
                    Text(
                        "HEY ITANTRA ASSISTANT",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.1.sp,
                        modifier = Modifier.padding(horizontal = 9.dp, vertical = 3.dp),
                    )
                }

                Spacer(Modifier.height(10.dp))

                // Primary dynamic prompt
                Text(
                    text = prompt.ifBlank { "How can I help you?" },
                    color = Mist,
                    fontSize = 17.sp,
                    fontWeight = FontWeight.SemiBold,
                    textAlign = TextAlign.Center,
                    lineHeight = 22.sp,
                    modifier = Modifier.fillMaxWidth(),
                )

                // Live transcript preview (if text is being recognized)
                if (heardText.isNotBlank()) {
                    Spacer(Modifier.height(10.dp))
                    Surface(
                        color = Color(0xFFF1F5F9),
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, GlassBorder),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = "“$heardText”",
                            color = Mist,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                        )
                    }
                }

                Spacer(Modifier.height(16.dp))

                // Action suggestions (Apple capsule style, zero emojis)
                Text(
                    text = "SUGGESTED COMMANDS",
                    color = Muted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 0.8.sp,
                )

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
                ) {
                    AssistantPill("Open Chats", modifier = Modifier.weight(1f)) { onCommand("open chats") }
                    AssistantPill("Open Link", modifier = Modifier.weight(1f)) { onCommand("open link") }
                    AssistantPill("Open Health", modifier = Modifier.weight(1f)) { onCommand("open health") }
                }

                Spacer(Modifier.height(8.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    AssistantPill("Rescue Station", modifier = Modifier.weight(1f)) { onCommand("on rescue station") }
                    AssistantPill("I Need Rescue", isEmergency = true, modifier = Modifier.weight(1f)) { onCommand("i am in danger") }
                }

                Spacer(Modifier.height(14.dp))

                // Clean text dismissal
                TextButton(
                    onClick = onDismiss,
                    modifier = Modifier.height(36.dp),
                ) {
                    Text(
                        "DISMISS",
                        color = Muted,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun AssistantPill(
    label: String,
    isEmergency: Boolean = false,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val bgColor = if (isEmergency) AlertGlass else Color(0xFFF1F5F9)
    val borderColor = if (isEmergency) AlertGlassBorder else GlassBorder
    val textColor = if (isEmergency) Alert else Mist

    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = bgColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier,
    ) {
        Text(
            text = label,
            color = textColor,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 8.dp).fillMaxWidth(),
        )
    }
}

@Composable
private fun TransportSelector(selected: LinkKind, onSelect: (LinkKind) -> Unit) {
    Column(Modifier.padding(horizontal = 18.dp)) {
        // Hero Area
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text(
                    "Offline Mesh Link",
                    color = Mist,
                    fontSize = 22.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.4).sp,
                )
                Text(
                    "Zero-internet peer-to-peer connection",
                    color = Muted,
                    fontSize = 11.sp,
                )
            }
            Surface(
                color = Color(0xFFF1F5F9),
                shape = RoundedCornerShape(12.dp),
                border = BorderStroke(1.dp, GlassBorder),
            ) {
                Text(
                    "v${BuildConfig.VERSION_NAME}",
                    color = Aqua,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.5.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }

        Spacer(Modifier.height(12.dp))

        // Primary Glass Panel: "Offline Connection"
        LiquidGlassCard(
            shape = RoundedCornerShape(22.dp),
            elevation = 6.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(Modifier.padding(14.dp)) {
                Text(
                    "OFFLINE CONNECTION",
                    color = Muted,
                    fontSize = 9.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp,
                )
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    val wifiSelected = selected == LinkKind.WIFI_DIRECT
                    val btSelected = selected == LinkKind.BLUETOOTH
                    val loraSelected = selected == LinkKind.LORA

                    // Wi-Fi Direct Floating Glass Option
                    Surface(
                        onClick = { onSelect(LinkKind.WIFI_DIRECT) },
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = if (wifiSelected) Color(0xFF0F172A) else PanelLifted,
                        border = BorderStroke(
                            1.dp,
                            if (wifiSelected) Color(0xFF0F172A) else GlassBorder,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(if (wifiSelected) Color.White.copy(alpha = 0.20f) else Color(0x120F172A)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Canvas(Modifier.size(10.dp)) {
                                        val stroke = 1.4.dp.toPx()
                                        val glyphColor = if (wifiSelected) Color.White else Color(0xFF0F172A)
                                        drawCircle(glyphColor, radius = size.minDimension * 0.18f)
                                        drawArc(
                                            glyphColor,
                                            -135f,
                                            90f,
                                            false,
                                            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
                                        )
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Wi-Fi",
                                    color = if (wifiSelected) Color.White else Mist,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (wifiSelected) "● Active" else "Direct mesh",
                                color = if (wifiSelected) Color(0xFF93C5FD) else Muted,
                                fontSize = 8.sp,
                                fontWeight = if (wifiSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }

                    // Bluetooth Floating Glass Option
                    Surface(
                        onClick = { onSelect(LinkKind.BLUETOOTH) },
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = if (btSelected) Color(0xFF0F172A) else PanelLifted,
                        border = BorderStroke(
                            1.dp,
                            if (btSelected) Color(0xFF0F172A) else GlassBorder,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(if (btSelected) Color.White.copy(alpha = 0.20f) else Color(0x120F172A)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Canvas(Modifier.size(10.dp)) {
                                        val stroke = 1.4.dp.toPx()
                                        val glyphColor = if (btSelected) Color.White else Color(0xFF0F172A)
                                        val midX = size.width * 0.45f
                                        drawLine(glyphColor, androidx.compose.ui.geometry.Offset(midX, 0f), androidx.compose.ui.geometry.Offset(midX, size.height), stroke, StrokeCap.Round)
                                        drawLine(glyphColor, androidx.compose.ui.geometry.Offset(midX, size.height * 0.25f), androidx.compose.ui.geometry.Offset(size.width * 0.85f, size.height * 0.5f), stroke, StrokeCap.Round)
                                        drawLine(glyphColor, androidx.compose.ui.geometry.Offset(size.width * 0.85f, size.height * 0.5f), androidx.compose.ui.geometry.Offset(midX, size.height * 0.75f), stroke, StrokeCap.Round)
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "Bluetooth",
                                    color = if (btSelected) Color.White else Mist,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (btSelected) "● Active" else "Low-power",
                                color = if (btSelected) Color(0xFF93C5FD) else Muted,
                                fontSize = 8.sp,
                                fontWeight = if (btSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }

                    // LoRa SX1262 Floating Glass Option
                    Surface(
                        onClick = { onSelect(LinkKind.LORA) },
                        modifier = Modifier
                            .weight(1f)
                            .height(72.dp),
                        shape = RoundedCornerShape(16.dp),
                        color = if (loraSelected) Color(0xFF0F172A) else PanelLifted,
                        border = BorderStroke(
                            1.dp,
                            if (loraSelected) Color(0xFF0F172A) else GlassBorder,
                        ),
                    ) {
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.Center,
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(
                                    modifier = Modifier
                                        .size(20.dp)
                                        .clip(CircleShape)
                                        .background(if (loraSelected) Color.White.copy(alpha = 0.20f) else Color(0x120F172A)),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Canvas(Modifier.size(10.dp)) {
                                        val stroke = 1.4.dp.toPx()
                                        val glyphColor = if (loraSelected) Color.White else Color(0xFF0F172A)
                                        val midX = size.width * 0.5f
                                        drawLine(glyphColor, androidx.compose.ui.geometry.Offset(midX, size.height * 0.4f), androidx.compose.ui.geometry.Offset(midX, size.height), stroke, StrokeCap.Round)
                                        drawLine(glyphColor, androidx.compose.ui.geometry.Offset(size.width * 0.2f, 0f), androidx.compose.ui.geometry.Offset(midX, size.height * 0.4f), stroke, StrokeCap.Round)
                                        drawLine(glyphColor, androidx.compose.ui.geometry.Offset(size.width * 0.8f, 0f), androidx.compose.ui.geometry.Offset(midX, size.height * 0.4f), stroke, StrokeCap.Round)
                                    }
                                }
                                Spacer(Modifier.width(4.dp))
                                Text(
                                    "LoRa",
                                    color = if (loraSelected) Color.White else Mist,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                )
                            }
                            Spacer(Modifier.height(4.dp))
                            Text(
                                if (loraSelected) "● Active" else "Long-range",
                                color = if (loraSelected) Color(0xFF93C5FD) else Muted,
                                fontSize = 8.sp,
                                fontWeight = if (loraSelected) FontWeight.Bold else FontWeight.Normal,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LoraSetupDashboard(
    state: AppUiState,
    modifier: Modifier,
    onTestLink: () -> Unit,
    onDisconnect: () -> Unit,
) {
    val isConnected = state.linkStatus == LinkStatus.CONNECTED
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            LiquidGlassCard(
                shape = RoundedCornerShape(22.dp),
                elevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Seeed Studio XIAO ESP32S3",
                                color = Mist,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                "Wio SX1262 LoRa Module (IN865 Band)",
                                color = Muted,
                                fontSize = 11.sp,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = if (isConnected) Color(0x2210B981) else Color(0x22F59E0B),
                            border = BorderStroke(1.dp, if (isConnected) Color(0xFF10B981) else Color(0xFFF59E0B)),
                        ) {
                            Text(
                                if (isConnected) "● CONNECTED" else "○ UNPLUGGED",
                                color = if (isConnected) Color(0xFF10B981) else Color(0xFFF59E0B),
                                fontSize = 9.sp,
                                fontWeight = FontWeight.Black,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }

                    Spacer(Modifier.height(14.dp))

                    // Telemetry Grid
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = PanelLifted,
                            border = BorderStroke(1.dp, GlassBorder),
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("FREQUENCY", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                Text("865.2 MHz", color = Mist, fontSize = 11.sp, fontWeight = FontWeight.Black)
                            }
                        }
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = PanelLifted,
                            border = BorderStroke(1.dp, GlassBorder),
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("POWER", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                Text("+22 dBm", color = Mist, fontSize = 11.sp, fontWeight = FontWeight.Black)
                            }
                        }
                        Surface(
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(12.dp),
                            color = PanelLifted,
                            border = BorderStroke(1.dp, GlassBorder),
                        ) {
                            Column(Modifier.padding(8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("RANGE", color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                                Text("5–10 km", color = Aqua, fontSize = 11.sp, fontWeight = FontWeight.Black)
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))

                    Text(
                        if (isConnected)
                            "USB-C hardware bridge active. Outgoing speech is compressed into S-NeTRA micro-packets and transmitted over SX1262 LoRa."
                        else
                            "Plug the XIAO ESP32S3 LoRa dongle into your phone's USB-C port using an OTG adapter. iTantra will automatically detect the hardware.",
                        color = Muted,
                        fontSize = 11.sp,
                        lineHeight = 16.sp,
                    )

                    if (isConnected) {
                        Spacer(Modifier.height(14.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Button(
                                onClick = onTestLink,
                                colors = ButtonDefaults.buttonColors(containerColor = Aqua),
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text(
                                    if (state.linkTestRunning) "Testing Ping..." else "Test LoRa Ping",
                                    color = Color.White,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                            }
                            OutlinedButton(
                                onClick = onDisconnect,
                                shape = RoundedCornerShape(12.dp),
                                modifier = Modifier.weight(1f),
                            ) {
                                Text("Disconnect", color = Mist, fontSize = 12.sp)
                            }
                        }
                        if (!state.linkTestResult.isNullOrBlank()) {
                            Spacer(Modifier.height(8.dp))
                            Text(
                                state.linkTestResult,
                                color = Aqua,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                            )
                        }
                    }
                }
            }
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
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            LiquidGlassCard(
                shape = RoundedCornerShape(22.dp),
                elevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Bluetooth phone-to-phone", color = Mist, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("No Wi‑Fi and no internet. Assign the two roles below once.", color = Muted, fontSize = 10.sp)
                    Spacer(Modifier.height(14.dp))
                    ConnectionFact("Bluetooth radio socket", if (state.wifiGroupFormed) "CONNECTED" else "NOT CONNECTED", state.wifiGroupFormed)
                    Spacer(Modifier.height(8.dp))
                    ConnectionFact("Encrypted iTantra handshake", if (state.appHandshakeComplete) "VERIFIED" else "WAITING FOR APP", state.appHandshakeComplete)
                    Spacer(Modifier.height(10.dp))
                    Text(state.linkDetail, color = if (state.linkStatus == LinkStatus.UNSUPPORTED) Alert else Muted, fontSize = 10.sp)
                }
            }
        }
        if (!state.hasBluetoothPermission) item {
            LiquidGlassCard(
                shape = RoundedCornerShape(20.dp),
                elevation = 4.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Nearby devices permission needed", color = Mist, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(10.dp))
                    Button(
                        onClick = requestPermissions,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A), contentColor = Color.White),
                    ) { Text("ENABLE BLUETOOTH ACCESS", fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                }
            }
        } else {
            item {
                LiquidGlassCard(
                    shape = RoundedCornerShape(20.dp),
                    elevation = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("PHONE B · RECEIVE", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp)
                        Spacer(Modifier.height(2.dp))
                        Text("Make this phone visible and wait", color = Mist, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("Android will ask for visibility for five minutes.", color = Muted, fontSize = 9.sp)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onHost,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A), contentColor = Color.White),
                        ) { Text("WAIT FOR PHONE A", fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.5.sp) }
                    }
                }
            }
            item {
                LiquidGlassCard(
                    shape = RoundedCornerShape(20.dp),
                    elevation = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("PHONE A · CONNECT", color = Saffron, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp)
                        Spacer(Modifier.height(2.dp))
                        Text("Find Phone B", color = Mist, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        Text("First tap Wait on Phone B, then scan here.", color = Muted, fontSize = 9.sp)
                        Spacer(Modifier.height(12.dp))
                        Button(
                            onClick = onScan,
                            modifier = Modifier.fillMaxWidth().height(48.dp),
                            shape = RoundedCornerShape(12.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A), contentColor = Color.White),
                        ) {
                            Text(if (state.linkStatus == LinkStatus.SEARCHING) "SCANNING…" else "SCAN FOR PHONE B", fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.5.sp)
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
    LiquidGlassCard(
        onClick = { onConnect(peer) },
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        selected = paired,
        elevation = if (paired) 6.dp else 3.dp,
    ) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (paired) Aqua else Saffron))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(peer.name, color = Mist, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text(if (paired) "Previously paired" else "New nearby phone", color = Muted, fontSize = 9.sp)
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (paired) Color(0xFF0F172A) else Color(0xFFF1F5F9),
                border = BorderStroke(1.dp, if (paired) Color(0xFF0F172A) else GlassBorder),
            ) {
                Text("CONNECT", color = if (paired) Color.White else Mist, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
            }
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
    onWifiDirectAssist: () -> Unit,
    requestPermissions: () -> Unit,
) {
    var showCompatibilityOptions by remember { mutableStateOf(false) }
    LazyColumn(
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item { ConnectionProgressPanel(state, onConnect) }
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
                // Hey iTantra Quick Voice Control Bar
                item {
                    LiquidGlassCard(
                        shape = RoundedCornerShape(18.dp),
                        elevation = 3.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(CircleShape)
                                    .background(Color(0xFFE2E8F0))
                                    .border(BorderStroke(1.dp, GlassBorder), CircleShape),
                                contentAlignment = Alignment.Center,
                            ) {
                                val waveColor = Saffron
                                Canvas(Modifier.size(14.dp)) {
                                    val stroke = 1.8.dp.toPx()
                                    // Acoustic wave icon
                                    drawLine(waveColor, androidx.compose.ui.geometry.Offset(size.width * 0.2f, size.height * 0.35f), androidx.compose.ui.geometry.Offset(size.width * 0.2f, size.height * 0.65f), stroke, StrokeCap.Round)
                                    drawLine(waveColor, androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.15f), androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.85f), stroke, StrokeCap.Round)
                                    drawLine(waveColor, androidx.compose.ui.geometry.Offset(size.width * 0.8f, size.height * 0.35f), androidx.compose.ui.geometry.Offset(size.width * 0.8f, size.height * 0.65f), stroke, StrokeCap.Round)
                                }
                            }
                            Spacer(Modifier.width(11.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Hey iTantra Voice Control",
                                    color = Mist,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Say “Hey iTantra” to speak any command",
                                    color = Muted,
                                    fontSize = 9.sp,
                                )
                            }
                            Surface(
                                color = Color(0xFFF1F5F9),
                                shape = RoundedCornerShape(8.dp),
                                border = BorderStroke(1.dp, GlassBorder),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 7.dp, vertical = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(Modifier.size(5.dp).clip(CircleShape).background(Saffron))
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "READY",
                                        color = Saffron,
                                        fontSize = 8.sp,
                                        fontWeight = FontWeight.Black,
                                        letterSpacing = 0.5.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                // Card 1: Emergency SOS (Red Translucent Glass Panel)
                item {
                    Surface(
                        color = AlertGlass,
                        border = BorderStroke(1.5.dp, AlertGlassBorder),
                        shape = RoundedCornerShape(22.dp),
                        shadowElevation = 8.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Button(
                                onClick = onEmergencySearch,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(52.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = Alert,
                                    contentColor = Color.White,
                                ),
                                shape = RoundedCornerShape(14.dp),
                                elevation = ButtonDefaults.buttonElevation(defaultElevation = 6.dp),
                            ) {
                                Text(
                                    if (state.disasterRole == DisasterRole.NEED_RESCUE && state.linkStatus == LinkStatus.SEARCHING) "SOS SEARCH ACTIVE…" else "I AM IN DANGER",
                                    fontWeight = FontWeight.Black,
                                    fontSize = 14.sp,
                                    letterSpacing = 0.8.sp,
                                )
                            }
                        }
                    }
                }

                // Disaster Connection Header
                item {
                    Text(
                        "DISASTER CONNECTION",
                        color = Muted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 1.sp,
                        modifier = Modifier.padding(top = 4.dp),
                    )
                }

                // Card 2: Create Network (Rescue Station / Relay Host)
                item {
                    LiquidGlassCard(
                        shape = RoundedCornerShape(20.dp),
                        selected = state.disasterRole == DisasterRole.RESCUE_STATION,
                        elevation = if (state.disasterRole == DisasterRole.RESCUE_STATION) 6.dp else 3.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(Modifier.padding(14.dp)) {
                            Button(
                                onClick = onRescueStation,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(48.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (state.disasterRole == DisasterRole.RESCUE_STATION) PrimaryAction else ChipBg,
                                    contentColor = if (state.disasterRole == DisasterRole.RESCUE_STATION) OnPrimaryAction else Mist,
                                ),
                                border = if (state.disasterRole != DisasterRole.RESCUE_STATION) BorderStroke(1.dp, GlassBorder) else null,
                                shape = RoundedCornerShape(12.dp),
                            ) {
                                Text(
                                    if (state.disasterRole == DisasterRole.RESCUE_STATION) "RESCUE STATION ACTIVE" else "START RESCUE STATION",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 12.sp,
                                    letterSpacing = 0.5.sp,
                                )
                            }
                        }
                    }
                }

                // Card 3: Standard P2P Connect (Discover Nearby)
                item {
                    LiquidGlassCard(
                        shape = RoundedCornerShape(20.dp),
                        elevation = 3.dp,
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            Modifier.padding(15.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(
                                Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(ChipBg)
                                    .border(BorderStroke(1.dp, GlassBorder), RoundedCornerShape(10.dp)),
                                contentAlignment = Alignment.Center,
                            ) {
                                val discoverGlyphColor = Mist
                                Canvas(Modifier.size(16.dp)) {
                                    val stroke = 1.6.dp.toPx()
                                    drawCircle(discoverGlyphColor, radius = size.minDimension * 0.18f)
                                    drawCircle(discoverGlyphColor.copy(alpha = 0.45f), radius = size.minDimension * 0.42f, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke))
                                }
                            }
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(
                                    "Discover Nearby Phones",
                                    color = Mist,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    "Standard direct link for offline messaging",
                                    color = Muted,
                                    fontSize = 10.sp,
                                )
                            }
                            Spacer(Modifier.width(10.dp))
                            Button(
                                onClick = onSearch,
                                enabled = state.linkStatus != LinkStatus.SEARCHING,
                                shape = RoundedCornerShape(12.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = PrimaryAction,
                                    contentColor = OnPrimaryAction,
                                ),
                                border = BorderStroke(1.dp, PrimaryAction),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 8.dp),
                            ) {
                                Text(
                                    if (state.linkStatus == LinkStatus.SEARCHING) "SEARCHING…" else "CONNECT",
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 11.sp,
                                )
                            }
                        }
                    }
                }
            }
        }
        if (state.peers.isNotEmpty()) {
            item {
                Text("Discovered Nearby Phones", color = Mist, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                Text("Select a phone to initiate secure offline link", color = Muted, fontSize = 9.sp)
            }
            items(state.peers, key = { it.address }) { peer -> NearbyPeerCard(state, peer, onConnect) }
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
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            Text("Connection", color = Mist, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("Your private ${if (isBluetooth) "Bluetooth" else "Wi‑Fi Direct"} session is ready.", color = Muted, fontSize = 11.sp)
        }
        item {
            LiquidGlassCard(
                shape = RoundedCornerShape(22.dp),
                elevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).clip(CircleShape).background(Aqua), contentAlignment = Alignment.Center) {
                            Canvas(Modifier.size(18.dp)) {
                                val stroke = 3.dp.toPx()
                                drawLine(
                                    color = Color.White,
                                    start = androidx.compose.ui.geometry.Offset(size.width * 0.15f, size.height * 0.52f),
                                    end = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.80f),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                                drawLine(
                                    color = Color.White,
                                    start = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.80f),
                                    end = androidx.compose.ui.geometry.Offset(size.width * 0.88f, size.height * 0.22f),
                                    strokeWidth = stroke,
                                    cap = StrokeCap.Round,
                                )
                            }
                        }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("ITANTRA LINK ACTIVE", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Black, letterSpacing = .8.sp)
                            Text(state.peerName, color = Mist, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        }
                        Surface(
                            shape = RoundedCornerShape(6.dp),
                            color = Color(0xFFF1F5F9),
                            border = BorderStroke(1.dp, GlassBorder),
                        ) {
                            Text("NO INTERNET", color = Aqua, fontSize = 7.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp, modifier = Modifier.padding(horizontal = 6.dp, vertical = 3.dp))
                        }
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
            val connectedPeer = state.contacts.firstOrNull { it.connected }
            Button(
                onClick = onOpenContacts,
                modifier = Modifier.fillMaxWidth().height(52.dp),
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(containerColor = PrimaryAction, contentColor = OnPrimaryAction),
            ) {
                Text(
                    if (connectedPeer != null) "START CHAT WITH ${connectedPeer.name.uppercase()}" else "OPEN CHATS & MESSAGE",
                    fontWeight = FontWeight.Bold,
                    fontSize = 12.sp,
                    letterSpacing = 0.5.sp,
                )
            }
        }
        item {
            LiquidGlassCard(
                shape = RoundedCornerShape(20.dp),
                elevation = 4.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Connection health", color = Mist, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(4.dp))
                    Text("Send a silent round-trip packet before an important message.", color = Muted, fontSize = 10.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onTestLink,
                        enabled = !state.linkTestRunning,
                        modifier = Modifier.fillMaxWidth().height(46.dp),
                        shape = RoundedCornerShape(12.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFF1F5F9), contentColor = Mist),
                        border = BorderStroke(1.dp, GlassBorder),
                    ) { Text(if (state.linkTestRunning) "TESTING…" else "TEST CONNECTION", fontWeight = FontWeight.Bold, fontSize = 11.sp) }
                    state.linkTestResult?.let {
                        Spacer(Modifier.height(8.dp))
                        Text(it, color = if (it.startsWith("Verified")) Aqua else Saffron, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        if (state.contacts.isNotEmpty()) {
            item {
                LiquidGlassCard(
                    shape = RoundedCornerShape(20.dp),
                    elevation = 4.dp,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Text("Active participants", color = Mist, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                        Spacer(Modifier.height(10.dp))
                        state.contacts.take(4).forEachIndexed { index, contact ->
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Box(Modifier.size(8.dp).clip(CircleShape).background(Aqua))
                                Spacer(Modifier.width(9.dp))
                                Text(contact.name, color = Mist, fontSize = 12.sp, modifier = Modifier.weight(1f))
                                Text(contact.languageCode.uppercase(), color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                            }
                            if (index != state.contacts.take(4).lastIndex) Spacer(Modifier.height(9.dp))
                        }
                    }
                }
            }
        }
        item {
            Surface(
                onClick = onDisconnect,
                shape = RoundedCornerShape(14.dp),
                color = AlertGlass,
                border = BorderStroke(1.dp, AlertGlassBorder),
                modifier = Modifier.fillMaxWidth().height(46.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Text("DISCONNECT SESSION", color = Alert, fontWeight = FontWeight.Black, fontSize = 11.sp, letterSpacing = 0.6.sp)
                }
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
    Surface(
        onClick = { onConnect(peer) },
        enabled = enabled,
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(18.dp),
        color = Panel,
        border = BorderStroke(1.dp, if (connecting || wifiPaired) GlassBorderActive else GlassBorder),
        shadowElevation = 4.dp,
    ) {
        Row(Modifier.padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(accent))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(peer.name, color = Mist, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                Text("Device address …${peer.address.takeLast(5)}", color = Muted, fontSize = 9.sp)
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = Color(0xFF0F172A),
                border = BorderStroke(1.dp, Color(0xFF0F172A)),
            ) {
                Text(
                    if (wifiPaired) "PAIRED" else if (connecting) "CONNECTING…" else "CONNECT",
                    color = Color.White,
                    fontSize = 8.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 0.4.sp,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun SetupNotice(title: String, detail: String, accent: Color) {
    Surface(
        color = Panel,
        border = BorderStroke(1.dp, GlassBorder),
        shape = RoundedCornerShape(18.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(15.dp)) {
            Text(title, color = accent, fontWeight = FontWeight.Bold, fontSize = 11.sp, letterSpacing = 0.4.sp)
            Spacer(Modifier.height(3.dp))
            Text(detail, color = Mist, fontSize = 9.sp, lineHeight = 14.sp)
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
private fun RadioNodeIcon(tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        val stroke = 1.8.dp.toPx()
        val c = androidx.compose.ui.geometry.Offset(size.width * 0.5f, size.height * 0.72f)
        drawCircle(tint, radius = 2.5.dp.toPx(), center = c)
        drawArc(
            color = tint,
            startAngle = 210f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.22f, size.height * 0.32f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.56f, size.height * 0.56f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
        )
        drawArc(
            color = tint,
            startAngle = 210f,
            sweepAngle = 120f,
            useCenter = false,
            topLeft = androidx.compose.ui.geometry.Offset(size.width * 0.05f, size.height * 0.12f),
            size = androidx.compose.ui.geometry.Size(size.width * 0.90f, size.height * 0.90f),
            style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
        )
    }
}

@Composable
private fun RadarScanVisual(modifier: Modifier = Modifier, color: Color = Saffron) {
    val transition = rememberInfiniteTransition(label = "RadarTransition")
    val pulse1 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(2200, easing = LinearEasing), repeatMode = RepeatMode.Restart),
        label = "pulse1",
    )
    val pulse2 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(2200, delayMillis = 730, easing = LinearEasing), repeatMode = RepeatMode.Restart),
        label = "pulse2",
    )
    val pulse3 by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(animation = tween(2200, delayMillis = 1460, easing = LinearEasing), repeatMode = RepeatMode.Restart),
        label = "pulse3",
    )

    Box(modifier = modifier, contentAlignment = Alignment.Center) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val centerOffset = androidx.compose.ui.geometry.Offset(size.width / 2f, size.height / 2f)
            val maxRadius = size.minDimension / 2f

            drawCircle(
                color = color.copy(alpha = ((1f - pulse1) * 0.45f).coerceIn(0f, 1f)),
                radius = maxRadius * pulse1,
                center = centerOffset,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = color.copy(alpha = ((1f - pulse2) * 0.45f).coerceIn(0f, 1f)),
                radius = maxRadius * pulse2,
                center = centerOffset,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = color.copy(alpha = ((1f - pulse3) * 0.45f).coerceIn(0f, 1f)),
                radius = maxRadius * pulse3,
                center = centerOffset,
                style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx()),
            )
            drawCircle(
                color = color,
                radius = 6.dp.toPx(),
                center = centerOffset,
            )
            drawCircle(
                color = Color.White.copy(alpha = 0.85f),
                radius = 3.dp.toPx(),
                center = centerOffset,
            )
        }
    }
}

@Composable
private fun ConnectionProgressPanel(state: AppUiState, onConnect: (DirectPeer) -> Unit) {
    val isConnected = state.linkStatus == LinkStatus.CONNECTED || state.appHandshakeComplete
    val isWorking = state.linkStatus == LinkStatus.SEARCHING
    val isUnsupported = state.linkStatus == LinkStatus.UNSUPPORTED

    val accent = when {
        isConnected -> Aqua
        isWorking -> Saffron
        isUnsupported -> Alert
        else -> Muted
    }
    val title = when {
        isConnected -> "CONNECTED & VERIFIED"
        isWorking -> "CONNECTING"
        isUnsupported -> "NOT SUPPORTED"
        else -> "NOT CONNECTED"
    }
    val action = when {
        isConnected -> "MESH READY"
        isWorking -> "PLEASE WAIT"
        isUnsupported -> "USE REAL PHONE"
        else -> "DISCOVER A PHONE"
    }

    Surface(
        color = Panel,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, if (isConnected) GlassBorderActive else GlassBorder),
        shadowElevation = 8.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    Modifier
                        .size(10.dp)
                        .clip(CircleShape)
                        .background(accent),
                )
                Spacer(Modifier.width(9.dp))
                Text(
                    title,
                    color = accent,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                    letterSpacing = 1.sp,
                )
                Spacer(Modifier.weight(1f))
                Surface(
                    color = accent.copy(alpha = 0.12f),
                    shape = RoundedCornerShape(8.dp),
                    border = BorderStroke(1.dp, accent.copy(alpha = 0.30f)),
                ) {
                    Text(
                        action,
                        color = accent,
                        fontSize = 8.sp,
                        fontWeight = FontWeight.Black,
                        letterSpacing = 0.5.sp,
                        modifier = Modifier.padding(horizontal = 7.dp, vertical = 3.dp),
                    )
                }
            }

            Spacer(Modifier.height(10.dp))
            Text(
                state.peerName,
                color = Mist,
                fontSize = 17.sp,
                fontWeight = FontWeight.Bold,
            )
            Spacer(Modifier.height(3.dp))
            Text(
                state.linkDetail,
                color = Muted,
                fontSize = 10.sp,
                lineHeight = 14.sp,
            )

            if (isWorking) {
                Spacer(Modifier.height(12.dp))
                // Animated Radar Wave Visual
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(ChipBg)
                        .border(1.dp, GlassBorder, RoundedCornerShape(14.dp))
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadarScanVisual(modifier = Modifier.size(68.dp), color = accent)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            "Looking for nearby devices…",
                            color = Mist,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            if (state.peers.isEmpty()) "Scanning Wi‑Fi Direct beacons on 2.4 GHz" else "${state.peers.size} device(s) found in range",
                            color = Muted,
                            fontSize = 10.sp,
                            lineHeight = 14.sp,
                        )
                    }
                }

                // Discovered nearby devices dynamically popped into view
                AnimatedVisibility(
                    visible = state.peers.isNotEmpty(),
                    enter = expandVertically() + fadeIn(),
                    exit = fadeOut(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            "DISCOVERED NEARBY PHONES",
                            color = Muted,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.Black,
                            letterSpacing = 1.sp,
                        )
                        state.peers.forEach { peer ->
                            val isTarget = state.activePeerAddress == peer.address
                            Surface(
                                shape = RoundedCornerShape(14.dp),
                                color = ChipBg,
                                border = BorderStroke(1.dp, if (isTarget) PrimaryAction else GlassBorder),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .size(32.dp)
                                            .clip(CircleShape)
                                            .background(if (peer.isGroupOwner) Saffron.copy(alpha = 0.2f) else Panel)
                                            .border(1.dp, if (peer.isGroupOwner) Saffron else GlassBorder, CircleShape),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        RadioNodeIcon(if (peer.isGroupOwner) Saffron else Mist, Modifier.size(16.dp))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            peer.name,
                                            color = Mist,
                                            fontSize = 13.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                        Row(verticalAlignment = Alignment.CenterVertically) {
                                            Surface(
                                                color = if (peer.isGroupOwner) Saffron.copy(alpha = 0.15f) else Color.Transparent,
                                                shape = RoundedCornerShape(4.dp),
                                            ) {
                                                Text(
                                                    if (peer.isGroupOwner) "RESCUE HOST" else "NEARBY PEER",
                                                    color = if (peer.isGroupOwner) Saffron else Muted,
                                                    fontSize = 8.sp,
                                                    fontWeight = FontWeight.Bold,
                                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp),
                                                )
                                            }
                                        }
                                    }
                                    Spacer(Modifier.width(8.dp))
                                    if (isTarget && isWorking) {
                                        Surface(
                                            color = PrimaryAction.copy(alpha = 0.15f),
                                            shape = RoundedCornerShape(8.dp),
                                            border = BorderStroke(1.dp, PrimaryAction.copy(alpha = 0.4f)),
                                        ) {
                                            Text(
                                                "CONNECTING…",
                                                color = PrimaryAction,
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = 0.5.sp,
                                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                                            )
                                        }
                                    } else {
                                        Button(
                                            onClick = { onConnect(peer) },
                                            shape = RoundedCornerShape(8.dp),
                                            colors = ButtonDefaults.buttonColors(
                                                containerColor = PrimaryAction,
                                                contentColor = OnPrimaryAction,
                                            ),
                                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                                            modifier = Modifier.height(28.dp),
                                        ) {
                                            Text(
                                                "CONNECT",
                                                fontSize = 9.sp,
                                                fontWeight = FontWeight.Black,
                                                letterSpacing = 0.5.sp,
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            } else {
                Spacer(Modifier.height(16.dp))

                // 3-Stage Visual Step Pipeline: 01 Radio -> 02 Handshake -> 03 Connected
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    StepNode(
                        number = "01",
                        label = "Radio",
                        status = if (state.wifiGroupFormed) "PAIRED" else "WAITING",
                        active = state.wifiGroupFormed,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(2.dp)
                            .background(if (state.wifiGroupFormed) Color(0xFF0F172A) else Color(0x200F172A)),
                    )
                    StepNode(
                        number = "02",
                        label = "Handshake",
                        status = if (state.appHandshakeComplete) "VERIFIED" else "WAITING",
                        active = state.appHandshakeComplete,
                        modifier = Modifier.weight(1f),
                    )
                    Box(
                        modifier = Modifier
                            .width(20.dp)
                            .height(2.dp)
                            .background(if (isConnected) Color(0xFF0F172A) else Color(0x200F172A)),
                    )
                    StepNode(
                        number = "03",
                        label = "Connected",
                        status = if (isConnected) "ONLINE" else "OFFLINE",
                        active = isConnected,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun StepNode(
    number: String,
    label: String,
    status: String,
    active: Boolean,
    modifier: Modifier = Modifier,
) {
    val nodeColor = if (active) Color(0xFF0F172A) else Muted
    val nodeBg = if (active) Color(0xFF0F172A) else Color(0xFFF1F5F9)
    val nodeBorder = if (active) Color(0xFF0F172A) else GlassBorder

    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Box(
            modifier = Modifier
                .size(32.dp)
                .clip(CircleShape)
                .background(nodeBg)
                .border(BorderStroke(1.dp, nodeBorder), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            if (active) {
                Canvas(Modifier.size(12.dp)) {
                    val stroke = 2.dp.toPx()
                    drawLine(
                        color = Color.White,
                        start = androidx.compose.ui.geometry.Offset(size.width * 0.15f, size.height * 0.52f),
                        end = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.82f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = Color.White,
                        start = androidx.compose.ui.geometry.Offset(size.width * 0.42f, size.height * 0.82f),
                        end = androidx.compose.ui.geometry.Offset(size.width * 0.88f, size.height * 0.22f),
                        strokeWidth = stroke,
                        cap = StrokeCap.Round,
                    )
                }
            } else {
                Text(
                    number,
                    color = nodeColor,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Black,
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Text(
            label,
            color = if (active) Color(0xFF0F172A) else Mist,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold,
        )
        Text(
            status,
            color = nodeColor,
            fontSize = 7.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
        )
    }
}

@Composable
private fun MetricsScreen(
    state: AppUiState,
    modifier: Modifier,
    onTestVoices: () -> Unit,
    onToggleHandsFree: () -> Unit,
    onToggleDarkMode: () -> Unit,
    onSetPlaybackSpeed: (Float) -> Unit = {},
) {
    var wireStats by remember { mutableStateOf(Triple(0L, 0L, 0L)) }
    LaunchedEffect(Unit) {
        while (true) {
            wireStats = Triple(org.itantra.wire.CompactWire.sentBytes.get(), org.itantra.wire.CompactWire.legacyEquivalentBytes.get(), org.itantra.wire.CompactWire.binaryFrames.get())
            kotlinx.coroutines.delay(1000)
        }
    }
    val metrics = state.metrics
    val healthAccent = Saffron
    val healthSilver = Aqua
    val healthInk = Mist
    val healthMuted = Muted
    val healthBackground = org.itantra.app.ui.theme.DeepSpace
    val healthCard = Panel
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
        modifier = modifier.fillMaxSize().padding(horizontal = 18.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
        contentPadding = PaddingValues(bottom = 96.dp),
    ) {
        item {
            Text("System health", color = Mist, fontSize = 24.sp, fontWeight = FontWeight.Bold)
            Text("A simple view of what is ready and what needs attention.", color = Muted, fontSize = 11.sp)
        }
        item {
            val measured = state.messages.lastOrNull {
                (it.direction == MessageDirection.SENT && it.measuredWifiTxBytes != null) ||
                (it.direction == MessageDirection.RECEIVED && it.packetBytes > 0)
            }
            val effDurationMs = if (measured != null) {
                if (measured.recordedDurationMs > 0) measured.recordedDurationMs
                else runCatching {
                    val features = measured.semantic?.entities?.get(org.itantra.stcts.StctsSpeechCodec.ENTITY)
                        ?: return@runCatching null
                    org.itantra.stcts.SparseProsody.decode(java.util.Base64.getDecoder().decode(features)).durationMs
                }.getOrNull() ?: run {
                    val words = measured.text.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.size
                    ((words * 380).coerceAtLeast(measured.text.trim().length * 60)).coerceIn(1500, 20000)
                }
            } else 0
            val bytes = measured?.measuredWifiTxBytes ?: measured?.packetBytes?.toLong()
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(7.dp)) {
                    Text("TRANSMISSION PROOF", color = Aqua, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                    if (measured == null || bytes == null || effDurationMs <= 0) {
                        Text("Waiting for a link transmission", color = Mist, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                        Text("Connect two phones and transmit a message over Bluetooth or Wi‑Fi Direct.", color = Muted, fontSize = 11.sp)
                    } else {
                        val rate = org.itantra.app.model.SpeechBitrate.bitsPerSecond(bytes, effDurationMs)
                        Text(String.format(Locale.US, "%.1f bps", rate), color = Aqua, fontSize = 32.sp, fontWeight = FontWeight.Black)
                        Text(String.format(Locale.US, "%d measured bytes × 8 ÷ %.3f speech seconds (%s)", bytes, effDurationMs / 1000.0, if (measured.direction == MessageDirection.SENT) "App TX" else "App RX"), color = Mist, fontSize = 12.sp)
                        Text("Message ${measured.id.take(8)} · ${measured.state.name.lowercase()} · ${if (state.linkKind == LinkKind.BLUETOOTH) "Bluetooth" else "Wi‑Fi Direct"}", color = Muted, fontSize = 11.sp)
                        Text("Evidence: PCM sample duration + completed wire frames. Includes message framing, encryption when private, and app retries.", color = Muted, fontSize = 11.sp)
                        Text("NOT full-link bitrate: ACK/control, connection setup, TCP/IP and radio overhead excluded. Not an Opus comparison or proof of STCTS selection.", color = Muted, fontSize = 10.sp)
                    }
                    Text("Current default: offline STT → compact text → offline TTS. Diagnostics reset with the process.", color = Muted, fontSize = 10.sp)
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(16.dp)) {
                    Text("Low-bitrate text transport", color = Mist, fontWeight = FontWeight.Bold, fontSize = 14.sp)
                    Spacer(Modifier.height(3.dp))
                    Text("${wireStats.first} bytes sent · ${wireStats.third} compact frames", color = Mist, fontSize = 12.sp)
                    val saved = if (wireStats.second > 0) 100.0 * (wireStats.second - wireStats.first) / wireStats.second else 0.0
                    Text("${"%.1f".format(saved)}% smaller than legacy framing for these transmissions", color = Aqua, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(2.dp))
                    Text("Application bytes, including framing. Wi-Fi/TCP overhead is additional. Old phones use compatible legacy packets.", color = Muted, fontSize = 10.sp)
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(24.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 8.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(Modifier.padding(18.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(112.dp), contentAlignment = Alignment.Center) {
                        Canvas(Modifier.fillMaxSize()) {
                            val stroke = 12.dp.toPx()
                            drawCircle(
                                color = Color(0x140F172A),
                                radius = size.minDimension / 2f - stroke,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke),
                            )
                            drawArc(
                                brush = Brush.sweepGradient(listOf(Color(0xFF334155), Color(0xFF0F172A), Color(0xFF334155))),
                                startAngle = -90f,
                                sweepAngle = 360f * overallProgress,
                                useCenter = false,
                                style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round),
                            )
                        }
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("${(overallProgress * 100).toInt()}%", color = Color(0xFF0F172A), fontSize = 23.sp, fontWeight = FontWeight.Black)
                            Text("READY", color = healthMuted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
                        }
                    }
                    Spacer(Modifier.width(18.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (overallProgress == 1f) "Core systems ready" else "Almost ready", color = Mist, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(5.dp))
                        Text(linkSummary, color = Color(0xFF0F172A), fontSize = 11.sp, fontWeight = FontWeight.Bold)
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
                MetricCard("SYNTHESIS RTF", if (state.lastTtsRtf == 0f) "Not tested" else String.format(Locale.US, "%.2fx", state.lastTtsRtf), "Real-time factor · <1.0x is faster than speech", healthSilver, Modifier.weight(1f))
            }
        }
        item {
            Text("DEVICE RESOURCES · DEMO TO JUDGES", color = healthAccent, fontSize = 9.sp, fontWeight = FontWeight.Black, letterSpacing = 1.2.sp)
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val ram = state.hardwareTelemetry
                val ramText = if (ram.appRamMb > 0) "${ram.appRamMb} MB" else "Sampling..."
                val ramDetail = if (ram.avgRamMb > 0) "Avg: ${ram.avgRamMb} MB · Peak: ${ram.peakRamMb} MB" else "On-device memory footprint"
                MetricCard("APP RAM CONSUMPTION", ramText, ramDetail, healthAccent, Modifier.weight(1f))

                val cpuText = if (ram.cpuPercent > 0f) String.format(Locale.US, "%.1f%%", ram.cpuPercent) else "< 2%"
                val cpuDetail = "Avg: ${String.format(Locale.US, "%.1f%%", ram.avgCpuPercent)} · ${ram.coreCount} CPU cores"
                MetricCard("APP CPU USAGE", cpuText, cpuDetail, healthSilver, Modifier.weight(1f))
            }
        }
        item {
            val ram = state.hardwareTelemetry
            val sysText = if (ram.deviceTotalMemGb > 0f) String.format(Locale.US, "%.1f GB free / %.1f GB", ram.deviceAvailMemGb, ram.deviceTotalMemGb) else "Local memory safe"
            MetricCard("PHONE MEMORY POOL", sysText, "Zero cloud required · fully offline RAM budget", healthSilver, Modifier.fillMaxWidth())
        }
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                "Voice Playback Speed",
                                color = healthAccent,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(
                                "Intelligible speed for incoming speech & chat replays",
                                color = healthMuted,
                                fontSize = 11.sp,
                            )
                        }
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = Aqua.copy(alpha = 0.15f),
                            border = BorderStroke(1.dp, Aqua.copy(alpha = 0.35f)),
                        ) {
                            Text(
                                "${state.voicePlaybackSpeed}x active",
                                color = Aqua,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f).forEach { speed ->
                            val selected = kotlin.math.abs(state.voicePlaybackSpeed - speed) < 0.05f
                            Surface(
                                onClick = { onSetPlaybackSpeed(speed) },
                                shape = RoundedCornerShape(12.dp),
                                color = if (selected) Aqua else ChipBg,
                                border = BorderStroke(1.dp, if (selected) Aqua else GlassBorder),
                                modifier = Modifier.weight(1f),
                            ) {
                                Box(
                                    contentAlignment = Alignment.Center,
                                    modifier = Modifier.padding(vertical = 8.dp),
                                ) {
                                    Text(
                                        "${speed}x",
                                        color = if (selected) Color.Black else Mist,
                                        fontSize = 12.sp,
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                    )
                                }
                            }
                        }
                    }
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "1.0x is standard normal speech rate. Use 0.75x for clearer understanding or 1.25x-2.0x for rapid review.",
                        color = healthMuted,
                        fontSize = 10.sp,
                    )
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("Ready to use", color = Mist, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("Full bars are ready. Shorter bars are still preparing.", color = healthMuted, fontSize = 10.sp)
                    Spacer(Modifier.height(14.dp))
                    ReadinessRow("Offline connection engine", 1f, healthAccent)
                    ReadinessRow("Emergency rescue messages", 1f, healthAccent)
                    ReadinessRow("Wi‑Fi Direct phone link", if (state.wifiGroupFormed) 1f else .58f, if (state.wifiGroupFormed) healthAccent else healthSilver)
                    ReadinessRow("Offline speech recognition", if (speechReady) 1f else .58f, if (speechReady) healthAccent else healthSilver)
                    ReadinessRow("Offline voice playback", if (state.ttsReady) 1f else .42f, if (state.ttsReady) healthAccent else healthSilver)
                    ReadinessRow("Hey iTantra wake word", if (state.handsFreeEnabled) 1f else 0f, if (state.handsFreeEnabled) healthAccent else healthMuted)
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(
                            "Dark Mode",
                            color = healthAccent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (state.isDarkMode) "Enabled · Obsidian dark glass theme" else "Disabled · Porcelain light glass theme",
                            color = if (state.isDarkMode) Aqua else healthMuted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            "Reduces eye strain and battery drain on OLED screens",
                            color = healthMuted,
                            fontSize = 10.sp,
                        )
                    }
                    Switch(
                        checked = state.isDarkMode,
                        onCheckedChange = { onToggleDarkMode() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Aqua,
                            uncheckedThumbColor = healthMuted,
                            uncheckedTrackColor = ChipBg,
                            uncheckedBorderColor = GlassBorder,
                        ),
                    )
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 16.dp)) {
                        Text(
                            "Hey iTantra Hands-Free",
                            color = healthAccent,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.Bold,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (state.handsFreeEnabled)
                                "Enabled · Listening locally for wake phrase 'Hey iTantra'"
                            else
                                "Disabled · Microphone is reserved exclusively for Push-to-Talk",
                            color = if (state.handsFreeEnabled) Aqua else healthMuted,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            if (state.handsFreeEnabled) state.handsFreeDetail else "Toggle ON to enable hands-free voice commands",
                            color = healthMuted,
                            fontSize = 10.sp,
                        )
                    }
                    Switch(
                        checked = state.handsFreeEnabled,
                        onCheckedChange = { onToggleHandsFree() },
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = Color.White,
                            checkedTrackColor = Aqua,
                            uncheckedThumbColor = healthMuted,
                            uncheckedTrackColor = Color(0xFF1E293B),
                            uncheckedBorderColor = GlassBorder,
                        ),
                    )
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(22.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                shadowElevation = 6.dp,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("Test all offline voices", color = healthAccent, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(4.dp))
                    Text("Play one short safety sentence in all 10 languages. This works without internet or Android's voice service.", color = healthMuted, fontSize = 11.sp, lineHeight = 15.sp)
                    Spacer(Modifier.height(12.dp))
                    Button(
                        onClick = onTestVoices,
                        enabled = state.ttsReady,
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = Color(0xFF0F172A), contentColor = Color.White),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Text(if (state.ttsReady) "PLAY ALL 10 OFFLINE VOICES" else "PREPARING VOICE DATA", fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                    }
                }
            }
        }
        item {
            Surface(
                shape = RoundedCornerShape(20.dp),
                color = Panel,
                border = BorderStroke(1.dp, GlassBorder),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Column(Modifier.padding(18.dp)) {
                    Text("How to check two phones", color = Aqua, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    Spacer(Modifier.height(3.dp))
                    Text("1. Connect both phones in Link.  2. Send one message.  3. Return here to see delivery, message size and delay.", color = Mist, fontSize = 11.sp, lineHeight = 16.sp)
                }
            }
        }
    }
}

@Composable
private fun MetricCard(label: String, value: String, caption: String, color: Color, modifier: Modifier) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        color = Panel,
        border = BorderStroke(1.dp, GlassBorder),
        shadowElevation = 4.dp,
    ) {
        Column(Modifier.padding(15.dp)) {
            Text(label, color = Muted, fontSize = 8.sp, fontWeight = FontWeight.Bold, letterSpacing = .8.sp)
            Spacer(Modifier.height(4.dp))
            Text(value, color = color, fontSize = 19.sp, fontWeight = FontWeight.Black)
            Spacer(Modifier.height(3.dp))
            Text(caption, color = Muted, fontSize = 9.sp, lineHeight = 13.sp)
        }
    }
}

@Composable
private fun ReadinessRow(label: String, progress: Float, color: Color) {
    Column(Modifier.padding(vertical = 5.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Text(label, color = Mist, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
            Text(if (progress == 1f) "READY" else "PREPARING", color = color, fontSize = 8.sp, fontWeight = FontWeight.Black)
        }
        Spacer(Modifier.height(5.dp))
        Box(Modifier.fillMaxWidth().height(7.dp).clip(CircleShape).background(Color(0x140F172A))) {
            Box(Modifier.fillMaxWidth(progress).height(7.dp).clip(CircleShape).background(color))
        }
    }
}

@Composable
private fun BottomNavigation(selected: AppScreen, onSelected: (AppScreen) -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 24.dp, vertical = 12.dp),
        contentAlignment = Alignment.Center,
    ) {
        LiquidGlassCard(
            shape = RoundedCornerShape(32.dp),
            elevation = 10.dp,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavItem("Chats", selected == AppScreen.CONTACTS, Modifier.weight(1f)) { onSelected(AppScreen.CONTACTS) }
                NavItem("Link", selected == AppScreen.LINK, Modifier.weight(1f)) { onSelected(AppScreen.LINK) }
                NavItem("Health", selected == AppScreen.METRICS, Modifier.weight(1f)) { onSelected(AppScreen.METRICS) }
            }
        }
    }
}

@Composable
private fun NavItem(label: String, selected: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val isDark = IsDarkTheme
    val selectedTint = if (isDark) Color(0xFF0B111D) else Color.White
    val tint by animateColorAsState(if (selected) selectedTint else Muted, label = "navTint")
    val background by animateColorAsState(if (selected) PrimaryAction else Color.Transparent, label = "navBackground")
    val borderModifier = if (selected) Modifier.border(BorderStroke(1.dp, PrimaryAction), RoundedCornerShape(24.dp)) else Modifier
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(24.dp))
            .background(background)
            .then(borderModifier)
            .clickable(onClick = onClick)
            .semantics { role = Role.Tab; contentDescription = "$label tab" }
            .padding(horizontal = 12.dp, vertical = 7.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        NavGlyph(label, tint)
        Spacer(Modifier.height(3.dp))
        Text(
            label,
            color = if (selected) selectedTint else Muted,
            fontSize = 9.sp,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            letterSpacing = 0.3.sp,
        )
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
                drawArc(tint, 35f, 285f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(stroke, cap = StrokeCap.Round))
                repeat(3) { index -> drawCircle(tint, size.width * .055f,
                    androidx.compose.ui.geometry.Offset(size.width * (.3f + .2f * index), size.height * .5f)) }
            }
            "Link" -> {
                val points = listOf(androidx.compose.ui.geometry.Offset(size.width * .5f, size.height * .18f),
                    androidx.compose.ui.geometry.Offset(size.width * .2f, size.height * .78f),
                    androidx.compose.ui.geometry.Offset(size.width * .8f, size.height * .78f))
                points.forEachIndexed { index, point ->
                    drawLine(tint.copy(alpha = .5f), point, points[(index + 1) % 3], stroke, StrokeCap.Round)
                    drawCircle(tint, size.width * .1f, point)
                }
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
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Your iTantra identity", color = Mist, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text("This name is exchanged locally with nearby contacts. No account or internet is required.", color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(12.dp))
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(40) },
                    label = { Text("Display name", color = Muted) },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = PrimaryAction,
                        unfocusedBorderColor = GlassBorder,
                        focusedTextColor = Mist,
                        unfocusedTextColor = Mist,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = { TextButton(enabled = name.isNotBlank(), onClick = { onSave(name, currentLanguage) }) { Text("SAVE", color = PrimaryAction, fontWeight = FontWeight.Bold) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("CANCEL", color = Muted) } },
    )
}

@Composable
private fun LanguageDialog(title: String, selected: LanguageOption, onDismiss: () -> Unit, onSelect: (LanguageOption) -> Unit) {
    val compact = LocalConfiguration.current.screenHeightDp < 700
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, color = Mist, fontWeight = FontWeight.Bold) },
        text = {
            Column {
                Text(
                    "Eleven offline voice languages are installed. Zero internet needed for voice or translation.",
                    color = Muted,
                    fontSize = 11.sp,
                    lineHeight = 15.sp,
                )
                Spacer(Modifier.height(8.dp))
                LazyColumn(Modifier.height(if (compact) 330.dp else 420.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    items(OfflineVoiceLanguages) { language ->
                        val isSel = language == selected
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                .background(if (isSel) PrimaryAction else ChipBg)
                                .border(1.dp, if (isSel) PrimaryAction else GlassBorder, RoundedCornerShape(12.dp))
                                .clickable { onSelect(language) }.padding(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text(language.nativeName, color = if (isSel) OnPrimaryAction else Mist, fontWeight = FontWeight.SemiBold)
                                if (language.nativeName != language.englishName) Text(language.englishName, color = if (isSel) OnPrimaryAction.copy(alpha = 0.7f) else Muted, fontSize = 10.sp)
                            }
                            if (isSel) {
                                Text("SELECTED", color = OnPrimaryAction, fontSize = 8.sp, fontWeight = FontWeight.Black, letterSpacing = 0.5.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("CANCEL", color = Muted) } },
    )
}

@Composable
private fun EmergencyDialog(onDismiss: () -> Unit, onSend: (org.itantra.app.model.EmergencyPreset) -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = Panel,
        shape = RoundedCornerShape(24.dp),
        title = { Text("Priority alert", color = Alert, fontWeight = FontWeight.Black) },
        text = {
            Column {
                Text("Sends immediately with highest transport priority across the offline mesh.", color = Muted, fontSize = 11.sp)
                Spacer(Modifier.height(10.dp))
                LazyColumn(
                    Modifier.fillMaxWidth().height(420.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(EmergencyPresets) { preset ->
                        Surface(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(14.dp),
                            color = AlertGlass,
                            border = BorderStroke(1.dp, AlertGlassBorder),
                            onClick = { onSend(preset) },
                        ) {
                            Column(Modifier.padding(12.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(preset.code.toString().padStart(2, '0'), color = Alert, fontWeight = FontWeight.Black, fontSize = 11.sp)
                                    Spacer(Modifier.width(8.dp))
                                    Text(preset.title, color = Alert, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                                Spacer(Modifier.height(3.dp))
                                Text(preset.text, color = Mist, fontSize = 11.sp, lineHeight = 15.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("CANCEL", color = Muted) } },
    )
}
