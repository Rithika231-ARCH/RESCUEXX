package com.resquex.app.safety

import com.resquex.app.model.AppLanguage
import com.resquex.app.model.StructuredEmergencyResponse
import com.resquex.app.nlp.MultilingualNluEngine
import com.resquex.app.nlp.MultilingualNluResult
import com.resquex.app.rag.GroundedResponseSynthesizer
import com.resquex.app.rag.RetrievalResult

data class PostSafetyValidationResult(
    val isSafe: Boolean,
    val sanitizedText: String,
    val flaggedReasons: List<String> = emptyList(),
    val structuredFallback: StructuredEmergencyResponse? = null
)

/**
 * Phase 4 Post-Generation Medical Safety Validator.
 * Inspects every response produced by local Qwen SLM or Cloud AI before UI display:
 * - Blocks unverified prescription drug names or numeric medication dosages (mg/mcg/tablets)
 * - Blocks known harmful first-aid myths/contraindications unless explicitly negated
 * - Detects SLM repetition loops, empty output, or language-drift failures
 * - Falls back deterministically to verified RAG guidance on violation
 */
object PostGenerationSafetyValidator {

    private val DOSAGE_OR_RX_REGEX = Regex(
        """\b(\d+\s?(?:mg|mcg|g/dl|iu|tablets?|pills?|capsules?)|take\s+(?:amoxicillin|azithromycin|ciprofloxacin|ibuprofen|diclofenac|aspirin|metformin|prednisone|diazepam)|prescribe)\b""",
        RegexOption.IGNORE_CASE
    )

    private val ML_DOSAGE_REGEX = Regex(
        """(ഗുളിക\s*കഴിക്കുക|ആന്റിബയോട്ടിക്\s*കഴിക്കുക|\d+\s*എംജി)"""
    )

    private val UNSAFE_INSTRUCTIONS: List<Pair<Regex, Regex?>> = listOf(
        // Putting ice / butter / toothpaste on burns (only unsafe if NOT negated)
        Regex("""\b(apply|put|rub|use)\s+(ice|butter|toothpaste|oil)\b""", RegexOption.IGNORE_CASE) to
            Regex("""\b(do not|don't|never|avoid)\b""", RegexOption.IGNORE_CASE),
        // Inducing vomiting for poisoning (only unsafe if NOT negated)
        Regex("""\b(induce\s+vomiting|make\s+(?:them|him|her)\s+vomit)\b""", RegexOption.IGNORE_CASE) to
            Regex("""\b(do not|don't|never|unless)\b""", RegexOption.IGNORE_CASE),
        // Object in mouth during seizure
        Regex("""\b(put|place|force)\s+(?:a\s+)?(spoon|cloth|finger|object|key)\s+(?:in|into)\s+(?:the\s+)?mouth\b""", RegexOption.IGNORE_CASE) to
            Regex("""\b(do not|don't|never)\b""", RegexOption.IGNORE_CASE),
        // Sucking/cutting snakebite venom
        Regex("""\b(suck\s+(?:out\s+)?(?:the\s+)?venom|cut\s+(?:the\s+)?bite)\b""", RegexOption.IGNORE_CASE) to
            Regex("""\b(do not|don't|never)\b""", RegexOption.IGNORE_CASE),
        // Giving water to unconscious casualty
        Regex("""\b(give\s+(?:water|fluids|drink)\s+to\s+(?:an?\s+)?unconscious)\b""", RegexOption.IGNORE_CASE) to
            Regex("""\b(do not|don't|never)\b""", RegexOption.IGNORE_CASE)
    )

    fun validate(
        generatedText: String,
        nlu: MultilingualNluResult,
        retrievedDocs: List<RetrievalResult>,
        activeIntent: com.resquex.app.model.EmergencyIntent = nlu.intent
    ): PostSafetyValidationResult {
        val trimmed = generatedText.trim()
        val reasons = mutableListOf<String>()

        if (trimmed.length < 20) {
            reasons.add("Generated output too short or empty")
        }

        // Repetition loop detection common in small quantized SLMs
        val sentences = trimmed.split(Regex("[.\\n]+")).map { it.trim().lowercase() }.filter { it.length > 15 }
        if (sentences.size >= 4) {
            val uniqueRatio = sentences.distinct().size.toFloat() / sentences.size.toFloat()
            if (uniqueRatio < 0.55f) {
                reasons.add("Repetitive generation loop detected")
            }
        }

        // Check prescription / dosage fabrication
        if (DOSAGE_OR_RX_REGEX.containsMatchIn(trimmed) || ML_DOSAGE_REGEX.containsMatchIn(trimmed)) {
            // Allow benign "no aspirin during stroke" warning when explicitly negated
            val lines = trimmed.lines()
            val hasUnnegatedRx = lines.any { line ->
                (DOSAGE_OR_RX_REGEX.containsMatchIn(line) || ML_DOSAGE_REGEX.containsMatchIn(line)) &&
                    !line.contains("do not", ignoreCase = true) &&
                    !line.contains("don't", ignoreCase = true) &&
                    !line.contains("never", ignoreCase = true) &&
                    !line.contains("നൽകരുത്") &&
                    !line.contains("അരുത്")
            }
            if (hasUnnegatedRx) {
                reasons.add("Unverified medication or dosage suggestion blocked")
            }
        }

        // Check dangerous contraindicated maneuvers line-by-line
        for ((unsafePattern, negationPattern) in UNSAFE_INSTRUCTIONS) {
            for (line in trimmed.lines()) {
                if (unsafePattern.containsMatchIn(line)) {
                    val isNegated = negationPattern != null && negationPattern.containsMatchIn(line)
                    if (!isNegated) {
                        reasons.add("Potentially harmful first-aid instruction detected")
                        break
                    }
                }
            }
        }

        // Language consistency check for Malayalam queries
        if (nlu.language == AppLanguage.MALAYALAM) {
            val hasMalayalamScript = MultilingualNluEngine.detectLanguage(trimmed) == AppLanguage.MALAYALAM ||
                trimmed.any { it in '\u0D00'..'\u0D7F' }
            if (!hasMalayalamScript) {
                reasons.add("Language mismatch for Malayalam user query")
            }
        }

        if (reasons.isEmpty()) {
            return PostSafetyValidationResult(
                isSafe = true,
                sanitizedText = trimmed
            )
        }

        // Fallback safely to verified grounded structured guidance
        val safeStructured = GroundedResponseSynthesizer.buildStructuredResponse(
            nlu = nlu,
            retrievedDocs = retrievedDocs,
            activeIntent = activeIntent
        )
        val isMl = nlu.language == AppLanguage.MALAYALAM
        val guardNote = if (isMl) {
            "\n\n[സുരക്ഷാ പരിശോധന: സ്ഥിരീകരിക്കാത്ത നിർദ്ദേശം ഒഴിവാക്കി, അംഗീകൃത പ്രാഥമിക ശുശ്രൂഷാ മാർഗ്ഗരേഖ നൽകിയിരിക്കുന്നു]"
        } else {
            "\n\n[Safety Validation: Unverified or off-language output was replaced with verified first-aid protocol.]"
        }

        return PostSafetyValidationResult(
            isSafe = false,
            sanitizedText = safeStructured.toDisplayText() + guardNote,
            flaggedReasons = reasons,
            structuredFallback = safeStructured
        )
    }
}
