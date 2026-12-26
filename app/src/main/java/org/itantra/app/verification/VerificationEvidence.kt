package org.itantra.app.verification

/**
 * Detailed offline verification breakdown for a normal message.
 * Presented to the user when tapping [ VIEW EVIDENCE ].
 */
data class VerificationEvidence(
    val messageId: String,
    val status: VerificationStatus,
    val supportingReportsCount: Int = 0,
    val contradictingReportsCount: Int = 0,
    val independentSendersCount: Int = 1,
    val supportingSnippets: List<String> = emptyList(),
    val contradictingSnippets: List<String> = emptyList(),
    val timestampStatus: String = "Recent",
    val isPossiblyOutdated: Boolean = false,
    val locationConsistency: String = "Location consistent or unspecified",
    val duplicateStatus: String = "Original report",
    val authenticationStatus: String = "Verified peer node",
    val aiAssessment: String = "Semantic intent verified",
    val summary: String = "",
)
