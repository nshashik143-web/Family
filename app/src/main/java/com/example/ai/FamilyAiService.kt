package com.example.ai

import android.util.Log
import com.example.data.FamilyMember
import com.example.data.computeGenerationMap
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

private const val TAG = "FamilyAiService"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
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

data class ChatMessage(
    val id: String,
    val isUser: Boolean,
    val text: String,
)

sealed interface AiStreamState {
    data object Idle : AiStreamState
    data object Loading : AiStreamState
    data class Streaming(val text: String) : AiStreamState
    data class Success(val text: String) : AiStreamState
    data class Error(val message: String) : AiStreamState
}

/**
 * Firebase AI Logic client for the Family Tree Album.
 * Uses lazy gemini-4-hydrogen (ThinkingLevel.LOW) with automatic split-timeout failover
 * to gemini-3.5-flash-lite (ThinkingLevel.MINIMAL).
 */
class FamilyAiService {

    private fun createModel(modelName: String, level: ThinkingLevel): GenerativeModel =
        Firebase.ai.generativeModel(
            modelName = modelName,
            systemInstruction = content {
                text(
                    "You are a warm, thoughtful family archivist helping preserve an heirloom family tree album. " +
                        "Write clearly in natural, heartfelt prose grounded strictly in the provided family tree facts. " +
                        "Never invent fictional dates, names, or events that are not provided."
                )
            },
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            }
        )

    private val primaryModel: GenerativeModel by lazy {
        createModel(modelName = PRIMARY_MODEL, level = ThinkingLevel.LOW)
    }

    private val fallbackModel: GenerativeModel by lazy {
        createModel(modelName = FALLBACK_MODEL, level = ThinkingLevel.MINIMAL)
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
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
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient failure; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallbackModel) }
    }

    suspend fun streamMemberBio(
        name: String,
        years: String,
        spouse: String,
        parentName: String?,
        existingNotes: String,
        onChunk: (String) -> Unit,
    ): String {
        val prompt = buildString {
            appendLine("Write a concise, warm 2–3 sentence heirloom album biography for this family member.")
            appendLine("Only use the facts provided below; do not invent extra dates or fictional details.")
            appendLine("Name: $name")
            if (years.isNotBlank()) appendLine("Years: $years")
            if (spouse.isNotBlank()) appendLine("Spouse / Partner: $spouse")
            if (!parentName.isNullOrBlank()) appendLine("Parent: $parentName")
            if (existingNotes.isNotBlank()) {
                appendLine("Rough notes to polish: $existingNotes")
            } else {
                appendLine("No rough notes yet—write a gentle placeholder keepsake introduction reflecting their place in the family.")
            }
            appendLine("Output plain text only (no markdown headings or bullet points).")
        }

        return streamPrompt(prompt, onChunk)
    }

    suspend fun streamFamilyChronicle(
        members: List<FamilyMember>,
        onChunk: (String) -> Unit,
    ): String {
        val context = formatFamilyContext(members)
        val prompt = """
            Write a warm, readable family chronicle summarizing the generations below.
            Include:
            1) A short opening paragraph about the family as a whole
            2) A brief generation-by-generation walkthrough mentioning names, years, spouses, and stories
            3) Two thoughtful interview questions to capture missing memories
            Keep it concise (under 240 words) and strictly grounded in these facts:

            $context
        """.trimIndent()
        return streamPrompt(prompt, onChunk)
    }

    suspend fun streamChatReply(
        members: List<FamilyMember>,
        history: List<ChatMessage>,
        userQuestion: String,
        onChunk: (String) -> Unit,
    ): String {
        val familyContext = formatFamilyContext(members)
        val chatHistory = buildList<Content> {
            add(
                content("user") {
                    text("Here is my current family tree data for reference:\n\n$familyContext")
                }
            )
            add(
                content("model") {
                    text("I have your family tree ready. Ask me anything about relationships, stories, or memories to record.")
                }
            )
            history.takeLast(12).forEach { msg ->
                add(
                    content(if (msg.isUser) "user" else "model") {
                        text(msg.text)
                    }
                )
            }
        }

        return runWithFallback { model ->
            val chat = model.startChat(history = chatHistory)
            val accumulated = StringBuilder()
            chat.sendMessageStream(userQuestion).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    private suspend fun streamPrompt(prompt: String, onChunk: (String) -> Unit): String {
        return runWithFallback { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                    onChunk(accumulated.toString())
                }
            }
            accumulated.toString()
        }
    }

    private fun formatFamilyContext(members: List<FamilyMember>): String {
        if (members.isEmpty()) return "No family members added yet."
        val byId = members.associateBy { it.id }
        val genMap = computeGenerationMap(members)
        val grouped = members.groupBy { genMap[it.id] ?: 1 }.toSortedMap()

        return buildString {
            grouped.forEach { (gen, list) ->
                appendLine("Generation $gen:")
                list.forEach { m ->
                    val parentName = byId[m.parentId]?.name
                    val parts = mutableListOf<String>()
                    parts.add("- ${m.name}")
                    if (m.years.isNotBlank()) parts.add("(${m.years})")
                    if (m.spouse.isNotBlank()) parts.add("spouse: ${m.spouse}")
                    if (!parentName.isNullOrBlank()) parts.add("child of: $parentName")
                    if (m.notes.isNotBlank()) parts.add("story: \"${m.notes}\"")
                    appendLine(parts.joinToString(" | "))
                }
            }
        }.trim()
    }
}
