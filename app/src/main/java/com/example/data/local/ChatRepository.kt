package com.example.data.local

import com.example.model.AttachmentItem
import com.example.model.ChatMessage
import com.example.model.ChatMode
import com.example.model.ChatSession
import com.example.model.GroundingSource
import com.example.model.MessageRole
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONArray
import org.json.JSONObject

class ChatRepository(private val chatDao: ChatDao) {

    fun observeSessions(): Flow<List<ChatSession>> =
        chatDao.observeSessions().map { entities ->
            entities.map { entity ->
                ChatSession(
                    id = entity.id,
                    title = entity.title,
                    mode = ChatMode.fromId(entity.modeId),
                    createdAt = entity.createdAt,
                    updatedAt = entity.updatedAt
                )
            }
        }

    fun observeMessages(sessionId: String): Flow<List<ChatMessage>> =
        chatDao.observeMessages(sessionId).map { entities ->
            entities.map { entity ->
                ChatMessage(
                    id = entity.id,
                    sessionId = entity.sessionId,
                    role = if (entity.role == MessageRole.USER.name) MessageRole.USER else MessageRole.ASSISTANT,
                    content = entity.content,
                    attachments = decodeAttachments(entity.attachmentsJson),
                    sources = decodeSources(entity.sourcesJson),
                    searchSuggestionsHtml = entity.searchSuggestionsHtml,
                    createdAt = entity.createdAt
                )
            }
        }

    suspend fun createOrUpdateSession(session: ChatSession) {
        chatDao.upsertSession(
            ChatSessionEntity(
                id = session.id,
                title = session.title,
                modeId = session.mode.id,
                createdAt = session.createdAt,
                updatedAt = session.updatedAt
            )
        )
    }

    suspend fun updateSessionMeta(sessionId: String, title: String, mode: ChatMode) {
        chatDao.updateSessionMeta(
            sessionId = sessionId,
            title = title,
            modeId = mode.id,
            updatedAt = System.currentTimeMillis()
        )
    }

    suspend fun deleteSession(sessionId: String) {
        chatDao.deleteSession(sessionId)
    }

    suspend fun insertMessage(message: ChatMessage): Long =
        chatDao.insertMessage(
            ChatMessageEntity(
                sessionId = message.sessionId,
                role = message.role.name,
                content = message.content,
                attachmentsJson = encodeAttachments(message.attachments),
                sourcesJson = encodeSources(message.sources),
                searchSuggestionsHtml = message.searchSuggestionsHtml,
                createdAt = message.createdAt
            )
        )

    suspend fun clearSessionMessages(sessionId: String) {
        chatDao.clearSessionMessages(sessionId)
    }

    suspend fun deleteMessagesFrom(sessionId: String, fromMessageId: Long) {
        chatDao.deleteMessagesFrom(sessionId, fromMessageId)
    }

    private fun encodeAttachments(items: List<AttachmentItem>): String {
        val array = JSONArray()
        items.forEach { item ->
            val obj = JSONObject().apply {
                put("id", item.id)
                put("name", item.name)
                put("uriString", item.uriString)
                put("isImage", item.isImage)
                put("textSnippet", item.textSnippet)
                put("sizeLabel", item.sizeLabel)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodeAttachments(json: String): List<AttachmentItem> {
        return try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    add(
                        AttachmentItem(
                            id = obj.optString("id"),
                            name = obj.optString("name"),
                            uriString = obj.optString("uriString"),
                            isImage = obj.optBoolean("isImage", false),
                            textSnippet = obj.optString("textSnippet"),
                            sizeLabel = obj.optString("sizeLabel")
                        )
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun encodeSources(items: List<GroundingSource>): String {
        val array = JSONArray()
        items.forEach { src ->
            val obj = JSONObject().apply {
                put("title", src.title)
                put("uri", src.uri)
            }
            array.put(obj)
        }
        return array.toString()
    }

    private fun decodeSources(json: String): List<GroundingSource> {
        return try {
            val array = JSONArray(json)
            buildList {
                for (i in 0 until array.length()) {
                    val obj = array.getJSONObject(i)
                    val uri = obj.optString("uri")
                    if (uri.isNotBlank()) {
                        add(
                            GroundingSource(
                                title = obj.optString("title").ifBlank { uri },
                                uri = uri
                            )
                        )
                    }
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}
