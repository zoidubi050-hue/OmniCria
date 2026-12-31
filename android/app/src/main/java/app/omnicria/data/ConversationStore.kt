package app.omnicria.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import app.omnicria.core.ChatMessage
import app.omnicria.core.MessageRole

/**
 * A deliberately small, versioned local store. V2 uses a new database filename,
 * so no database from the abandoned application can be opened or migrated.
 */
class ConversationStore(context: Context) :
    SQLiteOpenHelper(context, "omnicria_conversations_v2.db", null, 1) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE messages (
                id TEXT PRIMARY KEY NOT NULL,
                role TEXT NOT NULL,
                content TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX messages_created_at_idx ON messages(created_at)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Schema upgrades are explicit. Never silently reinterpret an older schema.
    }

    @Synchronized
    fun append(message: ChatMessage) {
        val values = ContentValues().apply {
            put("id", message.id)
            put("role", message.role.name)
            put("content", message.content)
            put("created_at", message.createdAt)
        }
        writableDatabase.insertWithOnConflict("messages", null, values, SQLiteDatabase.CONFLICT_REPLACE)
        writableDatabase.execSQL(
            "DELETE FROM messages WHERE id IN (SELECT id FROM messages ORDER BY created_at DESC LIMIT -1 OFFSET 300)"
        )
    }

    @Synchronized
    fun latest(limit: Int = 100): List<ChatMessage> {
        val result = mutableListOf<ChatMessage>()
        readableDatabase.rawQuery(
            "SELECT id, role, content, created_at FROM messages ORDER BY created_at DESC LIMIT ?",
            arrayOf(limit.coerceIn(1, 300).toString()),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val role = runCatching { MessageRole.valueOf(cursor.getString(1)) }
                    .getOrDefault(MessageRole.ASSISTANT)
                result += ChatMessage(
                    id = cursor.getString(0),
                    role = role,
                    content = cursor.getString(2),
                    createdAt = cursor.getLong(3),
                )
            }
        }
        return result.asReversed()
    }

    @Synchronized
    fun clear() {
        writableDatabase.delete("messages", null, null)
    }
}
