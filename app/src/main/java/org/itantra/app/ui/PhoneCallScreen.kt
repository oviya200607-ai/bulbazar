package org.itantra.app.ui

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import org.itantra.app.model.PhonePhase
import org.itantra.app.speech.AsrStatus
import org.itantra.app.ui.theme.*

/** Presentation only: actions delegate to the existing call session. */
@Composable
internal fun PhoneCallScreen(state: AppUiState, onAccept: () -> Unit, onMute: () -> Unit, onEnd: () -> Unit,
    onToggleSpeaker: () -> Unit = {},
    onSourceLanguage: () -> Unit = {}, onTargetLanguage: () -> Unit = {},
    onListeningLanguage: () -> Unit = {}) {
    val call = state.phoneCall
    val incoming = call.phase == PhonePhase.INCOMING
    val active = call.phase == PhonePhase.ACTIVE
    Dialog(onDismissRequest = {}, properties = DialogProperties(
        dismissOnBackPress = false, dismissOnClickOutside = false,
        usePlatformDefaultWidth = false, decorFitsSystemWindows = false,
    )) {
        BoxWithConstraints(Modifier.fillMaxSize().background(
            Brush.verticalGradient(listOf(DeepSpaceTop, DeepSpace, DeepSpaceBottom))
        ).systemBarsPadding()) {
            val minimumHeight = maxHeight
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).heightIn(min = minimumHeight).padding(28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.SpaceBetween,
            ) {
                Text("iTantra  ·  Private call", color = Muted, fontSize = 13.sp)
                Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(vertical = 32.dp)) {
                    Box(Modifier.size(112.dp).clip(CircleShape).background(Panel)
                        .border(1.5.dp, GlassBorder, CircleShape), contentAlignment = Alignment.Center) {
                        Text(call.peerName.take(1).uppercase(), color = Mist, fontSize = 44.sp, fontWeight = FontWeight.Medium)
                    }
                    Spacer(Modifier.height(24.dp))
                    Text(call.peerName, color = Mist, fontSize = 27.sp, fontWeight = FontWeight.SemiBold,
                        textAlign = TextAlign.Center, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    Text(when {
                        incoming -> "Incoming call"
                        !active -> "Calling…"
                        call.muted -> "Microphone muted"
                        state.asrStatus == AsrStatus.LOADING -> "Loading selected language…"
                        call.simultaneous && state.asrStatus == AsrStatus.PROCESSING -> "Processing your speech…"
                        call.simultaneous -> "Both can speak · listening"
                        state.asrStatus == AsrStatus.PROCESSING && call.myTurn -> "Processing speech…"
                        call.myTurn -> "Your turn to speak"
                        else -> "Waiting for your turn…"
                    }, color = Aqua, fontSize = 17.sp)
                    Spacer(Modifier.height(16.dp))
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        TextButton(onClick = onSourceLanguage, enabled = !incoming) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("My preferred", color = Muted, fontSize = 11.sp)
                                Text(state.sourceLanguage.englishName, color = Aqua, fontSize = 14.sp)
                            }
                        }
                        Text("⇄", color = Muted)
                        TextButton(onClick = onListeningLanguage, enabled = !incoming) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Text("My listening", color = Muted, fontSize = 11.sp)
                                Text(state.listeningLanguage.englishName, color = Aqua, fontSize = 14.sp)
                            }
                        }
                    }
                }
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Row(horizontalArrangement = Arrangement.spacedBy(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (active) CallControl(if (call.muted) "Unmute" else "Mute", Panel, Mist, onMute, microphone = true, muted = call.muted)
                        if (active) CallControl(if (state.isSpeakerOn) "Speaker" else "Earpiece", if (state.isSpeakerOn) Saffron else Panel, if (state.isSpeakerOn) Color.White else Mist, onToggleSpeaker, speaker = true, speakerOn = state.isSpeakerOn)
                        CallControl(if (incoming) "Decline" else "End call", Alert, Color.White, onEnd, hangUp = true)
                        if (incoming) CallControl("Accept", Saffron, Color.White, onAccept, enabled = state.hasMicrophonePermission)
                    }
                    Spacer(Modifier.height(28.dp))
                    Text(if (incoming && !state.hasMicrophonePermission) "Microphone permission needed"
                        else if (call.simultaneous) "Keep app open · headphones reduce echo"
                        else "Turn-taking · update both phones for simultaneous speech", color = Muted, fontSize = 12.sp, textAlign = TextAlign.Center)
                }
            }
        }
    }
}

