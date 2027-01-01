package app.omnicria.core

data class ChatMessage(
    val id: String,
    val role: MessageRole,
    val content: String,
    val createdAt: Long = System.currentTimeMillis(),
)

enum class MessageRole { USER, ASSISTANT }

data class AttachmentInfo(
    val uri: String,
    val name: String,
    val mimeType: String,
    val sizeBytes: Long,
    val textPreview: String = "",
)

data class ProviderConfig(
    val protocol: ProviderProtocol = ProviderProtocol.OPENAI_COMPATIBLE,
    val endpoint: String = "",
    val model: String = "",
    val apiKey: String = "",
    val temperature: Float = 0.2f,
)

enum class ProviderProtocol { OPENAI_COMPATIBLE, ANTHROPIC }

data class AgentProgress(
    val phase: String = "",
    val detail: String = "",
    val reviewRound: Int = 0,
)

data class GeneratedFile(
    val path: String,
    val content: String,
    val purpose: String = "",
)

data class AgentResult(
    val answer: String,
    val projectName: String = "",
    val files: List<GeneratedFile> = emptyList(),
    val tests: List<String> = emptyList(),
    val reviewSummary: String = "",
)

data class ProjectSummary(
    val id: String,
    val name: String,
    val fileCount: Int,
    val updatedAt: Long,
    val directory: String,
)

enum class MainTab { CHAT, PROJECTS, MEMORY, API }
