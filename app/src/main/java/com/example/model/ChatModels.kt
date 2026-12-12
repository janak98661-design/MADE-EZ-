package com.example.model

enum class ChatMode(
    val id: String,
    val displayName: String,
    val placeholder: String
) {
    STUDY(
        id = "study",
        displayName = "Study Mode",
        placeholder = "Ask anything — study, search, or explore in detail..."
    ),
    MEDICAL_INFO(
        id = "medical_info",
        displayName = "Medical Info",
        placeholder = "Ask about symptoms, conditions, medications, or health..."
    );

    companion object {
        fun fromId(id: String): ChatMode = when (id) {
            MEDICAL_INFO.id -> MEDICAL_INFO
            else -> STUDY
        }
    }
}

enum class MessageRole {
    USER,
    ASSISTANT
}

data class AttachmentItem(
    val id: String,
    val name: String,
    val uriString: String,
    val isImage: Boolean,
    val textSnippet: String = "",
    val sizeLabel: String = ""
)

data class GroundingSource(
    val title: String,
    val uri: String
)

data class ChatMessage(
    val id: Long = 0L,
    val sessionId: String,
    val role: MessageRole,
    val content: String,
    val attachments: List<AttachmentItem> = emptyList(),
    val sources: List<GroundingSource> = emptyList(),
    val searchSuggestionsHtml: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

data class ChatSession(
    val id: String,
    val title: String,
    val mode: ChatMode,
    val createdAt: Long,
    val updatedAt: Long
)
