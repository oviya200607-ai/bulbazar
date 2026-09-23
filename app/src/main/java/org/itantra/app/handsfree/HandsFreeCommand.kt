package org.itantra.app.handsfree

import java.util.Locale

sealed interface HandsFreeCommand {
    data object NeedRescue : HandsFreeCommand
    data object StartRescueStation : HandsFreeCommand
    data object StopRescue : HandsFreeCommand
    data object OpenLink : HandsFreeCommand
    data object OpenChats : HandsFreeCommand
    data object OpenHealth : HandsFreeCommand
    data object RecoverWifiDirect : HandsFreeCommand
    data class SendMessage(val text: String) : HandsFreeCommand
    data class Unknown(val heard: String) : HandsFreeCommand
}

/**
 * Deterministic, offline command router. Emergency actions intentionally accept several
 * natural phrasings because a stressed speaker should not have to memorize one sentence.
 */
object HandsFreeCommandParser {
    fun parse(raw: String): HandsFreeCommand {
        val heard = raw.trim()
        if (heard.isBlank()) return HandsFreeCommand.Unknown(heard)
        val normalized = heard
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .removeWakePhrase()

        return when {
            normalized.startsWith("send message ") ->
                HandsFreeCommand.SendMessage(normalized.removePrefix("send message ").trim())
            normalized.startsWith("send ") ->
                HandsFreeCommand.SendMessage(normalized.removePrefix("send ").trim())

            // Stop / Disconnect
            normalized.containsAny("stop", "cancel", "disconnect", "turn off", "shut down", "बंद करो", "நிறுத்து", "ఆపు", "ನಿಲ್ಲಿಸಿ", "നിർത്തുക") ->
                HandsFreeCommand.StopRescue

            // Rescue Station (checked before NeedRescue so 'rescue station' matches station)
            normalized.containsAny(
                "station", "relay", "beacon", "repeater", "host", "hub",
                "rescue station", "start station", "on rescue station", "turn on station",
                "बचाव केंद्र", "மீட்பு நிலையம்", "రెస్క్యూ స్టేషన్", "ರಕ್ಷಣಾ ಕೇಂದ್ರ", "രക്ഷാ കേന്ദ്രം",
                "উদ্ধার কেন্দ্র", "बचाव केंद्र", "બચાવ કેન્દ્ર", "ਬਚਾਅ ਕੇਂਦਰ", "ଉଦ୍ଧାର କେନ୍ଦ୍ର",
            ) -> HandsFreeCommand.StartRescueStation

            // Emergency / Danger
            normalized.containsAny(
                "danger", "denger", "dengur", "danjer",
                "sos", "help", "save", "emergency", "trapped", "injured", "hurt", "doctor", "flood", "fire",
                "i am in danger", "i m in danger", "in danger", "need rescue",
                "find rescue", "look for rescue", "search rescue", "help me", "help us", "rescue me", "rescue us",
                "someone help", "save me", "save us", "send sos", "emergency help",
                "मुझे बचाओ", "मदद चाहिए", "खतरे में हूँ", "खतरे में हूं", "खतरा", "बचाओ",
                "எனக்கு உதவி வேண்டும்", "என்னை காப்பாற்றுங்கள்", "ஆபத்து", "உதவி",
                "నాకు సహాయం కావాలి", "నన్ను కాపాడండి", "ప్రమాదం", "సహాయం",
                "ನನಗೆ ಸಹಾಯ ಬೇಕು", "ನನ್ನನ್ನು ರಕ್ಷಿಸಿ", "ಅಪಾಯ", "ಸಹಾಯ",
                "എനിക്ക് സഹായം വേണം", "എന്നെ രക്ഷിക്കൂ", "അപകടം", "സഹായം",
                "বিপদ", "সাহায্য", "ধোকা", "मदत", "જોખમ", "મદદ", "ਖ਼ਤਰਾ", "ਬਿਪਤਾ", "ବିପଦ", "ସାହାଯ୍ୟ",
            ) || normalized in setOf("danger", "sos", "help", "rescue", "save", "emergency") -> HandsFreeCommand.NeedRescue

            // Radio recovery
            normalized.containsAny(
                "recover wifi", "fix wifi", "open wifi direct", "wifi direct settings", "repair wifi",
            ) -> HandsFreeCommand.RecoverWifiDirect

            // Navigation: Link
            normalized.containsAny(
                "link", "links", "connect", "connection", "connections", "mesh", "wifi", "bluetooth", "network", "pair", "pairing",
                "open link", "show link", "go to link", "open connection",
                "लिंक", "कनेक्शन", "இணைப்பு", "லிங்க்", "లింక్", "ಸಂಪರ್ಕ", "ലിങ്ക്", "লিঙ্ক", "दुवा", "લિંક", "ਲਿੰਕ", "ଲିଙ୍କ୍",
            ) -> HandsFreeCommand.OpenLink

            // Navigation: Chats
            normalized.containsAny(
                "chat", "chats", "message", "messages", "inbox", "conversation", "conversations", "contact", "contacts", "talk", "sms", "home",
                "open chat", "open chats", "show chat", "go to chat",
                "चैट", "मैसेज", "संदेश", "அரட்டை", "சாட்", "చాట్స్", "ಸಂದೇಶಗಳು", "സന്ദേശങ്ങൾ",
                "চ্যাট", "चॅट", "ચેટ", "ਚੈਟ", "ଚାଟ୍",
            ) -> HandsFreeCommand.OpenChats

            // Navigation: Health
            normalized.containsAny(
                "health", "healthy", "metric", "metrics", "diagnostic", "diagnostics", "status", "system", "battery", "stats",
                "open health", "show health", "go to health",
                "स्वास्थ्य", "சுகாதாரம்", "ఆరోగ్యం", "ಆರೋಗ್ಯ", "ആരോഗ്യം",
                "স্বাস্থ্য", "आरोग्य", "સ્વાસ્થ્ય", "ਸਿਹਤ", "ସ୍ୱାସ୍ଥ୍ୟ",
            ) -> HandsFreeCommand.OpenHealth

            else -> HandsFreeCommand.Unknown(heard)
        }
    }

    private fun String.removeWakePhrase(): String =
        replace(Regex("^(hey|hi|ok|hello|oi|ey|ai|a)?\\s*(i\\s*|eye\\s*|ay\\s*)?tan?tra[a-z]*\\s*"), "")
            .replace(Regex("^(hey|hi|ok|hello|oi|ey|ai)\\s+"), "")
            .trim()

    private fun String.containsAny(vararg phrases: String): Boolean = phrases.any(::contains)
}
