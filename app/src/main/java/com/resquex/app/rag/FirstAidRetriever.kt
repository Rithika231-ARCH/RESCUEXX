package com.resquex.app.rag

import com.resquex.app.model.AppLanguage
import com.resquex.app.model.FirstAidDocument
import com.resquex.app.nlp.EmergencyNlpProcessor
import com.resquex.app.nlp.MultilingualNluEngine
import com.resquex.app.nlp.VictimType

/**
 * Result returned by the retrieval engine with relevance scoring.
 */
data class RetrievalResult(
    val document: FirstAidDocument,
    val score: Double,
    val matchedKeywords: List<String>,
    val semanticSimilarity: Float = 0f
)

/**
 * Offline hybrid semantic-vector + multilingual lexical retrieval engine.
 * Combines [LocalVectorStore] dense embeddings across English, Malayalam (\u0D00-\u0D7F),
 * and Manglish with weighted medical keyword & fuzzy typo matching.
 */
object FirstAidRetriever {

    private val vectorStore by lazy { LocalVectorStore() }

    private val STOPWORDS = setOf(
        "a", "an", "the", "and", "or", "is", "are", "was", "were", "to", "for",
        "in", "on", "at", "by", "with", "from", "of", "how", "what", "do", "i",
        "my", "me", "you", "he", "she", "it", "they", "we", "can", "should", "help"
    )

    private val SYNONYMS = mapOf(
        "heart" to listOf("cardiac", "cpr", "chest"),
        "heartattack" to listOf("cardiac", "arrest"),
        "breath" to listOf("breathing", "choke", "airway"),
        "breathe" to listOf("breathing", "respiration"),
        "cut" to listOf("wound", "bleed", "bleeding", "laceration"),
        "blood" to listOf("bleed", "bleeding", "hemorrhage"),
        "fire" to listOf("burn", "scald", "heat"),
        "shock" to listOf("electric", "electrocuted", "voltage"),
        "faint" to listOf("unresponsive", "unconscious", "collapse"),
        "passed" to listOf("unconscious", "unresponsive"),
        "fracture" to listOf("broken", "bone", "sprain"),
        "broken" to listOf("fracture", "bone"),
        "allergic" to listOf("allergy", "anaphylaxis", "epipen"),
        "sting" to listOf("allergy", "anaphylaxis", "bee")
    )

