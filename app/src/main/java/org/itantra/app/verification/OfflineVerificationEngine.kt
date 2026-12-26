package org.itantra.app.verification

import org.itantra.app.model.MessagePriority
import org.itantra.app.model.RadioMessage
import org.itantra.app.model.SemanticIntent
import org.itantra.app.semantic.SemanticEngine

/**
 * Deterministic, fully local and offline message verification engine.
 *
 * CRITICAL SAFETY REQUIREMENT:
 * - Operates ONLY on normal text and Push-to-Talk (PTT) messages.
 * - SOS messages (MessagePriority.EMERGENCY) are STRICTLY EXCLUDED and will NEVER be verified,
 *   delayed, modified, or classified.
 *
 * VERIFICATION RULES:
 * 1. DISPLAY ONLY ON RECEIVER SIDE: Handled in UI (sender never sees verification badge).
 * 2. CORROBORATED: In broadcast, when two or more independent phones report the same issue and specify
 *    the situation/location (e.g. "flood is there in adayar", "stuck in flood in adyar", "medical emergency due to flood in adyar").
 * 3. VERIFIED: In peer-to-peer (1-on-1 private chat), if the sender sends a message having the location name AND
 *    the issue there along with the image capture of the environment, THEN ONLY is it marked VERIFIED.
 * 4. SUSPICIOUS: In peer-to-peer, if the sender sends an incomplete statement like only the place name without the issue,
 *    or only the issue without the place name (and vice-versa), OR contains rumor patterns/contradictions.
 * 5. UNVERIFIED: In peer-to-peer, if location and issue are present but image capture is missing; or in broadcast when only 1 node reported so far.
 */
object OfflineVerificationEngine {

    // Common place names and keywords indicating a geographic location or landmark
    private val PLACE_KEYWORDS = listOf(
        "adayar", "adyar", "guindy", "velachery", "tambaram", "chennai", "central", "marina",
        "mylapore", "t nagar", "koyambedu", "sector", "zone", "ward", "block", "street", "st",
        "road", "rd", "bridge", "river", "lake", "dam", "camp", "hospital", "school", "college",
        "hall", "gate", "stadium", "station", "junction", "nagar", "colony", "puram", "village",
        "town", "city", "highway", "metro", "lane", "park", "temple", "church", "mosque",
        "building", "tower", "floor", "area", "market", "bazaar", "cross", "circle", "flyover",
        "underpass", "dock", "harbor", "coast", "beach", "ground", "complex", "stop", "depot",
        // Hindi / Indian place indicators
        "अड्यार", "चेन्नई", "सेक्टर", "नगर", "रोड", "मार्ग", "पुल", "अस्पताल", "स्कूल", "कॉलेज",
        "स्टेशन", "कैंप", "चौक", "गाँव", "शहर", "सड़क", "इलाका", "बाजार", "फ्लाईओवर", "तट",
        "नदी", "झील", "बांध", "मैदान", "बस्ती", "मोहल्ला", "सोसायटी",
        // Tamil place indicators
        "அடையாறு", "சென்னை", "செக்டார்", "நகர்", "ரோடு", "சாலை", "பாலம்", "மருத்துவமனை", "பள்ளி",
        "நிலையம்", "முகாம்", "கிராமம்", "நகரம்", "சந்தை", "ஆறு", "குளம்", "மேம்பாலம்", "தெரு"
    )

