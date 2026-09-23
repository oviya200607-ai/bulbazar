package org.itantra.app

import androidx.test.platform.app.InstrumentationRegistry
import org.itantra.app.ui.ConversationLanguagePreferences
import org.junit.Assert.assertEquals
import org.junit.Test

class ConversationLanguagePreferencesTest {
    @Test fun choicesSurviveReselectionAndRecreationWithoutLeakingToOtherPeers() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val prefs = context.getSharedPreferences("language-regression-test", 0)
        prefs.edit().clear().commit()
        try {
            val languages = ConversationLanguagePreferences(prefs)
            assertEquals("hi", languages.target("samsung", "hi"))
            languages.saveSource("samsung", "ta")
            languages.saveTarget("samsung", "en")
            val recreated = ConversationLanguagePreferences(prefs)
            assertEquals("en", recreated.target("samsung", "hi"))
            assertEquals("ta", recreated.source("samsung", "en"))
            assertEquals("hi", recreated.target("sony", "hi"))
            assertEquals("hi", recreated.target(null, "hi"))
        } finally { prefs.edit().clear().commit() }
    }
}