    /**
     * Hybrid search combining dense local semantic vector similarity ([LocalVectorStore])
     * with multilingual tokenization, intent classification, and fuzzy typo recovery.
     */
    fun search(
        query: String,
        topK: Int = 2,
        minScoreThreshold: Double = 0.20
    ): List<RetrievalResult> {
        val multilingual = MultilingualNluEngine.analyze(query)
        val vectorHits = vectorStore.search(
            query = query,
            topK = (topK + 3).coerceAtLeast(5),
            minSemanticThreshold = 0.22f
        )

        val lexicalNlp = EmergencyNlpProcessor.analyze(multilingual.searchQueryEn)
        val normalizedTokens = lexicalNlp.normalizedTokens
        val expandedTokens = mutableSetOf<String>()
        expandedTokens.addAll(normalizedTokens)
        for (token in normalizedTokens) {
            SYNONYMS[token]?.let { expandedTokens.addAll(it) }
        }

        val resultsByDocId = mutableMapOf<String, RetrievalResult>()

        // Seed from semantic vector hits first
        for (hit in vectorHits) {
            val blendedScore = hit.combinedScore
            if (blendedScore >= minScoreThreshold) {
                resultsByDocId[hit.document.id] = RetrievalResult(
                    document = hit.document,
                    score = blendedScore,
                    matchedKeywords = hit.matchedConceptTerms,
                    semanticSimilarity = hit.semanticSimilarity
                )
            }
        }

        // Fuse lexical/fuzzy scoring (especially for edge-case English synonyms)
        if (normalizedTokens.isNotEmpty()) {
            for (doc in FirstAidKnowledgeBase.documents) {
                var lexScore = 0.0
                val matched = mutableListOf<String>()

                val categoryTokens = tokenize(doc.category)
                if (categoryTokens.any { cat -> expandedTokens.any { t -> t == cat || EmergencyNlpProcessor.isFuzzyMatch(t, cat, 1) } }) {
                    lexScore += 3.0
                    matched.add(doc.category)
                }

                val titleTokens = tokenize(doc.title)
                for (t in titleTokens) {
                    if (expandedTokens.any { et -> et == t || EmergencyNlpProcessor.isFuzzyMatch(et, t, 1) }) {
                        lexScore += 2.0
                        matched.add(t)
                    }
                }

                for (kw in doc.keywords) {
                    val kwTokens = tokenize(kw)
                    if (kwTokens.any { kt -> expandedTokens.any { et -> et == kt || EmergencyNlpProcessor.isFuzzyMatch(et, kt, 1) } }) {
                        lexScore += 2.5
                        matched.add(kw)
                    }
                }

                val stepTokens = doc.steps.flatMap { tokenize(it) }.toSet()
                for (st in stepTokens) {
                    if (st in normalizedTokens) {
                        lexScore += 0.5
                    }
                }

                val normalizedLexScore = lexScore / (normalizedTokens.size * 2.0).coerceAtLeast(1.0)
                val existing = resultsByDocId[doc.id]
                if (existing != null) {
                    val combined = (existing.score * 0.55) + (normalizedLexScore * 0.45)
                    resultsByDocId[doc.id] = existing.copy(
                        score = maxOf(existing.score, combined),
                        matchedKeywords = (existing.matchedKeywords + matched).distinct()
                    )
                } else if (vectorHits.isNotEmpty() && normalizedLexScore >= minScoreThreshold + 0.15 && matched.size >= 2) {
                    resultsByDocId[doc.id] = RetrievalResult(
                        document = doc,
                        score = normalizedLexScore,
                        matchedKeywords = matched.distinct(),
                        semanticSimilarity = 0f
                    )
                }
            }
        }

        // Preserve clinical precedence when active arterial/severe bleeding is described alongside "wound"
        val queryLower = multilingual.searchQueryEn.lowercase()
        val hasBleedingWithoutMinorOrBite = (queryLower.contains("blood") || queryLower.contains("bleed")) &&
            !queryLower.contains("minor") && !queryLower.contains("snake") && !queryLower.contains("bite")

        return resultsByDocId.values
            .map { res ->
                if (hasBleedingWithoutMinorOrBite && res.document.id == "DOC-BLEED-01") {
                    res.copy(score = res.score + 0.25)
                } else {
                    res
                }
            }
            .filter { it.score >= minScoreThreshold }
            .sortedByDescending { it.score }
            .take(topK)
    }

    /**
     * Construct a grounded prompt with retrieved context and NLP triage insights for Qwen SLM inference.
     */
    fun buildGroundedPrompt(
        userQuery: String,
        retrievedDocs: List<RetrievalResult>
    ): String = buildGroundedPrompt(
        userQuery = userQuery,
        retrievedDocs = retrievedDocs,
        conversationContextSummary = "",
        targetLanguage = MultilingualNluEngine.detectLanguage(userQuery)
    )

