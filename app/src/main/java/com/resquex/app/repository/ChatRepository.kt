package com.resquex.app.repository

import com.resquex.app.emergency.NetworkConnectivityMonitor
import com.resquex.app.rag.ConversationContextManager
import com.resquex.app.rag.OfflineFirstAidPipeline
import com.resquex.app.safety.PostGenerationSafetyValidator
import com.resquex.app.nlp.MultilingualNluEngine

import android.content.Context
import android.util.Log
import com.resquex.app.llm.LlamaCppOfflineQwenEngine
import com.resquex.app.llm.ModelManager
import com.resquex.app.llm.OfflineLlmEngine
import com.resquex.app.llm.QwenChatTemplate
import com.resquex.app.model.ChatMessage
import com.resquex.app.model.ChatMode
import com.resquex.app.model.MessageSender
import com.resquex.app.model.MessageSource
import com.resquex.app.model.MessageStatus
import com.resquex.app.model.ModelStatus
import com.resquex.app.network.OnlineAiService
import com.resquex.app.rag.FirstAidRetriever
import com.resquex.app.safety.EmergencyRouter
import com.resquex.app.safety.SafetyCheckResult
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Central orchestrator and repository for the RESQUE-X emergency chat experience.
 * Orchestrates:
 * 1. Deterministic Emergency Safety Router
 * 2. Cloud AI Service
 * 3. Local Qwen SLM with RAG
 * 4. Zero-AI Verified First-Aid Knowledge Base Fallback
 */
