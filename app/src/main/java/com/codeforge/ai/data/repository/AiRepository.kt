package com.codeforge.ai.data.repository

import com.codeforge.ai.data.local.AiProviderType
import com.codeforge.ai.data.local.ChatDao
import com.codeforge.ai.data.local.ChatMessageEntity
import com.codeforge.ai.data.local.ProjectEntity
import com.codeforge.ai.data.local.SecureStorage
import com.codeforge.ai.data.remote.AiApiService
import com.codeforge.ai.data.remote.GeminiContent
import com.codeforge.ai.data.remote.GeminiGenerationConfig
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

private data class ProviderRawResponse(
    val text: String,
    val tokens: Int,
    val finishReason: String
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
        3. When asked to generate a brand-new app or new code files, output all required complete files without skipping or using placeholders.
        4. Whenever you create or modify code files, wrap each complete file using this exact format:
        <<<FILE:relative/path/to/File.kt>>>
        <complete file contents>
        <<<END_FILE>>>
        5. Keep explanations short and concise so maximum output space is used for complete code.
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

            val completeResult = invokeWithAutoContinue(
                systemInstruction = activeSystemPrompt,
                history = recentHistory.dropLast(1),
                currentPrompt = fullUserMessage,
                expectCodeBlocks = generateCode
            ).getOrThrow()

            val proposedFiles = if (generateCode) parseProposedFiles(completeResult.first) else emptyList()
            val cleanText = if (generateCode) {
                stripFileBlocks(completeResult.first).ifBlank {
                    if (proposedFiles.isNotEmpty()) {
                        "Generated ${proposedFiles.size} complete file(s). Review and approve below to apply."
                    } else {
                        completeResult.first
                    }
                }
            } else {
                completeResult.first.trim()
            }

            secureStorage.addTokens(completeResult.second)

            chatDao.insert(
                ChatMessageEntity(
                    projectId = project.id,
                    role = "assistant",
                    content = cleanText,
                    proposedFilesJson = if (proposedFiles.isNotEmpty()) gson.toJson(proposedFiles) else "",
                    tokenCount = completeResult.second
                )
            )

            Result.success(AiReplyResult(cleanText, proposedFiles, completeResult.second))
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

            val raw = invokeWithAutoContinue(
                systemInstruction = codingSystemPrompt,
                history = emptyList(),
                currentPrompt = prompt,
                expectCodeBlocks = true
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
            secureStorage.addTokens(res.tokens)
            Result.success("Connected to ${secureStorage.aiProvider.displayName} (${secureStorage.selectedModel})")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun invokeWithAutoContinue(
        systemInstruction: String,
        history: List<ChatMessageEntity>,
        currentPrompt: String,
        expectCodeBlocks: Boolean,
        maxContinuations: Int = 3
    ): Result<Pair<String, Int>> {
        val combinedText = StringBuilder()
        var totalTokens = 0
        val rollingHistory = history.toMutableList()
        var promptToSend = currentPrompt

        for (attempt in 0..maxContinuations) {
            val stepResult = invokeActiveProvider(
                systemInstruction = systemInstruction,
                history = rollingHistory,
                currentPrompt = promptToSend
            )
            if (stepResult.isFailure) {
                return if (combinedText.isNotEmpty()) {
                    Result.success(combinedText.toString() to totalTokens)
                } else {
                    Result.failure(stepResult.exceptionOrNull() ?: Exception("AI request failed"))
                }
            }

            val chunk = stepResult.getOrThrow()
            totalTokens += chunk.tokens
            if (combinedText.isNotEmpty() && !combinedText.endsWith("\n") && !chunk.text.startsWith("\n")) {
                combinedText.append("\n")
            }
            combinedText.append(chunk.text)

            val fullSoFar = combinedText.toString()
            val cutOffByLimit = chunk.finishReason.equals("MAX_TOKENS", ignoreCase = true) ||
                chunk.finishReason.equals("length", ignoreCase = true)
            val unclosedFile = expectCodeBlocks && hasUnclosedFileBlock(fullSoFar)

            if ((!cutOffByLimit && !unclosedFile) || attempt == maxContinuations) {
                break
            }

            rollingHistory.add(ChatMessageEntity(projectId = 0, role = "user", content = promptToSend))
            rollingHistory.add(ChatMessageEntity(projectId = 0, role = "assistant", content = chunk.text))
            promptToSend = "Continue EXACTLY from where your previous output stopped. Do not repeat already written code. Complete the unfinished file, close every <<<END_FILE>>> tag, and output any remaining files."
        }

        return Result.success(combinedText.toString() to totalTokens)
    }

    private fun hasUnclosedFileBlock(text: String): Boolean {
        val openCount = Regex("<<<FILE:.+?>>>").findAll(text).count()
        val closeCount = Regex("<<<END_FILE>>>").findAll(text).count()
        return openCount > closeCount
    }

    private suspend fun invokeActiveProvider(
        systemInstruction: String,
        history: List<ChatMessageEntity>,
        currentPrompt: String
    ): Result<ProviderRawResponse> {
        val provider = secureStorage.aiProvider
        val apiKey = secureStorage.getActiveApiKey()
        if (apiKey.isBlank()) {
            return Result.failure(IllegalStateException("API key is not configured for ${provider.displayName}. Open Settings to add your key."))
        }
        val model = secureStorage.selectedModel
            .trim()
            .removePrefix("models/")
            .ifBlank { provider.defaultModel }

        return when (provider) {
            AiProviderType.GEMINI -> {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                val contents = mutableListOf<GeminiContent>()

                fun appendGeminiMessage(role: String, text: String) {
                    val clean = text.trim()
                    if (clean.isEmpty()) return
                    val last = contents.lastOrNull()
                    if (last != null && last.role == role) {
                        val merged = last.parts.mapNotNull { it.text }.joinToString("\n\n") + "\n\n" + clean
                        contents[contents.lastIndex] = GeminiContent(role = role, parts = listOf(GeminiPart(text = merged)))
                    } else {
                        contents.add(GeminiContent(role = role, parts = listOf(GeminiPart(text = clean))))
                    }
                }

                history.forEach { msg ->
                    val role = if (msg.role == "user") "user" else "model"
                    if (contents.isEmpty() && role == "model") return@forEach
                    appendGeminiMessage(role, msg.content)
                }
                appendGeminiMessage("user", currentPrompt)

                val maxTokensForModel = if (model.contains("2.5") || model.contains("3.") || model.contains("3-")) {
                    65536
                } else {
                    null
                }

                val response = aiApi.callGemini(
                    url = url,
                    request = GeminiRequest(
                        contents = contents,
                        systemInstruction = GeminiContent(parts = listOf(GeminiPart(text = systemInstruction))),
                        generationConfig = GeminiGenerationConfig(
                            temperature = 0.2,
                            maxOutputTokens = maxTokensForModel
                        )
                    )
                )
                if (!response.isSuccessful) {
                    val errText = response.errorBody()?.string()?.take(350) ?: "Unknown error"
                    return Result.failure(Exception("Gemini API Error ${response.code()} ($model): $errText"))
                }
                val body = response.body()
                val candidate = body?.candidates?.firstOrNull()
                val parts = candidate?.content?.parts.orEmpty()
                val visibleText = parts
                    .filter { it.thought != true }
                    .mapNotNull { it.text }
                    .joinToString("\n")
                val text = visibleText.ifBlank {
                    parts.mapNotNull { it.text }.joinToString("\n")
                }
                val tokens = body?.usageMetadata?.totalTokenCount ?: 0
                val reason = candidate?.finishReason.orEmpty()
                Result.success(ProviderRawResponse(text = text, tokens = tokens, finishReason = reason))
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
                    request = OpenAiChatRequest(
                        model = model,
                        messages = messages,
                        temperature = 0.2,
                        maxTokens = 16384
                    )
                )
                if (!response.isSuccessful) {
                    val errText = response.errorBody()?.string()?.take(350) ?: "Unknown error"
                    return Result.failure(Exception("${provider.displayName} Error ${response.code()} ($model): $errText"))
                }
                val body = response.body()
                val choice = body?.choices?.firstOrNull()
                val text = choice?.message?.content.orEmpty()
                val tokens = body?.usage?.totalTokens ?: 0
                val reason = choice?.finishReason.orEmpty()
                Result.success(ProviderRawResponse(text = text, tokens = tokens, finishReason = reason))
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
