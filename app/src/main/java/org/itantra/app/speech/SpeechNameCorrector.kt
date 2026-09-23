package org.itantra.app.speech

import java.util.Locale

data class CorrectedSpeechText(
    val text: String,
    val corrections: Int,
)

/**
 * Conservatively restores profile/contact names after ASR. Whisper has no hot-word prompt
 * support in the Android runtime we use, so this only changes a token when a known name is
 * both orthographically or phonetically close and begins with the same sound family.
 */
object SpeechNameCorrector {
    private val wordPattern = Regex("[\\p{L}\\p{M}\\p{N}]+(?:['’-][\\p{L}\\p{M}\\p{N}]+)*")
    private val latinPattern = Regex("^[a-z]+$")

    private val domainCorrections = listOf(
        Regex("(?i)\\b(?:s[- ]?netra|snitra)\\b") to "S-NeTRA",
        Regex("(?i)\\b(?:i[- ]?tantra)\\b") to "iTantra",
        Regex("(?i)\\b(?:isro)\\b") to "ISRO",
        Regex("(?i)\\b(?:sih)\\b") to "SIH",
        Regex("(?i)\\b(?:piah|pie ah)\\b") to "via",
        Regex("(?i)\\bweight(?:s)?\\s+wear\\s+downloader\\b") to "weights were downloaded",
        Regex("(?i)\\bsector\\s+one\\b") to "Sector 1",
        Regex("(?i)\\bsector\\s+two\\b") to "Sector 2",
        Regex("(?i)\\bsector\\s+three\\b") to "Sector 3",
        Regex("(?i)\\bsector\\s+four\\b") to "Sector 4",
        Regex("(?i)\\b(?:s\\s+o\\s+s|sos)\\b") to "SOS",
        Regex("(?i)\\b(?:sit\\s*rep)\\b") to "SITREP",
        Regex("(?i)\\bbase\\s+camp\\b") to "Base Camp",
        Regex("(?i)\\bmed[ei]vac\\b") to "Medevac",
    )

    fun correct(text: String, knownNames: Collection<String>): CorrectedSpeechText {
        if (text.isBlank()) return CorrectedSpeechText(text, 0)
        val (domainCorrected, domainCount) = applyDomainCorrections(text)
        if (knownNames.isEmpty()) return CorrectedSpeechText(domainCorrected, domainCount)
        val words = wordPattern.findAll(domainCorrected).toList()
        if (words.isEmpty()) return CorrectedSpeechText(domainCorrected, domainCount)

        val candidates = knownNames.asSequence()
            .map(String::trim)
            .filter { it.length in 4..40 }
            .filterNot { it.equals("Everyone", true) || it.equals("iTantra user", true) }
            .distinctBy(::normalize)
            .mapNotNull { display ->
                val parts = wordPattern.findAll(display).map { normalize(it.value) }.filter(String::isNotBlank).toList()
                if (parts.size !in 1..3) null else NameCandidate(display, parts, normalize(parts.joinToString(" ")))
            }
            .toList()
        if (candidates.isEmpty()) return CorrectedSpeechText(domainCorrected, domainCount)

        val replacements = mutableListOf<Replacement>()
        candidates.forEach { candidate ->
            for (start in 0..words.size - candidate.parts.size) {
                val selected = words.subList(start, start + candidate.parts.size)
                val heard = normalize(selected.joinToString(" ") { it.value })
                val score = matchScore(heard, candidate.normalized) ?: continue
                val range = selected.first().range.first..selected.last().range.last
                replacements += Replacement(range, candidate.display, score)
            }
        }
        if (replacements.isEmpty()) return CorrectedSpeechText(domainCorrected, domainCount)

        val selected = mutableListOf<Replacement>()
        replacements.sortedWith(compareBy<Replacement> { it.score }.thenByDescending { it.range.last - it.range.first })
            .forEach { replacement ->
                if (selected.none { rangesOverlap(it.range, replacement.range) }) selected += replacement
            }
        val output = StringBuilder(domainCorrected)
        selected.sortedByDescending { it.range.first }.forEach { replacement ->
            output.replace(replacement.range.first, replacement.range.last + 1, replacement.text)
        }
        return CorrectedSpeechText(output.toString(), selected.size + domainCount)
    }

    private fun applyDomainCorrections(input: String): Pair<String, Int> {
        var current = input
        var count = 0
        domainCorrections.forEach { (pattern, replacement) ->
            val matches = pattern.findAll(current).toList()
            if (matches.isNotEmpty()) {
                matches.asReversed().forEach { match ->
                    if (match.value != replacement) {
                        current = current.replaceRange(match.range, replacement)
                        count++
                    }
                }
            }
        }
        return Pair(current, count)
    }

    private fun matchScore(heard: String, expected: String): Int? {
        if (heard == expected) return 0
        if (heard.isEmpty() || expected.isEmpty() || heard.first() != expected.first()) return null
        val length = maxOf(heard.length, expected.length)
        val editDistance = levenshtein(heard, expected)
        val editLimit = when {
            length <= 5 -> 1
            length <= 9 -> 2
            else -> 3
        }
        if (editDistance <= editLimit) return editDistance

        if (latinPattern.matches(heard) && latinPattern.matches(expected)) {
            val heardPhonetic = latinPhoneticKey(heard)
            val expectedPhonetic = latinPhoneticKey(expected)
            val phoneticDistance = levenshtein(heardPhonetic, expectedPhonetic)
            if (heardPhonetic.firstOrNull() == expectedPhonetic.firstOrNull() && phoneticDistance <= 1) {
                return editLimit + phoneticDistance + 1
            }
        }
        return null
    }

    private fun normalize(value: String): String = value
        .lowercase(Locale.ROOT)
        .replace(Regex("[^\\p{L}\\p{M}\\p{N}]+"), " ")
        .trim()
        .replace(Regex("\\s+"), " ")

    private fun latinPhoneticKey(value: String): String {
        val simplified = value
            .replace("ph", "f")
            .replace("sh", "s")
            .replace("ch", "c")
            .replace("th", "t")
            .replace("dh", "d")
            .replace("bh", "b")
            .replace("kh", "k")
            .replace("gh", "g")
            .replace("ck", "k")
        val output = StringBuilder()
        simplified.forEachIndexed { index, character ->
            if (index == 0 || character !in "aeiou") {
                if (output.lastOrNull() != character) output.append(character)
            }
        }
        return output.toString()
    }

    private fun levenshtein(left: String, right: String): Int {
        if (left == right) return 0
        if (left.isEmpty()) return right.length
        if (right.isEmpty()) return left.length
        var previous = IntArray(right.length + 1) { it }
        left.forEachIndexed { leftIndex, leftCharacter ->
            val current = IntArray(right.length + 1)
            current[0] = leftIndex + 1
            right.forEachIndexed { rightIndex, rightCharacter ->
                current[rightIndex + 1] = minOf(
                    current[rightIndex] + 1,
                    previous[rightIndex + 1] + 1,
                    previous[rightIndex] + if (leftCharacter == rightCharacter) 0 else 1,
                )
            }
            previous = current
        }
        return previous[right.length]
    }

    private fun rangesOverlap(left: IntRange, right: IntRange): Boolean =
        left.first <= right.last && right.first <= left.last

    private data class NameCandidate(val display: String, val parts: List<String>, val normalized: String)
    private data class Replacement(val range: IntRange, val text: String, val score: Int)
}