@Composable
private fun CallControl(label: String, background: Color, foreground: Color, action: () -> Unit,
    microphone: Boolean = false, muted: Boolean = false, speaker: Boolean = false, speakerOn: Boolean = false,
    enabled: Boolean = true, hangUp: Boolean = false) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(72.dp).clip(CircleShape).background(background.copy(alpha = if (enabled) 1f else .35f))
            .border(1.dp, GlassBorder, CircleShape)
            .semantics { contentDescription = label }
            .clickable(enabled = enabled, role = Role.Button, onClickLabel = label, onClick = action), contentAlignment = Alignment.Center) {
            if (microphone) Canvas(Modifier.size(28.dp)) {
                val w = size.width; val h = size.height
                drawRoundRect(foreground, androidx.compose.ui.geometry.Offset(w * .35f, 0f),
                    androidx.compose.ui.geometry.Size(w * .3f, h * .58f), androidx.compose.ui.geometry.CornerRadius(w * .15f))
                drawArc(foreground, 0f, 180f, false, androidx.compose.ui.geometry.Offset(w * .18f, h * .2f),
                    androidx.compose.ui.geometry.Size(w * .64f, h * .55f), style = androidx.compose.ui.graphics.drawscope.Stroke(2.dp.toPx()))
                drawLine(foreground, androidx.compose.ui.geometry.Offset(w * .5f, h * .75f), androidx.compose.ui.geometry.Offset(w * .5f, h), 2.dp.toPx())
                if (muted) drawLine(foreground, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(w, h), 3.dp.toPx())
            } else if (speaker) Canvas(Modifier.size(28.dp)) {
                val w = size.width; val h = size.height
                val path = androidx.compose.ui.graphics.Path().apply {
                    moveTo(w * 0.12f, h * 0.35f)
                    lineTo(w * 0.35f, h * 0.35f)
                    lineTo(w * 0.58f, h * 0.15f)
                    lineTo(w * 0.58f, h * 0.85f)
                    lineTo(w * 0.35f, h * 0.65f)
                    lineTo(w * 0.12f, h * 0.65f)
                    close()
                }
                drawPath(path, foreground)
                if (speakerOn) {
                    drawArc(
                        color = foreground,
                        startAngle = -45f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(w * 0.42f, h * 0.28f),
                        size = androidx.compose.ui.geometry.Size(w * 0.35f, h * 0.44f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    )
                    drawArc(
                        color = foreground,
                        startAngle = -45f,
                        sweepAngle = 90f,
                        useCenter = false,
                        topLeft = androidx.compose.ui.geometry.Offset(w * 0.52f, h * 0.15f),
                        size = androidx.compose.ui.geometry.Size(w * 0.45f, h * 0.70f),
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 2.dp.toPx(), cap = androidx.compose.ui.graphics.StrokeCap.Round)
                    )
                } else {
                    drawLine(
                        color = foreground,
                        start = androidx.compose.ui.geometry.Offset(w * 0.70f, h * 0.38f),
                        end = androidx.compose.ui.geometry.Offset(w * 0.90f, h * 0.62f),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                    drawLine(
                        color = foreground,
                        start = androidx.compose.ui.geometry.Offset(w * 0.90f, h * 0.38f),
                        end = androidx.compose.ui.geometry.Offset(w * 0.70f, h * 0.62f),
                        strokeWidth = 2.5.dp.toPx(),
                        cap = androidx.compose.ui.graphics.StrokeCap.Round
                    )
                }
            } else PhoneHandsetIcon(foreground, Modifier.size(30.dp), hangUp = hangUp)
        }
        Spacer(Modifier.height(10.dp))
        Text(label, color = Mist, fontSize = 13.sp)
    }
}
