package org.itantra.app.transport

import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent

/** Produces a human-readable, low-data fallback for the device's own SMS application. */
object SystemMessageFormatter {
    fun format(message: RadioMessage): String = buildString {
        append(if (message.priority == MessagePriority.EMERGENCY) "ITANTRA EMERGENCY" else "iTantra message")
        message.semantic?.takeIf { it.intent != SemanticIntent.UNKNOWN }?.let { semantic ->
            append(" · ")
            append(semantic.intent.displayName)
            append(" · ")
            append((semantic.confidence * 100).toInt())
            append("%")
        }
        append('\n')
        append(message.text.trim())
        message.semantic?.entities?.takeIf { it.isNotEmpty() }?.let { entities ->
            entities["people"]?.let { append("\nPeople: ").append(it).append(" (verify)") }
            entities["location"]?.let { append("\nLocation: ").append(it) }
            entities["severity"]?.let { append("\nSeverity: ").append(it) }
        }
        append("\nLanguages: ").append(message.sourceLanguage).append("→").append(message.targetLanguage)
        append(" · ID: ").append(message.id.take(8))
        append("\nSent from iTantra offline semantic transceiver")
    }
}
