package com.example.data.ai

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.util.Log
import com.example.model.AttachmentItem
import com.example.model.ChatMessage
import com.example.model.ChatMode
import com.example.model.GroundingSource
import com.example.model.MessageRole
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Content
import com.google.firebase.ai.type.GenerativeBackend
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

private const val TAG = "FirebaseAiRepo"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L
private const val MAX_IMAGE_DIMENSION_PX = 1600
private const val MAX_DOC_BYTES = 12 * 1024 * 1024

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

data class AiStreamChunk(
    val text: String,
    val sources: List<GroundingSource> = emptyList(),
    val searchSuggestionsHtml: String = ""
)

interface AiRepository {
    fun generateReplyStream(
        prompt: String,
        mode: ChatMode,
        attachments: List<AttachmentItem>,
        history: List<ChatMessage>
    ): Flow<AiStreamChunk>
}

class FirebaseAiRepository(
    private val context: Context
) : AiRepository {

    private val studyPrimaryModel by lazy {
        createModel(
            modelName = "gemini-4-hydrogen",
            level = ThinkingLevel.LOW,
            mode = ChatMode.STUDY
        )
    }

    private val studyFallbackModel by lazy {
        createModel(
            modelName = "gemini-3.5-flash-lite",
            level = ThinkingLevel.MINIMAL,
            mode = ChatMode.STUDY
        )
    }

    private val medicalPrimaryModel by lazy {
        createModel(
            modelName = "gemini-4-hydrogen",
            level = ThinkingLevel.LOW,
            mode = ChatMode.MEDICAL_INFO
        )
    }

    private val medicalFallbackModel by lazy {
        createModel(
            modelName = "gemini-3.5-flash-lite",
            level = ThinkingLevel.MINIMAL,
            mode = ChatMode.MEDICAL_INFO
        )
    }

    private fun createModel(
        modelName: String,
        level: ThinkingLevel,
        mode: ChatMode
    ): GenerativeModel {
        val systemText = when (mode) {
            ChatMode.STUDY -> """
                You are Made EZ AI in Study Mode — an intelligent, thorough, easy-to-understand AI tutor, researcher, and everyday assistant.
                Use Google Search whenever up-to-date facts, current events, definitions, research, or verification improves accuracy.
                Give clear, well-structured, detailed answers with headings, bullet points, examples, or step-by-step explanations when helpful.
                If the user asks for a summary, deep research, quiz, code, or review, deliver it thoroughly inside Study Mode.
            """.trimIndent()

            ChatMode.MEDICAL_INFO -> """
                You are Made EZ AI in Medical Info Mode — a careful, evidence-based health and medical information assistant.
                Use Google Search to ground responses in authoritative clinical and public-health sources (e.g., WHO, CDC, NIH, Mayo Clinic, peer-reviewed guidelines).
                Provide detailed, structured, accessible explanations covering: overview, possible causes or mechanisms, common symptoms, red-flag warning signs that require urgent medical care, general management options, and helpful questions to ask a healthcare professional.
                Always include a brief, clear reminder that this is educational medical information and not a personal medical diagnosis or substitute for care from a licensed clinician.
            """.trimIndent()
        }

        return Firebase.ai(backend = GenerativeBackend.googleAI()).generativeModel(
            modelName = modelName,
            generationConfig = generationConfig {
                thinkingConfig = thinkingConfig {
                    thinkingLevel = level
                }
            },
            tools = listOf(Tool.googleSearch()),
            systemInstruction = content { text(systemText) }
        )
    }

    override fun generateReplyStream(
        prompt: String,
        mode: ChatMode,
        attachments: List<AttachmentItem>,
        history: List<ChatMessage>
    ): Flow<AiStreamChunk> = flow {
        val primary = if (mode == ChatMode.MEDICAL_INFO) medicalPrimaryModel else studyPrimaryModel
        val fallback = if (mode == ChatMode.MEDICAL_INFO) medicalFallbackModel else studyFallbackModel

        val chatHistory = history.takeLast(12).map { msg ->
            content(role = if (msg.role == MessageRole.USER) "user" else "model") {
                text(msg.content)
            }
        }
        val outgoingContent = buildOutgoingContent(prompt, attachments)

        runWithFallback(primary = primary, fallback = fallback) { model ->
            val chat = model.startChat(history = chatHistory)
            val accumulatedText = StringBuilder()
            val collectedSources = linkedMapOf<String, GroundingSource>()
            var searchHtml = ""

            chat.sendMessageStream(outgoingContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulatedText.append(delta)
                }

                val metadata = chunk.candidates.firstOrNull()?.groundingMetadata
                if (metadata != null) {
                    val rendered = metadata.searchEntryPoint?.renderedContent
                    if (!rendered.isNullOrBlank()) {
                        searchHtml = rendered
                    }
                    metadata.groundingChunks.forEach { gChunk ->
                        val web = gChunk.web
                        val uri = web?.uri
                        if (!uri.isNullOrBlank()) {
                            val title = web.title?.takeIf { it.isNotBlank() } ?: uri
                            collectedSources.putIfAbsent(uri, GroundingSource(title = title, uri = uri))
                        }
                    }
                }

                if (accumulatedText.isNotEmpty()) {
                    emit(
                        AiStreamChunk(
                            text = accumulatedText.toString(),
                            sources = collectedSources.values.toList(),
                            searchSuggestionsHtml = searchHtml
                        )
                    )
                }
            }
        }
    }

    private suspend fun buildOutgoingContent(
        prompt: String,
        attachments: List<AttachmentItem>
    ): Content = withContext(Dispatchers.IO) {
        val decodedImages = mutableListOf<Bitmap>()
        val extraDocParts = mutableListOf<Pair<String, ByteArray>>()
        val extraTextSnippets = mutableListOf<String>()

        attachments.forEach { att ->
            val uri = runCatching { Uri.parse(att.uriString) }.getOrNull() ?: return@forEach
            if (att.isImage) {
                decodeScaledBitmap(uri)?.let { decodedImages += it }
            } else {
                val mime = context.contentResolver.getType(uri).orEmpty()
                if (mime == "application/pdf" || att.name.endsWith(".pdf", ignoreCase = true)) {
                    readBytesBounded(uri, MAX_DOC_BYTES)?.let { bytes ->
                        extraDocParts += ("application/pdf" to bytes)
                    }
                } else {
                    val fullText = readFullTextBounded(uri) ?: att.textSnippet
                    if (fullText.isNotBlank()) {
                        extraTextSnippets += "[Attached file: ${att.name}]\n$fullText"
                    }
                }
            }
        }

        content("user") {
            decodedImages.forEach { bmp -> image(bmp) }
            extraDocParts.forEach { (mime, bytes) -> inlineData(bytes, mime) }
            extraTextSnippets.forEach { snippet -> text(snippet) }
            text(prompt.ifBlank { "Please analyze the attached content in detail." })
        }
    }

    private fun decodeScaledBitmap(uri: Uri): Bitmap? {
        return try {
            val boundsOptions = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, boundsOptions)
            }
            var sampleSize = 1
            val maxDim = maxOf(boundsOptions.outWidth, boundsOptions.outHeight)
            while (maxDim / sampleSize > MAX_IMAGE_DIMENSION_PX) {
                sampleSize *= 2
            }
            val decodeOptions = BitmapFactory.Options().apply { inSampleSize = sampleSize }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, decodeOptions)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to decode attached image", e)
            null
        }
    }

    private fun readBytesBounded(uri: Uri, maxBytes: Int): ByteArray? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                val bytes = stream.readBytes()
                if (bytes.size <= maxBytes) bytes else null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read attached document bytes", e)
            null
        }
    }

    private fun readFullTextBounded(uri: Uri): String? {
        return try {
            context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                reader.readText().take(16_000).trim()
            }
        } catch (_: Exception) {
            null
        }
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
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }
}
