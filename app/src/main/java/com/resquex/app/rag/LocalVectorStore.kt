package com.resquex.app.rag

import com.resquex.app.model.EmergencyIntent
import com.resquex.app.model.FirstAidDocument
import com.resquex.app.nlp.MultilingualNluEngine

/**
 * Vector index entry pairing a verified [FirstAidDocument] with its precomputed semantic vector.
 */
data class IndexedDocumentVector(
    val document: FirstAidDocument,
    val embedding: FloatArray,
    val intentTag: EmergencyIntent
)

data class VectorSearchHit(
    val document: FirstAidDocument,
    val semanticSimilarity: Float,
    val combinedScore: Double,
    val matchedConceptTerms: List<String>
)

/**
 * Local in-memory dense vector store for offline semantic RAG retrieval.
 * Operates completely on-device with zero external network or database latency.
 */
class LocalVectorStore(
    private val embedder: SemanticEmbeddingEngine = LocalSemanticEmbedder,
    documents: List<FirstAidDocument> = FirstAidKnowledgeBase.documents
) {
    private val index: List<IndexedDocumentVector> by lazy {
        documents.map { doc ->
            val searchableText = buildString {
                append(doc.category).append(' ')
                append(doc.title).append(' ')
                append(doc.keywords.joinToString(" ")).append(' ')
                append(doc.steps.take(3).joinToString(" ")).append(' ')
                append(doc.warnings.take(2).joinToString(" "))
            }
            IndexedDocumentVector(
                document = doc,
                embedding = embedder.embed(searchableText),
                intentTag = mapDocToIntent(doc)
            )
        }
    }

    fun search(
        query: String,
        topK: Int = 3,
        minSemanticThreshold: Float = 0.24f
    ): List<VectorSearchHit> {
        val trimmed = query.trim()
        if (trimmed.isBlank()) return emptyList()

        val nlu = MultilingualNluEngine.analyze(trimmed)
        val queryVec = embedder.embed("${nlu.originalQuery} ${nlu.searchQueryEn}")
        val queryTokens = nlu.tokens.toSet()

        val scored = index.mapNotNull { entry ->
            val cosine = LocalSemanticEmbedder.cosineSimilarity(queryVec, entry.embedding)
            val doc = entry.document
            val docKeywordTokens = doc.keywords.flatMap { MultilingualNluEngine.tokenize(it) }.toSet()
            val titleTokens = MultilingualNluEngine.tokenize("${doc.category} ${doc.title}").toSet()

            val matchedTerms = mutableListOf<String>()
            var lexicalBonus = 0.0

            val expandedTokens = MultilingualNluEngine.tokenize(nlu.searchQueryEn).toSet()
            val expandedEnLower = " ${nlu.searchQueryEn.lowercase()} "
            val trimmedLower = " ${trimmed.lowercase()} "
            for (kw in doc.keywords) {
                val kwLower = kw.lowercase().trim()
                val hit = if (kwLower.contains(' ')) {
                    expandedEnLower.contains(" $kwLower ") || trimmedLower.contains(" $kwLower ")
                } else {
                    expandedTokens.contains(kwLower) || queryTokens.contains(kwLower)
                }
                if (hit) {
                    lexicalBonus += if (kw.contains(' ')) 0.18 else 0.10
                    matchedTerms.add(kw)
                }
            }

            val overlap = queryTokens.intersect(docKeywordTokens + titleTokens)
            lexicalBonus += (overlap.size * 0.04)

            val intentBoost = if (nlu.intent != EmergencyIntent.UNKNOWN && nlu.intent == entry.intentTag) {
                0.24 * nlu.intentConfidence
            } else {
                0.0
            }

            val combined = (cosine * 0.65) + lexicalBonus.coerceAtMost(0.45) + intentBoost

            // Strict threshold guard: reject non-medical queries (e.g., car repair, coding, weather)
            val conceptHit = (0 until 64).any { idx ->
                val dim = (LocalSemanticEmbedder.embeddingDimension - 64) + idx
                queryVec[dim] > 0f && entry.embedding[dim] > 0f
            }
            val passesThreshold = (conceptHit && cosine >= minSemanticThreshold) ||
                (matchedTerms.isNotEmpty() && cosine >= 0.15f) ||
                (intentBoost > 0.18 && combined >= 0.30)

            if (!passesThreshold || combined < 0.22) {
                null
            } else {
                VectorSearchHit(
                    document = doc,
                    semanticSimilarity = cosine,
                    combinedScore = combined,
                    matchedConceptTerms = matchedTerms.distinct()
                )
            }
        }

        return scored
            .sortedByDescending { it.combinedScore }
            .take(topK)
    }

    private fun mapDocToIntent(doc: FirstAidDocument): EmergencyIntent = when (doc.id) {
        "DOC-CPR-01" -> EmergencyIntent.CARDIAC_ARREST
        "DOC-UNCONSCIOUS-01" -> EmergencyIntent.UNCONSCIOUSNESS
        "DOC-BLEED-01" -> EmergencyIntent.SEVERE_BLEEDING
        "DOC-CHOKE-01" -> EmergencyIntent.CHOKING
        "DOC-BURN-01" -> EmergencyIntent.BURNS
        "DOC-ELEC-01" -> EmergencyIntent.ELECTRIC_SHOCK
        "DOC-STROKE-01" -> EmergencyIntent.STROKE
        "DOC-ALLERGY-01" -> EmergencyIntent.ANAPHYLAXIS
        "DOC-SEIZURE-01" -> EmergencyIntent.SEIZURES
        "DOC-FRACTURE-01" -> EmergencyIntent.FRACTURES_TRAUMA
        "DOC-HEAT-01" -> EmergencyIntent.HEAT_STROKE
        "DOC-POISON-01" -> EmergencyIntent.POISONING
        "DOC-BREATHING-01" -> EmergencyIntent.BREATHING_DIFFICULTY
        "DOC-SHOCK-01" -> EmergencyIntent.SHOCK
        "DOC-WOUND-01" -> EmergencyIntent.WOUNDS_INJURIES
        "DOC-GENERAL-01" -> EmergencyIntent.GENERAL_FIRST_AID
        else -> EmergencyIntent.UNKNOWN
    }
}