    // Keywords indicating a disaster, hazard, emergency situation, or operational issue
    private val ISSUE_KEYWORDS = mapOf(
        // Flood / Water
        "flood" to "Flood hazard",
        "flooding" to "Flood hazard",
        "water" to "Water / flood level",
        "waterlogging" to "Waterlogging",
        "rising water" to "Rising water hazard",
        "submerged" to "Area submerged",
        "overflow" to "Overflow / dam overflow",
        "बाढ़" to "बाढ़ संकट",
        "जलभराव" to "जलभराव",
        "पानी" to "जल स्तर / पानी",
        "डूब" to "डूबता क्षेत्र",
        "வெள்ளம்" to "வெள்ள ஆபத்து",
        "நீர்" to "வெள்ள நீர்",

        // Stuck / Trapped
        "stuck" to "People stuck",
        "trapped" to "People trapped",
        "stranded" to "Stranded citizens",
        "surrounded" to "Cut off / surrounded",
        "isolated" to "Area isolated",
        "फंसे" to "लोग फंसे हुए हैं",
        "फंसा" to "फंसा हुआ",
        "अटके" to "लोग अटके हैं",
        "சிக்கியுள்ளனர்" to "மக்கள் சிக்கியுள்ளனர்",
        "சிக்கி" to "சிக்கியுள்ளனர்",

        // Medical
        "medical" to "Medical emergency",
        "doctor" to "Doctor needed",
        "ambulance" to "Ambulance required",
        "injury" to "Casualty / injury",
        "injured" to "Injured persons",
        "patient" to "Patient critical",
        "bleeding" to "Trauma / bleeding",
        "medicine" to "Medical supplies needed",
        "oxygen" to "Oxygen needed",
        "first aid" to "First aid required",
        "hospital" to "Hospital assistance",
        "चिकित्सा" to "चिकित्सा आपातकाल",
        "डॉक्टर" to "डॉक्टर की आवश्यकता",
        "दवा" to "दवाइयों की जरूरत",
        "एंबुलेंस" to "एंबुलेंस चाहिए",
        "घायल" to "घायल व्यक्ति",
        "மருத்துவம்" to "மருத்துவ அவசரம்",
        "மருத்துவர்" to "மருத்துவர் தேவை",
        "காயம்" to "காயமடைந்தவர்கள்",

        // Fire
        "fire" to "Fire emergency",
        "smoke" to "Smoke hazard",
        "burn" to "Fire / burns hazard",
        "flames" to "Active flames",
        "explosion" to "Explosion hazard",
        "आग" to "अग्नि संकट",
        "धुआं" to "धुआं / आग",
        "தீ" to "தீ விபத்து",
        "புகை" to "புகை மூட்டம்",

        // Structural Collapse / Road Blockage
        "collapse" to "Structural collapse",
        "collapsed" to "Structural collapse",
        "rubble" to "Debris / rubble trapped",
        "debris" to "Debris hazard",
        "damage" to "Physical damage",
        "damaged" to "Physical damage",
        "destroyed" to "Infrastructure destroyed",
        "blocked" to "Road / passage blocked",
        "road blocked" to "Road blocked",
        "tree fallen" to "Fallen tree hazard",
        "मलबा" to "मलबा / इमारत ढही",
        "टूटा" to "रास्ता / पुल टूटा",
        "क्षतिग्रस्त" to "क्षतिग्रस्त",
        "रास्ता बंद" to "सड़क अवरुद्ध",
        "இடிந்தது" to "கட்டிட இடிபாடு",
        "சேதம்" to "சேதமடைந்தது",
        "பாதை அடைப்பு" to "பாதை அடைப்பு",

        // Food & Water Supplies
        "food" to "Food supplies needed",
        "ration" to "Ration shortage",
        "hunger" to "Hunger / supplies required",
        "starving" to "Starving / supply needed",
        "drinking water" to "Clean drinking water needed",
        "supplies" to "Relief supplies needed",
        "भोजन" to "भोजन की आवश्यकता",
        "राशन" to "राशन वितरण / जरूरत",
        "पीने का पानी" to "पीने के पानी की आवश्यकता",
        "உணவு" to "உணவு தேவை",
        "குடிநீர்" to "குடிநீர் தேவை",

        // Severe Hazard / Evacuation
        "evacuate" to "Evacuation required",
        "evacuation" to "Evacuation in progress",
        "rescue" to "Rescue operations required",
        "save us" to "Rescue call",
        "emergency" to "Emergency situation",
        "danger" to "Active danger",
        "urgent" to "Urgent situation",
        "boat" to "Boat rescue needed",
        "earthquake" to "Earthquake damage",
        "cyclone" to "Cyclone / storm hazard",
        "landslide" to "Landslide hazard",
        "निकासी" to "निकासी की आवश्यकता",
        "बचाव" to "बचाव कार्य आवश्यक",
        "खतरा" to "सक्रिय खतरा",
        "तूफान" to "तूफान / चक्रवात",
        "மீட்பு" to "மீட்பு பணி தேவை",
        "வெளியேற்றம்" to "வெளியேற்றம் தேவை",
        "ஆபத்து" to "ஆபத்தான நிலை"
    )