class ChatRepository(
    private val context: Context,
    val modelManager: ModelManager = ModelManager(context),
    val offlineEngine: OfflineLlmEngine = LlamaCppOfflineQwenEngine(),
    val onlineAiService: OnlineAiService = OnlineAiService(),
    val connectivityMonitor: NetworkConnectivityMonitor = NetworkConnectivityMonitor(context)
) {
    val contextManager = ConversationContextManager()

    val isOnline: StateFlow<Boolean> = connectivityMonitor.isOnline

    val isNativeQwenRuntimeAvailable: Boolean
        get() = (offlineEngine as? LlamaCppOfflineQwenEngine)?.isNativeRuntimeAvailable == true

    init {
        connectivityMonitor.start()
    }

    companion object {
        private const val TAG = "ChatRepository"
        val INITIAL_GREETING = ChatMessage(
            text = "Welcome to RESQUE-X Emergency Assistant (English & മലയാളം).\n\nAsk any emergency question in English, Malayalam, or Manglish — works 100% offline with verified medical protocols.\n\n⚠️ IN AN IMMEDIATE LIFE-THREATENING EMERGENCY, CALL 112 FIRST.",
            sender = MessageSender.SYSTEM,
            source = MessageSource.SYSTEM_NOTICE
        )
    }

    private val scope = CoroutineScope(Dispatchers.Default)

    private val _messages = MutableStateFlow<List<ChatMessage>>(listOf(INITIAL_GREETING))
    val messages: StateFlow<List<ChatMessage>> = _messages.asStateFlow()

    private val _chatMode = MutableStateFlow(ChatMode.AUTO)
    val chatMode: StateFlow<ChatMode> = _chatMode.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private var activeJob: Job? = null

    fun setChatMode(mode: ChatMode) {
        _chatMode.value = mode
        Log.i(TAG, "Chat mode switched to: $mode")
    }

    /**
     * Clear all conversation messages and restore initial greeting.
     */
    fun clearConversation() {
        cancelGeneration()
        contextManager.resetSession()
        _messages.value = listOf(INITIAL_GREETING)
    }

    fun resetEmergencyContext() {
        contextManager.resetSession()
    }

    fun retryLastUserMessage() {
        val lastUser = _messages.value.lastOrNull { it.sender == MessageSender.USER } ?: return
        sendMessage(lastUser.text, lastUser.imageBase64, lastUser.imageUri)
    }

    /**
     * Cancels any active generation job.
     */
    fun cancelGeneration() {
        activeJob?.cancel()
        activeJob = null
        offlineEngine.cancelGeneration()
        _isGenerating.value = false

        // Mark any in-progress message as CANCELED
        val currentList = _messages.value.toMutableList()
        val lastIdx = currentList.indexOfLast { it.sender == MessageSender.ASSISTANT && it.status == MessageStatus.SENDING }
        if (lastIdx != -1) {
            val msg = currentList[lastIdx]
            currentList[lastIdx] = msg.copy(
                status = MessageStatus.CANCELED,
                text = if (msg.text.isBlank()) "[Generation cancelled by user]" else msg.text + "\n\n[Generation cancelled]"
            )
            _messages.value = currentList
        }
    }

    /**
     * Primary entry point for submitting a user question.
     * Supports multimodal input (optional imageBase64 and imageUri).
     */
    fun sendMessage(
        userText: String,
        imageBase64: String? = null,
        imageUri: String? = null
    ) {
        val rawQuery = userText.trim()
        val query = if (rawQuery.isEmpty() && !imageBase64.isNullOrBlank()) {
            "Please analyze this injury image and provide emergency first-aid instructions."
        } else {
            rawQuery
        }

        if (query.isEmpty() || _isGenerating.value) return

        val startMs = System.currentTimeMillis()
        val preNlu = MultilingualNluEngine.analyze(query)

        // 1. Append user message
        val userMessage = ChatMessage(
            text = query,
            sender = MessageSender.USER,
            status = MessageStatus.SUCCESS,
            imageBase64 = imageBase64,
            imageUri = imageUri,
            language = preNlu.language
        )
        val assistantMessageId = java.util.UUID.randomUUID().toString()
        val placeholderAssistant = ChatMessage(
            id = assistantMessageId,
            text = "",
            sender = MessageSender.ASSISTANT,
            status = MessageStatus.SENDING,
            source = MessageSource.SYSTEM_NOTICE,
            language = preNlu.language
        )

        _messages.value = _messages.value + userMessage + placeholderAssistant
        _isGenerating.value = true

        activeJob = scope.launch {
            try {
                // 2. Connectivity-Aware Hybrid Routing (Phase 9)
                // Only attempt Cloud AI when network is actually online AND query is not blocked/critical
                val safetyPreCheck = EmergencyRouter.evaluate(query)
                val currentMode = _chatMode.value
                val isCurrentlyOnline = connectivityMonitor.checkCurrentOnline()

                if (safetyPreCheck is SafetyCheckResult.ProceedToAi && currentMode != ChatMode.OFFLINE_ONLY) {
                    if (!isCurrentlyOnline) {
                        if (currentMode == ChatMode.ONLINE_ONLY) {
                            val err = "Device is offline (no active internet connection)."
                            updateMessage(assistantMessageId) {
                                it.copy(
                                    text = "Online AI is currently unavailable because there is no internet connection.\n\nSwitch to Auto or Offline mode to use verified on-device Semantic RAG & Local Qwen.",
                                    source = MessageSource.CLOUD_AI,
                                    status = MessageStatus.ERROR,
                                    errorMessage = err
                                )
                            }
                            return@launch
                        }
                        Log.i(TAG, "Offline detected via NetworkConnectivityMonitor — routing directly to local pipeline without 8s cloud timeout.")
                    } else {
                        val cloudResult = onlineAiService.queryEmergencyAssistant(query, imageBase64)
                        if (cloudResult.isSuccess) {
                            val response = cloudResult.getOrThrow()
                            val cloudDocs = FirstAidRetriever.search(query, topK = 2)
                            val validatedCloud = PostGenerationSafetyValidator.validate(
                                generatedText = response.answerText,
                                nlu = preNlu,
                                retrievedDocs = cloudDocs
                            )
                            val finalText = "${validatedCloud.sanitizedText}\n\nDisclaimer: ${response.disclaimer}"
                            updateMessage(assistantMessageId) {
                                it.copy(
                                    text = finalText,
                                    source = MessageSource.CLOUD_AI,
                                    citations = listOf("${response.provider} (${response.modelName})"),
                                    status = MessageStatus.SUCCESS,
                                    language = preNlu.language,
                                    inferenceLatencyMs = System.currentTimeMillis() - startMs
                                )
                            }
                            contextManager.recordCompletedTurn(
                                userText = query,
                                assistantText = finalText,
                                intent = preNlu.intent,
                                language = preNlu.language,
                                victimType = preNlu.englishNlp.victimType,
                                nextFollowUp = contextManager.inferNextFollowUp(preNlu.intent, false)
                            )
                            return@launch
                        } else {
                            Log.w(TAG, "Cloud AI query failed: ${cloudResult.exceptionOrNull()?.message}. Falling back to offline Semantic RAG.")
                            if (currentMode == ChatMode.ONLINE_ONLY) {
                                val err = cloudResult.exceptionOrNull()?.message ?: "Cloud AI connection failed."
                                updateMessage(assistantMessageId) {
                                    it.copy(
                                        text = "Online AI is currently unavailable.\n\nError: $err\n\nPlease switch to Auto or Offline mode to use on-device emergency guidance.",
                                        source = MessageSource.CLOUD_AI,
                                        status = MessageStatus.ERROR,
                                        errorMessage = err
                                    )
                                }
                                return@launch
                            }
                        }
                    }
                }

                // 3. On-Device Pipeline (Pre-Safety Router + Context Manager + Semantic RAG + Local Qwen + Post-Safety Validator)
                val modelStatus = modelManager.refreshModelStatus()
                val nativeReady = (offlineEngine as? LlamaCppOfflineQwenEngine)?.isNativeRuntimeAvailable == true
                if (modelStatus is ModelStatus.Ready && nativeReady) {
                    val loadRes = offlineEngine.loadModel(modelStatus.modelFile)
                    if (loadRes.isFailure) {
                        Log.w(TAG, "Qwen GGUF load failed: ${loadRes.exceptionOrNull()?.message}")
                    }
                }

                val offlineResult = OfflineFirstAidPipeline.process(
                    userText = query,
                    contextManager = contextManager,
                    offlineEngine = if (nativeReady) offlineEngine else null
                )

                val status = if (offlineResult.safetyBlocked) MessageStatus.ERROR else MessageStatus.SUCCESS
                updateMessage(assistantMessageId) {
                    it.copy(
                        text = offlineResult.displayText,
                        source = offlineResult.source,
                        citations = offlineResult.citations,
                        emergencyCard = offlineResult.emergencyCard,
                        structuredResponse = offlineResult.structuredResponse,
                        language = offlineResult.language,
                        inferenceLatencyMs = System.currentTimeMillis() - startMs,
                        status = status,
                        errorMessage = if (offlineResult.safetyBlocked) "Safety Guardrail Activated" else null
                    )
                }

            } catch (e: Exception) {
                if (e is CancellationException) {
                    Log.d(TAG, "Message processing cancelled.")
                } else {
                    Log.e(TAG, "Unhandled error in sendMessage", e)
                    updateMessage(assistantMessageId) {
                        it.copy(
                            text = "An unexpected error occurred while processing your request: ${e.localizedMessage ?: "Unknown"}",
                            status = MessageStatus.ERROR,
                            errorMessage = e.message
                        )
                    }
                }
            } finally {
                _isGenerating.value = false
            }
        }
    }

    private fun updateMessage(id: String, transform: (ChatMessage) -> ChatMessage) {
        val current = _messages.value.toMutableList()
        val index = current.indexOfFirst { it.id == id }
        if (index != -1) {
            current[index] = transform(current[index])
            _messages.value = current
        }
    }
}
