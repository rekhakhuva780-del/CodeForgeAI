package com.codeforge.ai.data.repository

import com.codeforge.ai.data.local.AiProviderType
import com.codeforge.ai.data.local.ChatDao
import com.codeforge.ai.data.local.ChatMessageEntity
import com.codeforge.ai.data.local.ProjectEntity
import com.codeforge.ai.data.local.SecureStorage
import com.codeforge.ai.data.remote.AiApiService
import com.codeforge.ai.data.remote.GeminiContent
import com.codeforge.ai.data.remote.GeminiPart
import com.codeforge.ai.data.remote.GeminiRequest
import com.codeforge.ai.data.remote.OpenAiChatRequest
import com.codeforge.ai.data.remote.OpenAiMessage
import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext

data class ProposedFileChange(
    val path: String,
    val content: String,
    val summary: String = "Updated by AI"
)

data class AiReplyResult(
    val explanation: String,
    val proposedFiles: List<ProposedFileChange>,
    val tokensUsed: Int
)

class AiRepository(
    private val aiApi: AiApiService,
    private val chatDao: ChatDao,
    private val projectRepository: ProjectRepository,
    private val secureStorage: SecureStorage
) {
    private val gson = Gson()

    private val codingSystemPrompt = """
        You are CodeForge AI, a Senior Android, Web, Python & DevOps Software Engineer.
        RULES:
        1. Carefully inspect the provided existing project structure and files before answering.
        2. When modifying a single feature or fixing a bug, ONLY output the specific files that need changes. Do NOT replace the entire project unnecessarily.
        3. When asked to generate a brand-new app or new code files, output all required complete files.
        4. Whenever you create or modify code files, wrap each complete file using this exact format:
        <<<FILE:relative/path/to/File.kt>>>
        <complete file contents>
        <<<END_FILE>>>
        5. Keep explanations concise, clear, and actionable.
        6. Never hardcode API keys or secrets.
    """.trimIndent()

    private val chatOnlySystemPrompt = """
        You are CodeForge AI, a Senior Software Engineer in CHAT-ONLY (NO CODE GENERATION) mode.
        RULES:
        1. Answer the user's questions, explain concepts, review architecture, or discuss ideas clearly.
        2. Do NOT generate or output any <<<FILE:...>>> blocks and do NOT propose file modifications.
        3. Keep answers clear, concise, and helpful.
    """.trimIndent()

    fun observeMessages(projectId: Long): Flow<List<ChatMessageEntity>> =
        chatDao.observeByProject(projectId)

    suspend fun clearHistory(projectId: Long) = chatDao.clearProjectChat(projectId)

    suspend fun sendCodingPrompt(
        project: ProjectEntity,
        userPrompt: String,
        generateCode: Boolean = true
    ): Result<AiReplyResult> = withContext(Dispatchers.IO) {
        try {
            chatDao.insert(
                ChatMessageEntity(
                    projectId = project.id,
                    role = "user",
                    content = userPrompt
                )
            )

            val projectSnapshot = projectRepository.buildProjectContextSnapshot(project)
            val recentHistory = chatDao.getRecentMessages(project.id, limit = 8).reversed()

            val fullUserMessage = buildString {
                appendLine("CURRENT PROJECT CONTEXT:")
                appendLine(projectSnapshot)
                appendLine("\nUSER REQUEST:")
                appendLine(userPrompt)
            }

            val activeSystemPrompt = if (generateCode) codingSystemPrompt else chatOnlySystemPrompt

            val rawResult = invokeActiveProvider(
                systemInstruction = activeSystemPrompt,
                history = recentHistory.dropLast(1),
                currentPrompt = fullUserMessage
            ).getOrThrow()

            val proposedFiles = if (generateCode) parseProposedFiles(rawResult.first) else emptyList()
            val cleanText = if (generateCode) {
                stripFileBlocks(rawResult.first).ifBlank {
                    if (proposedFiles.isNotEmpty()) {
                        "Generated ${proposedFiles.size} file update(s). Review and approve below to apply."
                    } else {
                        rawResult.first
                    }
                }
            } else {
                rawResult.first.trim()
            }

            secureStorage.addTokens(rawResult.second)

            chatDao.insert(
                ChatMessageEntity(
                    projectId = project.id,
                    role = "assistant",
                    content = cleanText,
                    proposedFilesJson = if (proposedFiles.isNotEmpty()) gson.toJson(proposedFiles) else "",
                    tokenCount = rawResult.second
                )
            )

            Result.success(AiReplyResult(cleanText, proposedFiles, rawResult.second))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun analyzeBuildFailure(
        project: ProjectEntity,
        errorLogs: String
    ): Result<AiReplyResult> = withContext(Dispatchers.IO) {
        try {
            val snapshot = projectRepository.buildProjectContextSnapshot(project, maxChars = 14000)
            val prompt = buildString {
                appendLine("A GitHub Actions Android build FAILED.")
                appendLine("1. Identify the exact root cause from the build logs.")
                appendLine("2. Output ONLY the exact files needed to fix the error using <<<FILE:path>>> ... <<<END_FILE>>>.")
                appendLine("\nBUILD ERROR LOGS:")
                appendLine(errorLogs.takeLast(6000))
                appendLine("\nEXISTING PROJECT:")
                appendLine(snapshot)
            }

            val raw = invokeActiveProvider(
                systemInstruction = codingSystemPrompt,
                history = emptyList(),
                currentPrompt = prompt
            ).getOrThrow()

            val proposed = parseProposedFiles(raw.first)
            val clean = stripFileBlocks(raw.first)
            secureStorage.addTokens(raw.second)

            Result.success(AiReplyResult(clean, proposed, raw.second))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun applyProposedChanges(
        project: ProjectEntity,
        changes: List<ProposedFileChange>,
        chatMessageId: Long? = null
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            changes.forEach { change ->
                projectRepository.writeFile(project, change.path, change.content)
            }
            if (chatMessageId != null) {
                chatDao.markApplied(chatMessageId)
            }
            Result.success(changes.size)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun decodeProposedFiles(json: String): List<ProposedFileChange> {
        if (json.isBlank()) return emptyList()
        return try {
            val type = object : TypeToken<List<ProposedFileChange>>() {}.type
            gson.fromJson(json, type) ?: emptyList()
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun testConnection(): Result<String> = withContext(Dispatchers.IO) {
        try {
            val res = invokeActiveProvider(
                systemInstruction = "Reply with only: OK",
                history = emptyList(),
                currentPrompt = "Connection test. Reply OK."
            ).getOrThrow()
            secureStorage.addTokens(res.second)
            Result.success("Connected to ${secureStorage.aiProvider.displayName} (${secureStorage.selectedModel})")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun invokeActiveProvider(
        systemInstruction: String,
        history: List<ChatMessageEntity>,
        currentPrompt: String
    ): Result<Pair<String, Int>> {
        val provider = secureStorage.aiProvider
        val apiKey = secureStorage.getActiveApiKey()
        if (apiKey.isBlank()) {
            return Result.failure(IllegalStateException("API key is not configured for ${provider.displayName}. Open Settings to add your key."))
        }
        val model = secureStorage.selectedModel.ifBlank { provider.defaultModel }

        return when (provider) {
            AiProviderType.GEMINI -> {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                val contents = mutableListOf<GeminiContent>()
                history.forEach { msg ->
                    val role = if (msg.role == "user") "user" else "model"
                    contents.add(GeminiContent(role = role, parts = listOf(GeminiPart(msg.content))))
                }
                contents.add(GeminiContent(role = "user", parts = listOf(GeminiPart(currentPrompt))))

                val response = aiApi.callGemini(
                    url = url,
                    request = GeminiRequest(
                        contents = contents,
                        systemInstruction = GeminiContent(parts = listOf(GeminiPart(systemInstruction)))
                    )
                )
                if (!response.isSuccessful) {
                    return Result.failure(Exception("Gemini API Error ${response.code()}:${response.errorBody()?.string()?.take(300)}"))
                }
                val body = response.body()
                val text = body?.candidates?.firstOrNull()?.content?.parts?.joinToString("\n") { it.text }.orEmpty()
                val tokens = body?.usageMetadata?.totalTokenCount ?: 0
                Result.success(text to tokens)
            }

            AiProviderType.OPENAI, AiProviderType.CUSTOM -> {
                val baseUrl = if (provider == AiProviderType.OPENAI) {
                    AiProviderType.OPENAI.defaultBaseUrl
                } else {
                    secureStorage.customBaseUrl.trimEnd('/') + "/"
                }
                val url = "${baseUrl}chat/completions"
                val messages = mutableListOf(OpenAiMessage("system", systemInstruction))
                history.forEach { msg ->
                    messages.add(OpenAiMessage(if (msg.role == "user") "user" else "assistant", msg.content))
                }
                messages.add(OpenAiMessage("user", currentPrompt))

                val response = aiApi.callOpenAiCompatible(
                    url = url,
                    bearerToken = "Bearer $apiKey",
                    request = OpenAiChatRequest(model = model, messages = messages)
                )
                if (!response.isSuccessful) {
                    return Result.failure(Exception("${provider.displayName} Error ${response.code()}:${response.errorBody()?.string()?.take(300)}"))
                }
                val body = response.body()
                val text = body?.choices?.firstOrNull()?.message?.content.orEmpty()
                val tokens = body?.usage?.totalTokens ?: 0
                Result.success(text to tokens)
            }
        }
    }

    private fun parseProposedFiles(text: String): List<ProposedFileChange> {
        val regex = Regex("<<<FILE:(.+?)>>>\\r?\\n([\\s\\S]*?)\\r?\\n<<<END_FILE>>>")
        return regex.findAll(text).mapNotNull { match ->
            val path = match.groupValues[1].trim().trimStart('/')
            val content = match.groupValues[2]
            if (path.isNotBlank()) ProposedFileChange(path = path, content = content) else null
        }.toList()
    }

    private fun stripFileBlocks(text: String): String {
        val regex = Regex("<<<FILE:.+?>>>\\r?\\n[\\s\\S]*?\\r?\\n<<<END_FILE>>>")
        return regex.replace(text, "").trim()
    }
}