    private val NEGATION_PATTERNS = listOf(
        "no ", "not ", "intact", "all clear", "safe", "false alarm", "fake", "rumor",
        "standing", "open", "passable", "no damage", "no collapse", "no fire", "is safe",
        "पुल सुरक्षित", "कोई आग नहीं", "कोई खतरा नहीं", "सब ठीक है", "झूठी खबर", "अफवाह",
        "काही नाही", "सुरक्षित आहे", "சரியாக உள்ளது", "சுரக்ஷிதம்", "சுரக்ஷித", "பொய் செய்தி"
    )

    private val HOAX_PATTERNS = listOf(
        "forward to all", "forward to everyone", "unconfirmed rumor", "breaking hoax",
        "secret govt", "100% true forward", "delete soon", "share to 10 groups", "viral alert"
    )

    fun extractLocation(text: String, semantic: org.itantra.app.model.SemanticPayload?): String? {
        val entityLoc = semantic?.entities?.get("location")?.trim()
        if (!entityLoc.isNullOrBlank() && entityLoc.length >= 2) {
            return normalizeLocation(entityLoc)
        }

        val norm = text.lowercase()

        // 1. Check for known place keywords FIRST (highest precision)
        for (kw in PLACE_KEYWORDS) {
            if (norm.contains(kw)) {
                return normalizeLocation(kw)
            }
        }

        // 2. Prepositional patterns: "in <place>", "at <place>", "near <place>"
        val stopWords = setOf(
            "the", "a", "an", "our", "my", "your", "his", "her", "their", "some", "any",
            "danger", "flood", "fire", "trouble", "emergency", "rubble", "water", "hour",
            "time", "stuck", "trapped", "help", "need", "here", "there", "now", "safe"
        )
        val prepRegex = Regex("""\b(?:in|at|near|from|around|towards)\s+([a-zA-Z0-9_\-]{2,25}(?:\s+[a-zA-Z0-9_\-]{2,25})?)""", RegexOption.IGNORE_CASE)
        val matches = prepRegex.findAll(text)
        for (match in matches) {
            val words = match.groupValues[1].trim().split(Regex("""\s+"""))
            val filtered = words.filter {
                it.lowercase() !in stopWords &&
                it.lowercase() !in setOf("in", "at", "to", "on", "of", "for", "by", "near", "with")
            }
            if (filtered.isNotEmpty()) {
                val candidate = filtered.joinToString(" ")
                if (candidate.length >= 3) {
                    return normalizeLocation(candidate)
                }
            }
        }

        return null
    }

    private fun normalizeLocation(loc: String): String {
        val lower = loc.lowercase().trim()
        return when (lower) {
            "adayar", "adyar", "अड्यार", "அடையாறு" -> "adyar"
            else -> lower
        }
    }

    fun extractIssue(text: String, semantic: org.itantra.app.model.SemanticPayload?): String? {
        val norm = text.lowercase()

        // 1. Direct keyword match
        for ((kw, desc) in ISSUE_KEYWORDS) {
            if (norm.contains(kw)) {
                return desc
            }
        }

        // 2. Fall back to SemanticIntent if recognized
        if (semantic != null && semantic.intent != SemanticIntent.UNKNOWN) {
            return semantic.intent.displayName
        }

        return null
    }