    fun buildGroundedPrompt(
        userQuery: String,
        retrievedDocs: List<RetrievalResult>,
        conversationContextSummary: String,
        targetLanguage: AppLanguage
    ): String {
        val nlpAnalysis = MultilingualNluEngine.analyze(userQuery).englishNlp
        val contextText = if (retrievedDocs.isNotEmpty()) {
            retrievedDocs.joinToString("\n\n---\n\n") { it.document.toGroundedContextString() }
        } else {
            "No specific matching first-aid protocol found in the local knowledge base."
        }

        val demographicNote = when (nlpAnalysis.victimType) {
            VictimType.INFANT -> "\nCRITICAL PATIENT NOTE: Patient appears to be an INFANT/BABY. Apply pediatric resuscitation & choking protocols strictly."
            VictimType.CHILD -> "\nCRITICAL PATIENT NOTE: Patient appears to be a CHILD. Adjust compressions and techniques for pediatric care."
            else -> ""
        }

        val langInstruction = when (targetLanguage) {
            AppLanguage.MALAYALAM -> "6. LANGUAGE: Respond strictly in simple, clear MALAYALAM (മലയാളം). Do NOT switch to English except standard emergency numbers (112) or acronyms like CPR/AED/FAST."
            AppLanguage.MIXED -> "6. LANGUAGE: Respond in clear, simple English (or Malayalam if the user asked in Malayalam script), keeping emergency instructions concise."
            AppLanguage.ENGLISH -> "6. LANGUAGE: Respond in clear, simple English suitable for a stressed bystander."
        }

        val sessionSection = if (conversationContextSummary.isNotBlank()) {
            "\nACTIVE EMERGENCY CONTEXT:\n$conversationContextSummary\n"
        } else ""

        return """
You are RESQUE-X, an emergency first-aid AI assistant running on the user's mobile device.
CRITICAL INSTRUCTIONS:
1. Base your answer strictly on the verified first-aid guidance provided below.
2. If the verified guidance does not contain sufficient information to answer safely, explicitly state:
"The verified emergency first-aid knowledge base does not contain sufficient guidance on this topic. Please contact local emergency services (112 / 911) or a healthcare professional immediately."
3. Do NOT invent medical procedures, drug dosages, or unverified treatments.
4. Always prioritize urgent life-saving steps (call 112 when life-threatening) and state applicable warnings.$demographicNote
5. Organize output clearly with sections: Emergency Alert (if critical), Immediate Actions, Step-by-Step Instructions, Important Precautions, When to Seek Emergency Assistance, and cite the Knowledge Source at the end.
$langInstruction
$sessionSection
VERIFIED FIRST-AID CONTEXT:
$contextText

USER QUESTION:
$userQuery

GROUNDED FIRST-AID RESPONSE:
        """.trimIndent()
    }

    /**
     * Formats verified guidance directly for display when no AI model is active.
     */
    fun formatDirectFallbackResponse(query: String, retrievedDocs: List<RetrievalResult>): String {
        if (retrievedDocs.isEmpty()) {
            return """
⚠️ Offline AI is not installed, and no specific first-aid document directly matched your question: "$query".

IMMEDIATE RECOMMENDATION:
• If someone is experiencing a life-threatening medical emergency (unconscious, not breathing, severe bleeding, chest pain, or choking), call 112 or 911 immediately.
• You can browse our verified emergency categories using the 'Emergency Categories' screen in the top bar.
            """.trimIndent()
        }

        val topDoc = retrievedDocs.first().document
        val stepsFormatted = topDoc.steps.mapIndexed { idx, step -> "${idx + 1}. $step" }.joinToString("\n")
        val warningsFormatted = if (topDoc.warnings.isNotEmpty()) {
            "\n\nCRITICAL WARNINGS & CONTRAINDICATIONS:\n" + topDoc.warnings.joinToString("\n") { "• $it" }
        } else ""

        val emergencyWhen = if (topDoc.whenToCallAmbulance.isNotEmpty()) {
            "\n\nWHEN TO CALL 112 / 911 IMMEDIATELY:\n" + topDoc.whenToCallAmbulance.joinToString("\n") { "• $it" }
        } else ""

        return """
[VERIFIED FIRST-AID PROTOCOL: ${topDoc.title.uppercase()}]
(Offline AI model is not installed. Guidance retrieved directly from reviewed local knowledge base)

ACTION STEPS:
$stepsFormatted$warningsFormatted$emergencyWhen

Source: ${topDoc.sourceName} (${topDoc.sourceReference})
Reviewed: ${topDoc.reviewDate} (v${topDoc.version})
        """.trimIndent()
    }

    private fun tokenize(text: String): List<String> {
        return text.lowercase()
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() && it !in STOPWORDS && it.length > 1 }
    }
}
