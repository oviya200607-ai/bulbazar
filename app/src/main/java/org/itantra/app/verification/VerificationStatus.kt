package org.itantra.app.verification

/**
 * 4-state offline credibility status for NORMAL text and PTT speech-to-text messages.
 * Note: SOS messages are strictly excluded from verification and will never be assigned a status.
 */
enum class VerificationStatus(
    val code: String,
    val badge: String,
    val defaultLabel: String,
) {
    CORROBORATED("CORROBORATED", "✅", "CORROBORATED"),
    CREDIBLE("CREDIBLE", "🟢", "VERIFIED"),
    UNVERIFIED("UNVERIFIED", "🟡", "UNVERIFIED"),
    SUSPICIOUS("SUSPICIOUS", "⚠️", "SUSPICIOUS");

    companion object {
        fun fromCode(code: String?): VerificationStatus =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: UNVERIFIED
    }
}