    fun isBroadcastMessage(message: RadioMessage): Boolean {
        return message.recipientId == null ||
            message.recipientId == "*" ||
            message.recipientName.equals("Everyone", ignoreCase = true) ||
            message.recipientName.isBlank()
    }

    fun verify(message: RadioMessage, recentMessages: List<RadioMessage>): VerificationEvidence? {
        // =========================================================================
        // 1. STRICT SOS EXCLUSION: SOS is NEVER verified under any circumstances!
        // =========================================================================
        if (message.priority == MessagePriority.EMERGENCY) {
            return null
        }

        val textToAnalyze = message.originalText ?: message.text
        val textNorm = textToAnalyze.lowercase().trim()
        val semantic = message.semantic ?: SemanticEngine.analyze(textToAnalyze)

        val isBroadcast = isBroadcastMessage(message)
        val effectiveSender = (message.senderId?.takeIf { it.isNotBlank() } ?: message.senderName).trim()
        val now = System.currentTimeMillis()

        val rawLocation = extractLocation(textToAnalyze, semantic)
        val rawIssue = extractIssue(textToAnalyze, semantic)

        val pairedReport = if (!isBroadcast && (rawLocation == null || rawIssue == null)) {
            val thirtyMinAgo = now - 30 * 60_000L
            recentMessages.firstOrNull { other ->
                other.id != message.id &&
                (Math.abs(message.sentAtMs - other.sentAtMs) < 30 * 60_000L || other.sentAtMs >= thirtyMinAgo) &&
                ((other.senderId?.takeIf { it.isNotBlank() } ?: other.senderName).trim().equals(effectiveSender, ignoreCase = true)) &&
                extractLocation(other.originalText ?: other.text, other.semantic ?: SemanticEngine.analyze(other.originalText ?: other.text)) != null &&
                extractIssue(other.originalText ?: other.text, other.semantic ?: SemanticEngine.analyze(other.originalText ?: other.text)) != null
            }
        } else null

        val location = rawLocation ?: pairedReport?.let { extractLocation(it.originalText ?: it.text, it.semantic ?: SemanticEngine.analyze(it.originalText ?: it.text)) }
        val issue = rawIssue ?: pairedReport?.let { extractIssue(it.originalText ?: it.text, it.semantic ?: SemanticEngine.analyze(it.originalText ?: it.text)) }
        val hasLocation = location != null
        val hasIssue = issue != null

        // In peer-to-peer, check direct image on message OR accompanying image sent in this chat session
        val hasDirectImage = !message.imageUri.isNullOrBlank() ||
            message.transferStatus?.contains("received", ignoreCase = true) == true ||
            message.transferStatus?.contains("sent", ignoreCase = true) == true

        val hasAccompanyingImage = if (!isBroadcast) {
            val thirtyMinAgo = now - 30 * 60_000L
            recentMessages.any { other ->
                val otherAge = Math.abs(message.sentAtMs - other.sentAtMs)
                val isRecent = otherAge < 30 * 60_000L || other.sentAtMs >= thirtyMinAgo
                val otherSender = (other.senderId?.takeIf { it.isNotBlank() } ?: other.senderName).trim()
                val isSameSender = otherSender.equals(effectiveSender, ignoreCase = true) ||
                    (!other.senderName.isBlank() && other.senderName.equals(message.senderName, ignoreCase = true))
                val isPhotoMessage = !other.imageUri.isNullOrBlank() ||
                    other.text.contains("📷") ||
                    other.text.contains("Photo", ignoreCase = true) ||
                    other.transferStatus?.contains("photo", ignoreCase = true) == true

                isRecent && isSameSender && isPhotoMessage
            }
        } else false

        val hasImage = hasDirectImage || hasAccompanyingImage

        // Check for viral rumors or hoax patterns
        val containsHoaxMarker = HOAX_PATTERNS.any { textNorm.contains(it) }

        // Timestamp Staleness Check
        val ageMs = now - message.sentAtMs
        val isFutureTimestamp = message.sentAtMs > now + 600_000L // 10 min drift
        val isStale = ageMs > 3 * 3600_000L // > 3 hours old
        val isPossiblyOutdated = isFutureTimestamp || isStale
        val timestampStatus = when {
            isFutureTimestamp -> "⚠️ Clock drift / Future timestamp detected"
            isStale -> "⚠️ Possibly outdated message (sent ${(ageMs / 3600_000L).toInt()}h ago)"
            ageMs < 120_000L -> "Recent (within last 2 minutes)"
            else -> "Recent (${(ageMs / 60_000L).toInt()} minutes ago)"
        }

        // =========================================================================
        // Check active cross-node reports in Broadcast
        // =========================================================================
        val contradictingSnippets = mutableListOf<String>()
        val supportingSnippets = mutableListOf<String>()
        val corroboratingSenders = mutableSetOf<String>()

        if (isBroadcast) {
            val activeBroadcastWindowMs = now - 25 * 60_000L
            val broadcastCandidates = recentMessages.filter { other ->
                other.id != message.id &&
                other.priority != MessagePriority.EMERGENCY &&
                isBroadcastMessage(other) &&
                other.sentAtMs >= activeBroadcastWindowMs
            }

            for (other in broadcastCandidates) {
                val otherText = other.originalText ?: other.text
                val otherNorm = otherText.lowercase().trim()
                val otherSender = (other.senderId?.takeIf { it.isNotBlank() } ?: other.senderName).trim()
                val otherSemantic = other.semantic ?: SemanticEngine.analyze(otherText)
                val otherLoc = extractLocation(otherText, otherSemantic)
                val otherIssue = extractIssue(otherText, otherSemantic)

                val otherHasLocation = otherLoc != null
                val otherHasIssue = otherIssue != null

                // Corroboration strictly requires BOTH reports to specify a location and an issue, and both must match!
                if (otherHasLocation && otherHasIssue && hasLocation && hasIssue) {
                    val sameLocation = location.equals(otherLoc, ignoreCase = true) ||
                        location.contains(otherLoc, ignoreCase = true) ||
                        otherLoc.contains(location, ignoreCase = true)

                    val sameIssue = issue.equals(otherIssue, ignoreCase = true) ||
                        otherNorm.contains(issue.lowercase()) ||
                        textNorm.contains(otherIssue.lowercase()) ||
                        (issue.contains("Flood", ignoreCase = true) && (otherNorm.contains("flood") || otherNorm.contains("water") || otherNorm.contains("stuck") || otherNorm.contains("trapped") || otherNorm.contains("medical")))

                    if (sameLocation && sameIssue) {
                        val hasNegationA = NEGATION_PATTERNS.any { textNorm.contains(it) }
                        val hasNegationB = NEGATION_PATTERNS.any { otherNorm.contains(it) }
                        val isContradicting = hasNegationA != hasNegationB

                        if (isContradicting) {
                            contradictingSnippets.add("${other.senderName}: \"${otherText.take(50)}\"")
                        } else {
                            supportingSnippets.add("${other.senderName}: \"${otherText.take(50)}\"")
                            if (!otherSender.equals(effectiveSender, ignoreCase = true) && otherSender.isNotBlank() && otherSender != "iTantra phone") {
                                corroboratingSenders.add(otherSender)
                            }
                        }
                    }
                }
            }
        }

        val supportingReportsCount = supportingSnippets.size
        val contradictingReportsCount = contradictingSnippets.size
        val independentSendersCount = if (corroboratingSenders.isNotEmpty()) corroboratingSenders.size + 1 else 1

        val status: VerificationStatus
        val summary: String

        // =========================================================================
        // DETERMINISTIC STATUS COMPUTATION BASED ON USER SPECIFICATION:
        // =========================================================================

        if (contradictingReportsCount > 0 || containsHoaxMarker || isFutureTimestamp) {
            // Contradiction, rumor phrasing, or corrupt timestamp
            status = VerificationStatus.SUSPICIOUS
            summary = when {
                contradictingReportsCount > 0 -> "⚠️ CONFLICTING REPORTS: Contradicting statements detected across mesh nodes"
                containsHoaxMarker -> "⚠️ SUSPICIOUS: Phrasing matches known unverified viral rumor patterns"
                else -> "⚠️ SUSPICIOUS: Future clock drift or invalid timestamp"
            }
        } else if (hasLocation && !hasIssue) {
            // Rule: Place name only without issue/situation -> SUSPICIOUS
            status = VerificationStatus.SUSPICIOUS
            summary = "⚠️ SUSPICIOUS: Incomplete statement (location \"$location\" specified, but disaster issue/situation is missing)"
        } else if (!hasLocation && hasIssue) {
            // Rule: Issue only without place name -> SUSPICIOUS
            status = VerificationStatus.SUSPICIOUS
            summary = "⚠️ SUSPICIOUS: Incomplete statement (issue \"$issue\" specified, but location name is missing)"
        } else if (!hasLocation && !hasIssue) {
            // Rule: Neither place nor issue -> SUSPICIOUS
            status = VerificationStatus.SUSPICIOUS
            summary = "⚠️ SUSPICIOUS: Incomplete statement (missing both location name and specific disaster situation)"
        } else if (isBroadcast) {
            // =====================================================================
            // CASE 1: BROADCAST MODE
            // Both location and issue are specified.
            // Requires 2 or more independent phones reporting matching situation.
            // =====================================================================
            val hasCorroboration = corroboratingSenders.isNotEmpty()
            if (hasCorroboration) {
                status = VerificationStatus.CORROBORATED
                summary = "✅ CORROBORATED: Confirmed by $independentSendersCount independent phones at $location ($issue)"
            } else {
                status = VerificationStatus.UNVERIFIED
                summary = "🟡 UNVERIFIED: Single broadcast report awaiting independent corroboration from other nodes"
            }
        } else {
            // =====================================================================
            // CASE 2: PEER-TO-PEER MODE (1-on-1 Communication)
            // Both location and issue are specified.
            // Requires image capture proof of current environment.
            // =====================================================================
            if (hasImage) {
                status = VerificationStatus.CREDIBLE // Displays as VERIFIED
                summary = "🟢 VERIFIED: Peer report confirmed with location ($location), issue ($issue), and environmental image capture"
            } else {
                status = VerificationStatus.UNVERIFIED
                summary = "🟡 UNVERIFIED: Location and issue provided, but awaiting environmental image capture proof"
            }
        }

        val locationConsistency = when {
            location != null -> "Location specified: $location"
            else -> "Location missing or unspecified"
        }

        val aiAssessment = when {
            issue != null && location != null -> "Semantic analysis: $issue at $location (${(semantic.confidence * 100).toInt()}% confidence)"
            issue != null -> "Semantic analysis: $issue (${(semantic.confidence * 100).toInt()}% confidence)"
            location != null -> "Semantic analysis: Location entity \"$location\" recognized"
            else -> "Standard conversational message"
        }

        val duplicateStatus = when {
            hasImage -> "Original report with environmental photo proof"
            else -> "Original report"
        }

        return VerificationEvidence(
            messageId = message.id,
            status = status,
            supportingReportsCount = supportingReportsCount,
            contradictingReportsCount = contradictingReportsCount,
            independentSendersCount = independentSendersCount,
            supportingSnippets = supportingSnippets.take(4),
            contradictingSnippets = contradictingSnippets.take(4),
            timestampStatus = timestampStatus,
            isPossiblyOutdated = isPossiblyOutdated,
            locationConsistency = locationConsistency,
            duplicateStatus = duplicateStatus,
            authenticationStatus = if (isBroadcast) "Broadcast channel" else "Direct peer connection",
            aiAssessment = aiAssessment,
            summary = summary,
        )
    }
}
