package com.example.ui

import android.app.Application
import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import android.util.Log
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.ai.AiRepository
import com.example.data.ai.AiStreamChunk
import com.example.data.ai.FirebaseAiRepository
import com.example.data.local.AppDatabase
import com.example.data.local.ChatRepository
import com.example.model.AttachmentItem
import com.example.model.ChatMessage
import com.example.model.ChatMode
import com.example.model.ChatSession
import com.example.model.MessageRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

private const val TAG = "MadeEzViewModel"
private const val PREFS_NAME = "made_ez_prefs"
private const val KEY_DARK_THEME = "dark_theme"

@OptIn(ExperimentalCoroutinesApi::class)
class MadeEzViewModel @JvmOverloads constructor(
    application: Application,
    private val aiRepository: AiRepository = FirebaseAiRepository(application)
) : AndroidViewModel(application) {

    private val prefs = application.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val chatRepository = ChatRepository(AppDatabase.getInstance(application).chatDao())

    private val _isDarkTheme = MutableStateFlow(prefs.getBoolean(KEY_DARK_THEME, true))
    val isDarkTheme: StateFlow<Boolean> = _isDarkTheme.asStateFlow()

    private val _activeMode = MutableStateFlow(ChatMode.STUDY)
    val activeMode: StateFlow<ChatMode> = _activeMode.asStateFlow()

    private val _activeSessionId = MutableStateFlow<String?>(null)
    val activeSessionId: StateFlow<String?> = _activeSessionId.asStateFlow()

    val sessions: StateFlow<List<ChatSession>> = chatRepository.observeSessions()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val messages: StateFlow<List<ChatMessage>> = _activeSessionId
        .flatMapLatest { sessionId ->
            if (sessionId == null) flowOf(emptyList()) else chatRepository.observeMessages(sessionId)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _pendingAttachments = MutableStateFlow<List<AttachmentItem>>(emptyList())
    val pendingAttachments: StateFlow<List<AttachmentItem>> = _pendingAttachments.asStateFlow()

    private val _isGenerating = MutableStateFlow(false)
    val isGenerating: StateFlow<Boolean> = _isGenerating.asStateFlow()

    private val _streamingChunk = MutableStateFlow<AiStreamChunk?>(null)
    val streamingChunk: StateFlow<AiStreamChunk?> = _streamingChunk.asStateFlow()

    private val _errorMessage = MutableStateFlow<String?>(null)
    val errorMessage: StateFlow<String?> = _errorMessage.asStateFlow()

    init {
        viewModelScope.launch {
            sessions.collect { currentSessions ->
                val activeId = _activeSessionId.value
                if (currentSessions.isEmpty()) {
                    createNewChat()
                } else if (activeId == null || currentSessions.none { it.id == activeId }) {
                    val first = currentSessions.first()
                    _activeSessionId.value = first.id
                    _activeMode.value = first.mode
                }
            }
        }
    }

    fun toggleTheme() {
        val next = !_isDarkTheme.value
        _isDarkTheme.value = next
        prefs.edit().putBoolean(KEY_DARK_THEME, next).apply()
    }

    fun createNewChat() {
        viewModelScope.launch {
            val now = System.currentTimeMillis()
            val newSession = ChatSession(
                id = "chat_${UUID.randomUUID()}",
                title = "New Chat",
                mode = _activeMode.value,
                createdAt = now,
                updatedAt = now
            )
            chatRepository.createOrUpdateSession(newSession)
            _activeSessionId.value = newSession.id
            _pendingAttachments.value = emptyList()
            _errorMessage.value = null
        }
    }

    fun selectSession(session: ChatSession) {
        _activeSessionId.value = session.id
        _activeMode.value = session.mode
        _pendingAttachments.value = emptyList()
        _errorMessage.value = null
    }

    fun deleteSession(sessionId: String) {
        viewModelScope.launch {
            chatRepository.deleteSession(sessionId)
            if (_activeSessionId.value == sessionId) {
                val remaining = sessions.value.filterNot { it.id == sessionId }
                if (remaining.isNotEmpty()) {
                    val next = remaining.first()
                    _activeSessionId.value = next.id
                    _activeMode.value = next.mode
                } else {
                    _activeSessionId.value = null
                }
            }
        }
    }

    fun selectMode(mode: ChatMode) {
        _activeMode.value = mode
        val sessionId = _activeSessionId.value ?: return
        val currentSession = sessions.value.firstOrNull { it.id == sessionId } ?: return
        if (messages.value.isEmpty()) {
            viewModelScope.launch {
                chatRepository.updateSessionMeta(sessionId, currentSession.title, mode)
            }
        }
    }

    fun clearActiveChat() {
        val sessionId = _activeSessionId.value ?: return
        viewModelScope.launch {
            chatRepository.clearSessionMessages(sessionId)
            chatRepository.updateSessionMeta(sessionId, "New Chat", _activeMode.value)
            _pendingAttachments.value = emptyList()
            _errorMessage.value = null
        }
    }

    fun addPhotoAttachment(uri: Uri) {
        viewModelScope.launch {
            val meta = readAttachmentMetadata(uri, isImage = true)
            _pendingAttachments.value = _pendingAttachments.value + meta
        }
    }

    fun addDocumentAttachment(uri: Uri) {
        viewModelScope.launch {
            val meta = readAttachmentMetadata(uri, isImage = false)
            _pendingAttachments.value = _pendingAttachments.value + meta
        }
    }

    fun removeAttachment(id: String) {
        _pendingAttachments.value = _pendingAttachments.value.filterNot { it.id == id }
    }

    fun sendMessage(rawPrompt: String) {
        if (_isGenerating.value) return
        val trimmed = rawPrompt.trim()
        val attachments = _pendingAttachments.value
        if (trimmed.isEmpty() && attachments.isEmpty()) return

        viewModelScope.launch {
            _errorMessage.value = null
            val sessionId = ensureActiveSession()
            val currentMessages = messages.value
            val currentMode = _activeMode.value
            val currentSession = sessions.value.firstOrNull { it.id == sessionId }

            if (currentMessages.isEmpty()) {
                val titleSource = trimmed.ifEmpty { attachments.firstOrNull()?.name ?: "New Chat" }
                val cleanTitle = if (titleSource.length > 28) titleSource.take(28) + "…" else titleSource
                chatRepository.updateSessionMeta(sessionId, cleanTitle, currentMode)
            } else if (currentSession != null) {
                chatRepository.updateSessionMeta(sessionId, currentSession.title, currentMode)
            }

            val userText = trimmed.ifEmpty { "Take a look at this:" }
            val userMessage = ChatMessage(
                sessionId = sessionId,
                role = MessageRole.USER,
                content = userText,
                attachments = attachments
            )
            chatRepository.insertMessage(userMessage)
            _pendingAttachments.value = emptyList()

            streamAssistantReply(
                sessionId = sessionId,
                prompt = trimmed,
                mode = currentMode,
                attachments = attachments,
                history = currentMessages
            )
        }
    }

    fun retryAssistantMessage(assistantMessage: ChatMessage) {
        if (_isGenerating.value) return
        val currentMessages = messages.value
        val targetIndex = currentMessages.indexOfFirst { it.id == assistantMessage.id }
        if (targetIndex <= 0) return

        val previousUser = currentMessages.subList(0, targetIndex).lastOrNull { it.role == MessageRole.USER }
            ?: return
        val historyBefore = currentMessages.subList(0, maxOf(0, targetIndex - 1))

        viewModelScope.launch {
            _errorMessage.value = null
            chatRepository.deleteMessagesFrom(assistantMessage.sessionId, assistantMessage.id)
            streamAssistantReply(
                sessionId = assistantMessage.sessionId,
                prompt = previousUser.content,
                mode = _activeMode.value,
                attachments = previousUser.attachments,
                history = historyBefore
            )
        }
    }

    private suspend fun streamAssistantReply(
        sessionId: String,
        prompt: String,
        mode: ChatMode,
        attachments: List<AttachmentItem>,
        history: List<ChatMessage>
    ) {
        _isGenerating.value = true
        _streamingChunk.value = AiStreamChunk(text = "")
        try {
            var latestChunk: AiStreamChunk? = null
            aiRepository.generateReplyStream(prompt, mode, attachments, history).collect { partial ->
                latestChunk = partial
                _streamingChunk.value = partial
            }
            val finalChunk = latestChunk
            if (finalChunk != null && finalChunk.text.isNotBlank()) {
                chatRepository.insertMessage(
                    ChatMessage(
                        sessionId = sessionId,
                        role = MessageRole.ASSISTANT,
                        content = finalChunk.text,
                        sources = finalChunk.sources,
                        searchSuggestionsHtml = finalChunk.searchSuggestionsHtml
                    )
                )
            } else {
                _errorMessage.value = "Gemini returned an empty response. Please try again."
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Gemini request timed out", e)
            _errorMessage.value = "Request timed out while searching. Please try again."
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Gemini AI generation failed", e)
            _errorMessage.value = e.localizedMessage ?: "Failed to get a response from Gemini."
        } finally {
            _isGenerating.value = false
            _streamingChunk.value = null
        }
    }

    private suspend fun ensureActiveSession(): String {
        val existing = _activeSessionId.value
        if (existing != null) return existing
        val now = System.currentTimeMillis()
        val created = ChatSession(
            id = "chat_${UUID.randomUUID()}",
            title = "New Chat",
            mode = _activeMode.value,
            createdAt = now,
            updatedAt = now
        )
        chatRepository.createOrUpdateSession(created)
        _activeSessionId.value = created.id
        return created.id
    }

    fun buildExportMarkdown(): String? {
        val currentMessages = messages.value
        if (currentMessages.isEmpty()) return null
        val title = sessions.value.firstOrNull { it.id == _activeSessionId.value }?.title ?: "Made EZ AI Chat"
        return buildString {
            appendLine("# $title")
            appendLine()
            currentMessages.forEach { msg ->
                val speaker = if (msg.role == MessageRole.USER) "You" else "Made EZ AI"
                appendLine("### $speaker")
                appendLine()
                appendLine(msg.content)
                if (msg.sources.isNotEmpty()) {
                    appendLine()
                    appendLine("**Sources:**")
                    msg.sources.forEach { src ->
                        appendLine("- [${src.title}](${src.uri})")
                    }
                }
                appendLine()
                appendLine("---")
                appendLine()
            }
        }
    }

    fun dismissError() {
        _errorMessage.value = null
    }

    private suspend fun readAttachmentMetadata(uri: Uri, isImage: Boolean): AttachmentItem =
        withContext(Dispatchers.IO) {
            val resolver = getApplication<Application>().contentResolver
            var displayName = if (isImage) "Photo" else "Document"
            var sizeBytes = -1L

            resolver.query(uri, null, null, null, null)?.use { cursor ->
                val nameIndex = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                val sizeIndex = cursor.getColumnIndex(OpenableColumns.SIZE)
                if (cursor.moveToFirst()) {
                    if (nameIndex >= 0) {
                        cursor.getString(nameIndex)?.takeIf { it.isNotBlank() }?.let { displayName = it }
                    }
                    if (sizeIndex >= 0 && !cursor.isNull(sizeIndex)) {
                        sizeBytes = cursor.getLong(sizeIndex)
                    }
                }
            }

            val sizeLabel = when {
                sizeBytes < 0 -> ""
                sizeBytes < 1024 -> "$sizeBytes B"
                sizeBytes < 1024 * 1024 -> "${sizeBytes / 1024} KB"
                else -> String.format("%.1f MB", sizeBytes / (1024f * 1024f))
            }

            val textSnippet = if (!isImage) {
                try {
                    val mime = resolver.getType(uri).orEmpty()
                    if (mime.startsWith("text/") || displayName.endsWith(".md") || displayName.endsWith(".json") || displayName.endsWith(".csv") || displayName.endsWith(".txt")) {
                        resolver.openInputStream(uri)?.bufferedReader()?.use { reader ->
                            reader.readText().take(800).trim()
                        }.orEmpty()
                    } else ""
                } catch (_: Exception) {
                    ""
                }
            } else ""

            AttachmentItem(
                id = UUID.randomUUID().toString(),
                name = displayName,
                uriString = uri.toString(),
                isImage = isImage,
                textSnippet = textSnippet,
                sizeLabel = sizeLabel
            )
        }
}
