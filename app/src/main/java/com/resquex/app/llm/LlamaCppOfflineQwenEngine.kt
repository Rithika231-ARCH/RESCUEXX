package com.resquex.app.llm

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Tuned inference hyperparameters for Qwen2.5-0.5B-Instruct (Q4_K_M) in mobile emergency scenarios.
 */
data class QwenGenerationConfig(
    val contextLength: Int = 2048,
    val threads: Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4),
    val temperature: Float = 0.25f,
    val topP: Float = 0.90f,
    val repeatPenalty: Float = 1.15f,
    val defaultMaxTokens: Int = 320
)

/**
 * llama.cpp-backed inference engine for offline Qwen Small Language Models.
 * Provides thread-safe inference, model reuse, OOM recovery, streaming generation, and cancellation.
 */
class LlamaCppOfflineQwenEngine(
    val config: QwenGenerationConfig = QwenGenerationConfig()
) : OfflineLlmEngine {

    companion object {
        private const val TAG = "OfflineQwenEngine"
        private const val GGUF_MAGIC = 0x46554747 // 'GGUF' in little-endian

        // JNI Library Status
        private var isNativeLibraryLoaded = false
        init {
            try {
                System.loadLibrary("llama-android")
                isNativeLibraryLoaded = true
                Log.i(TAG, "libllama-android.so successfully loaded.")
            } catch (e: UnsatisfiedLinkError) {
                isNativeLibraryLoaded = false
                Log.w(TAG, "libllama-android.so not found for host/device architecture: ${e.message}")
            } catch (t: Throwable) {
                isNativeLibraryLoaded = false
                Log.e(TAG, "Error initializing native library", t)
            }
        }
    }

    val isNativeRuntimeAvailable: Boolean
        get() = isNativeLibraryLoaded

    private val inferenceMutex = Mutex()
    private val inferenceDispatcher = Dispatchers.Default.limitedParallelism(1)

    private var loadedModelFile: File? = null
    private var nativeModelHandle: Long = 0L

    @Volatile
    private var isCancelled = false

    override val isModelLoaded: Boolean
        get() = loadedModelFile != null && loadedModelFile!!.exists() &&
            (!isNativeLibraryLoaded || nativeModelHandle != 0L)

    /**
     * Validates and loads the GGUF model into native memory with OOM protection.
     * Reuses already loaded model instance if the file has not changed.
     */
    override suspend fun loadModel(modelFile: File): Result<Unit> = withContext(inferenceDispatcher) {
        inferenceMutex.withLock {
            try {
                if (!modelFile.exists() || modelFile.length() < 1024) {
                    return@withLock Result.failure(
                        IllegalArgumentException("Model file does not exist or is too small: ${modelFile.absolutePath}")
                    )
                }

                // If identical model is already loaded, reuse it
                if (loadedModelFile?.absolutePath == modelFile.absolutePath &&
                    (nativeModelHandle != 0L || !isNativeLibraryLoaded)
                ) {
                    Log.d(TAG, "Reusing already loaded Qwen model: ${modelFile.name}")
                    return@withLock Result.success(Unit)
                }

                // Verify GGUF header integrity
                if (!verifyGgufHeader(modelFile)) {
                    return@withLock Result.failure(
                        IllegalStateException("Invalid GGUF format: Magic header verification failed for ${modelFile.name}")
                    )
                }

                if (!isNativeLibraryLoaded) {
                    return@withLock Result.failure(
                        IllegalStateException(
                            "GGUF model verified (${modelFile.name}), but native llama.cpp runtime (libllama-android.so) is not packaged in this APK."
                        )
                    )
                }

                // Unload previous model before allocating a new context
                unloadModelInternal()

                val handle = nativeLoadModel(modelFile.absolutePath, config.threads)
                if (handle == 0L) {
                    return@withLock Result.failure(
                        RuntimeException("nativeLoadModel returned 0 pointer. Failed to allocate native context.")
                    )
                }
                nativeModelHandle = handle
                loadedModelFile = modelFile
                Log.i(
                    TAG,
                    "Initialized Qwen SLM (${modelFile.name}, threads=${config.threads}, ctx=${config.contextLength})"
                )
                Result.success(Unit)
            } catch (oom: OutOfMemoryError) {
                unloadModelInternal()
                loadedModelFile = null
                Log.e(TAG, "OutOfMemoryError loading Qwen model", oom)
                Result.failure(RuntimeException("Insufficient device RAM to load ${modelFile.name}. Using Semantic RAG offline mode instead.", oom))
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load Qwen model", e)
                Result.failure(e)
            }
        }
    }

    /**
     * Streams generated tokens asynchronously when native llama.cpp JNI runtime is active.
     */
    override fun generate(prompt: String, maxTokens: Int): Flow<String> = flow {
        isCancelled = false
        val model = loadedModelFile ?: throw IllegalStateException("Model is not loaded. Call loadModel() first.")
        val boundedMaxTokens = maxTokens.coerceIn(64, config.defaultMaxTokens)

        inferenceMutex.withLock {
            if (isCancelled) return@flow

            if (!isNativeLibraryLoaded || nativeModelHandle == 0L) {
                throw IllegalStateException(
                    "Native llama.cpp JNI runtime (libllama-android.so) unavailable for ${model.name}."
                )
            }

            try {
                nativeGenerateStream(nativeModelHandle, prompt, boundedMaxTokens) { token ->
                    if (isCancelled) {
                        false
                    } else {
                        kotlinx.coroutines.runBlocking {
                            emit(token)
                        }
                        true
                    }
                }
            } catch (oom: OutOfMemoryError) {
                unloadModelInternal()
                throw RuntimeException("Device memory exhausted during Qwen inference.", oom)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                emit("\n[Inference Error: ${e.message}]")
            }
        }
    }.flowOn(inferenceDispatcher)

    override fun cancelGeneration() {
        isCancelled = true
        Log.d(TAG, "Generation cancellation requested.")
    }

    override fun unloadModel() {
        kotlinx.coroutines.runBlocking(inferenceDispatcher) {
            inferenceMutex.withLock {
                unloadModelInternal()
                loadedModelFile = null
            }
        }
    }

    private fun unloadModelInternal() {
        if (isNativeLibraryLoaded && nativeModelHandle != 0L) {
            try {
                nativeFreeModel(nativeModelHandle)
            } catch (e: Throwable) {
                Log.e(TAG, "Error freeing native model handle", e)
            }
            nativeModelHandle = 0L
        }
    }

    /**
     * Verifies that the file starts with the valid GGUF magic bytes (0x47 0x47 0x55 0x46).
     */
    private fun verifyGgufHeader(file: File): Boolean {
        return try {
            FileInputStream(file).use { fis ->
                val buffer = ByteArray(4)
                val read = fis.read(buffer)
                if (read < 4) return false
                val magic = ByteBuffer.wrap(buffer).order(ByteOrder.LITTLE_ENDIAN).int
                magic == GGUF_MAGIC
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to read GGUF header", e)
            false
        }
    }

    // JNI External Declarations for llama.cpp integration
    private external fun nativeLoadModel(path: String, threads: Int): Long
    private external fun nativeFreeModel(handle: Long)
    private external fun nativeGenerateStream(
        handle: Long,
        prompt: String,
        maxTokens: Int,
        callback: (String) -> Boolean
    )
}
