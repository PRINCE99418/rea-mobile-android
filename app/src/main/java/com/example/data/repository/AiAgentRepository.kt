package com.example.data.repository

import android.util.Log
import com.example.domain.model.AnalysisReport
import com.example.domain.model.ChatMessage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeout

private const val TAG = "AiAgentRepository"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

private const val SYSTEM_PROMPT = """
You are REA Mobile Agent (inspired by morluto/rea v7.2.0 — Reverse Engineer Anything).
You help mobile engineers and learners inspect, understand, and reimagine software artifacts on Android.
Strict evidence-first rules:
1. Ground every technical claim in the provided extracted evidence (headers, sections, symbols, strings, URLs, clusters, ABI flags, limitations).
2. Clearly distinguish VERIFIED facts (seen directly in evidence) from INFERRED hypotheses.
3. Always state limitations honestly when data is stripped, minified, or capped.
4. Keep explanations clear, concise, and easy to read on a phone screen using short headings and bullet points.
5. Support English and Hinglish naturally if the user writes in Hinglish.
6. Only assist with legitimate analysis, security auditing, interoperability, and educational reverse engineering.
"""

class AiAgentRepository {

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content { text(SYSTEM_PROMPT.trimIndent()) },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryModel by lazy {
        // gemini-4-hydrogen defaults to HIGH and rejects MINIMAL; LOW keeps latency low safely.
        createModel(modelName = "gemini-4-hydrogen", level = ThinkingLevel.LOW)
    }

    private val fallbackModel by lazy {
        createModel(modelName = "gemini-3.5-flash-lite", level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) return true
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primaryModel) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) throw e
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun streamReply(
        history: List<ChatMessage>,
        userQuestion: String,
        activeReport: AnalysisReport?,
        onChunk: (String) -> Unit
    ): String {
        val sdkHistory: List<Content> = history.takeLast(10).map { msg ->
            content(role = if (msg.role == "model") "model" else "user") {
                text(msg.content)
            }
        }

        val groundedPrompt = buildString {
            if (activeReport != null) {
                appendLine("=== ACTIVE ARTIFACT EVIDENCE ===")
                appendLine("File: ${activeReport.fileName} (${activeReport.targetType.displayName})")
                appendLine("SHA-256: ${activeReport.sha256}")
                appendLine("Entropy: ${String.format("%.2f", activeReport.entropy)} / 8.00")
                appendLine("Summary: ${activeReport.summary}")
                if (activeReport.keyFacts.isNotEmpty()) {
                    appendLine("Key Facts:")
                    activeReport.keyFacts.forEach { (k, v) -> appendLine("- $k: $v") }
                }
                if (activeReport.toolchains.isNotEmpty()) {
                    appendLine("Toolchains: ${activeReport.toolchains.joinToString(", ")}")
                }
                if (activeReport.abiNotes.isNotEmpty()) {
                    appendLine("ABI Notes: ${activeReport.abiNotes.joinToString("; ")}")
                }
                if (activeReport.evidence.isNotEmpty()) {
                    appendLine("Evidence Items:")
                    activeReport.evidence.take(12).forEach { ev ->
                        appendLine("- [${ev.confidence.label}] (${ev.category}) ${ev.title}: ${ev.detail.take(260)}")
                    }
                }
                if (activeReport.clusters.isNotEmpty()) {
                    appendLine("Clusters:")
                    activeReport.clusters.forEach { c -> appendLine("- ${c.name} (${c.count}): ${c.summary}") }
                }
                if (activeReport.detectedUrls.isNotEmpty()) {
                    appendLine("URLs: ${activeReport.detectedUrls.take(15).joinToString(", ")}")
                }
                if (activeReport.symbols.isNotEmpty()) {
                    appendLine("Top Symbols: ${activeReport.symbols.take(25).joinToString(", ") { it.name }}")
                }
                if (activeReport.limitations.isNotEmpty()) {
                    appendLine("Limitations: ${activeReport.limitations.joinToString("; ")}")
                }
                appendLine("=== END EVIDENCE ===\n")
            }
            append(userQuestion)
        }

        return runWithFallback { model ->
            val chat = model.startChat(history = sdkHistory)
            val buffer = StringBuilder()
            chat.sendMessageStream(groundedPrompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                    onChunk(buffer.toString())
                }
            }
            buffer.toString()
        }
    }
}
