package org.itantra.app

import androidx.activity.compose.setContent
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import org.itantra.app.model.PhoneCall
import org.itantra.app.model.PhonePhase
import org.itantra.app.ui.AppUiState
import org.itantra.app.ui.PhoneCallScreen
import org.itantra.app.ui.theme.ITantraTheme
import org.junit.Rule
import org.junit.Test
import org.junit.Assert.assertEquals

class PhoneCallLayoutTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    @Test fun incomingAndActiveControlsAreVisibleAndClickable() {
        val state = mutableStateOf(AppUiState(phoneCall = PhoneCall("preview", "preview", "Padma", PhonePhase.INCOMING), hasMicrophonePermission = true))
        var accepted = 0; var muted = 0; var ended = 0
        var sourceOpened = 0; var targetOpened = 0
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent { ITantraTheme { PhoneCallScreen(state.value, { accepted++ }, { muted++ }, { ended++ },
                { sourceOpened++ }, { targetOpened++ }) } }
        }
        compose.onNodeWithText("Incoming call").assertIsDisplayed()
        compose.onNodeWithContentDescription("Accept").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, accepted); state.value = state.value.copy(phoneCall = state.value.phoneCall.copy(phase = PhonePhase.ACTIVE, myTurn = true)) }
        compose.onNodeWithText("Loading selected language…").assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(asrStatus = org.itantra.app.speech.AsrStatus.READY) }
        compose.onNodeWithText("Your turn to speak").assertIsDisplayed()
        compose.runOnIdle { state.value = state.value.copy(phoneCall = state.value.phoneCall.copy(simultaneous = true)) }
        compose.onNodeWithText("Both can speak · listening").assertIsDisplayed()
        compose.onNode(hasClickAction() and hasText("I speak")).performClick()
        compose.onNode(hasClickAction() and hasText("They hear")).performClick()
        compose.runOnIdle { assertEquals(1, sourceOpened); assertEquals(1, targetOpened) }
        compose.onNodeWithContentDescription("Mute").assertIsDisplayed().performClick()
        compose.onNodeWithContentDescription("End call").assertIsDisplayed().performClick()
        compose.runOnIdle { assertEquals(1, muted); assertEquals(1, ended) }
        val picture = compose.onNode(isDialog()).captureToImage().asAndroidBitmap()
        java.io.File(compose.activity.getExternalFilesDir(null), "call-layout-preview.png").outputStream().use {
            picture.compress(android.graphics.Bitmap.CompressFormat.PNG, 100, it)
        }
    }
}
