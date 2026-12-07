package com.pocket.autoledger.data.db

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

enum class AiAssistantMode(val label: String, val shortLabel: String) {
    BOOKKEEPING("记账助手", "记账"),
    STEWARD("账单小管家", "小管家");

    companion object {
        fun fromName(name: String): AiAssistantMode =
            entries.firstOrNull { it.name == name } ?: BOOKKEEPING
    }
}

@Entity(
    tableName = "ai_chat_sessions",
    indices = [Index(value = ["updatedAt"])]
)
data class AiChatSessionEntity(
    @PrimaryKey val id: String,
    val mode: String, // AiAssistantMode.name
    val title: String,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val messageCount: Int = 0
)

@Entity(
    tableName = "ai_chat_messages",
    foreignKeys = [
        ForeignKey(
            entity = AiChatSessionEntity::class,
            parentColumns = ["id"],
            childColumns = ["sessionId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index(value = ["sessionId", "timestamp"])]
)
data class AiChatMessageEntity(
    @PrimaryKey val id: String,
    val sessionId: String,
    val isUser: Boolean,
    val text: String,
    val engineBadge: String = "",
    val payloadJson: String = "",
    val timestamp: Long = System.currentTimeMillis()
)

@Dao
interface AiChatDao {
    @Query("SELECT * FROM ai_chat_sessions ORDER BY updatedAt DESC LIMIT 100")
    fun observeSessions(): Flow<List<AiChatSessionEntity>>

    @Query("SELECT * FROM ai_chat_sessions WHERE id = :sessionId LIMIT 1")
    suspend fun getSession(sessionId: String): AiChatSessionEntity?

    @Query("SELECT * FROM ai_chat_messages WHERE sessionId = :sessionId ORDER BY timestamp ASC")
    suspend fun getMessagesForSession(sessionId: String): List<AiChatMessageEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSession(session: AiChatSessionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertMessage(message: AiChatMessageEntity)

    @Query("UPDATE ai_chat_sessions SET mode = :mode, updatedAt = :updatedAt WHERE id = :sessionId")
    suspend fun updateSessionMode(sessionId: String, mode: String, updatedAt: Long)

    @Query("UPDATE ai_chat_sessions SET title = :title, updatedAt = :updatedAt, messageCount = :count WHERE id = :sessionId")
    suspend fun updateSessionMeta(sessionId: String, title: String, updatedAt: Long, count: Int)

    @Query("DELETE FROM ai_chat_sessions WHERE id = :sessionId")
    suspend fun deleteSession(sessionId: String)

    @Query("DELETE FROM ai_chat_sessions")
    suspend fun deleteAllSessions()
}
