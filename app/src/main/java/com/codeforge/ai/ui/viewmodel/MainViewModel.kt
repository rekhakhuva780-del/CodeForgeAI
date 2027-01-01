package com.codeforge.ai.ui.viewmodel

import android.app.Application
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.codeforge.ai.CodeForgeApp
import com.codeforge.ai.data.local.AiProviderType
import com.codeforge.ai.data.local.BuildRecordEntity
import com.codeforge.ai.data.local.ChatMessageEntity
import com.codeforge.ai.data.local.ProjectEntity
import com.codeforge.ai.data.remote.GitHubBranch
import com.codeforge.ai.data.remote.GitHubCommitItem
import com.codeforge.ai.data.remote.GitHubContentItem
import com.codeforge.ai.data.remote.GitHubRepo
import com.codeforge.ai.data.repository.AiReplyResult
import com.codeforge.ai.data.repository.ProjectFileItem
import com.codeforge.ai.data.repository.ProposedFileChange
import com.codeforge.ai.ui.components.SyntaxHighlighter
import com.codeforge.ai.worker.BuildMonitorWorker
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

data class EditorTab(
    val relativePath: String,
    val name: String,
    val content: String,
    val undoStack: List<String> = emptyList(),
    val redoStack: List<String> = emptyList(),
    val isDirty: Boolean = false
)

@OptIn(ExperimentalCoroutinesApi::class)
class MainViewModel(application: Application) : AndroidViewModel(application) {

    private val app = application as CodeForgeApp
    private val projectRepo = app.projectRepository
    private val aiRepo = app.aiRepository
    private val ghRepo = app.gitHubRepository
    val secureStorage = app.secureStorage

    // Theme
    private val _darkTheme = MutableStateFlow(secureStorage.darkTheme)
    val darkTheme: StateFlow<Boolean> = _darkTheme.asStateFlow()

    // Global feedback messages
    private val _toastMessage = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val toastMessage = _toastMessage.asSharedFlow()

    // Loading flag
    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    // Projects
    val projects: StateFlow<List<ProjectEntity>> = projectRepo.observeProjects()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _activeProject = MutableStateFlow<ProjectEntity?>(null)
    val activeProject: StateFlow<ProjectEntity?> = _activeProject.asStateFlow()

    private val _projectFiles = MutableStateFlow<List<ProjectFileItem>>(emptyList())
    val projectFiles: StateFlow<List<ProjectFileItem>> = _projectFiles.asStateFlow()

    private val _backups = MutableStateFlow<List<File>>(emptyList())
    val backups: StateFlow<List<File>> = _backups.asStateFlow()

    // Code Editor Multi-Tab State
    private val _openTabs = MutableStateFlow<List<EditorTab>>(emptyList())
    val openTabs: StateFlow<List<EditorTab>> = _openTabs.asStateFlow()

    private val _activeTabPath = MutableStateFlow<String?>(null)
    val activeTabPath: StateFlow<String?> = _activeTabPath.asStateFlow()

    private var autoSaveJob: Job? = null

    // AI Chat
    val chatMessages: StateFlow<List<ChatMessageEntity>> = _activeProject
        .flatMapLatest { proj ->
            if (proj == null) flowOf(emptyList()) else aiRepo.observeMessages(proj.id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _isAiThinking = MutableStateFlow(false)
    private val _codeGenerationEnabled = MutableStateFlow(true)
    val codeGenerationEnabled: StateFlow<Boolean> = _codeGenerationEnabled.asStateFlow()

    fun setCodeGenerationEnabled(enabled: Boolean) {
        _codeGenerationEnabled.value = enabled
        emitMessage(if (enabled) "Code Generation Mode ON" else "Chat Only Mode (No Code)")
    }
    
    val isAiThinking: StateFlow<Boolean> = _isAiThinking.asStateFlow()

    // GitHub
    private val _githubUser = MutableStateFlow(secureStorage.githubUsername)
    val githubUser: StateFlow<String> = _githubUser.asStateFlow()

    private val _githubRepos = MutableStateFlow<List<GitHubRepo>>(emptyList())
    val githubRepos: StateFlow<List<GitHubRepo>> = _githubRepos.asStateFlow()

    private val _selectedRepo = MutableStateFlow<GitHubRepo?>(null)
    val selectedRepo: StateFlow<GitHubRepo?> = _selectedRepo.asStateFlow()

    private val _branches = MutableStateFlow<List<GitHubBranch>>(emptyList())
    val branches: StateFlow<List<GitHubBranch>> = _branches.asStateFlow()

    private val _commits = MutableStateFlow<List<GitHubCommitItem>>(emptyList())
    val commits: StateFlow<List<GitHubCommitItem>> = _commits.asStateFlow()

    private val _repoContents = MutableStateFlow<List<GitHubContentItem>>(emptyList())
    val repoContents: StateFlow<List<GitHubContentItem>> = _repoContents.asStateFlow()

    // Builds & AI Error Fixer
    val buildRecords: StateFlow<List<BuildRecordEntity>> = ghRepo.observeAllBuilds()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _pendingBuildFix = MutableStateFlow<AiReplyResult?>(null)
    val pendingBuildFix: StateFlow<AiReplyResult?> = _pendingBuildFix.asStateFlow()

    // Settings reactive token count
    private val _totalTokens = MutableStateFlow(secureStorage.totalTokensUsed)
    val totalTokens: StateFlow<Long> = _totalTokens.asStateFlow()

    init {
        refreshBackups()
        viewModelScope.launch {
            projects.collect { list ->
                val current = _activeProject.value
                if (current == null && list.isNotEmpty()) {
                    selectProject(list.first())
                } else if (current != null) {
                    val refreshed = list.find { it.id == current.id }
                    if (refreshed != null) _activeProject.value = refreshed
                }
            }
        }
    }

    fun emitMessage(msg: String) {
        _toastMessage.tryEmit(msg)
    }

    fun toggleTheme(isDark: Boolean) {
        secureStorage.darkTheme = isDark
        _darkTheme.value = isDark
    }

    // --- Project Operations ---
    fun selectProject(project: ProjectEntity) {
        _activeProject.value = project
        _openTabs.value = emptyList()
        _activeTabPath.value = null
        refreshProjectFiles(project)
    }

    fun refreshProjectFiles(project: ProjectEntity? = _activeProject.value) {
        val target = project ?: return
        viewModelScope.launch {
            val files = projectRepo.listFiles(target)
            _projectFiles.value = files
            if (_openTabs.value.isEmpty()) {
                val defaultFile = files.firstOrNull { !it.isDirectory && (it.name.endsWith(".kt") || it.name.endsWith(".html") || it.name.endsWith(".py")) }
                    ?: files.firstOrNull { !it.isDirectory }
                if (defaultFile != null) openFileInEditor(defaultFile.relativePath)
            }
        }
    }

    fun createProject(name: String, type: String, onCreated: (ProjectEntity) -> Unit = {}) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val created = projectRepo.createProject(name, type)
                selectProject(created)
                emitMessage("Project '${created.name}' created")
                onCreated(created)
            } catch (e: Exception) {
                emitMessage("Failed to create project: ${e.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun renameProject(project: ProjectEntity, newName: String) {
        viewModelScope.launch {
            projectRepo.renameProject(project, newName)
            emitMessage("Project renamed to $newName")
        }
    }

    fun deleteProject(project: ProjectEntity) {
        viewModelScope.launch {
            projectRepo.deleteProject(project)
            if (_activeProject.value?.id == project.id) {
                _activeProject.value = null
                _projectFiles.value = emptyList()
                _openTabs.value = emptyList()
                _activeTabPath.value = null
            }
            emitMessage("Project '${project.name}' deleted")
        }
    }

    fun importZipProject(uri: Uri, name: String) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val imported = projectRepo.importProjectFromZipUri(uri, name)
                selectProject(imported)
                emitMessage("Imported '${imported.name}'")
            } catch (e: Exception) {
                emitMessage("ZIP import failed: ${e.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun exportProjectZip(project: ProjectEntity) {
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val zipFile = projectRepo.exportProjectToZip(project)
                shareFile(zipFile, "application/zip", "Export ${project.name}.zip")
                emitMessage("Exported ${zipFile.name}")
            } catch (e: Exception) {
                emitMessage("Export failed: ${e.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun backupProject(project: ProjectEntity) {
        viewModelScope.launch {
            try {
                val file = projectRepo.backupProject(project)
                refreshBackups()
                emitMessage("Backup saved: ${file.name}")
            } catch (e: Exception) {
                emitMessage("Backup failed: ${e.message}")
            }
        }
    }

    fun refreshBackups() {
        viewModelScope.launch {
            _backups.value = projectRepo.listBackups()
        }
    }

    fun restoreBackup(backupFile: File) {
        viewModelScope.launch {
            try {
                val restored = projectRepo.restoreBackup(backupFile, backupFile.nameWithoutExtension)
                selectProject(restored)
                emitMessage("Restored '${restored.name}'")
            } catch (e: Exception) {
                emitMessage("Restore failed: ${e.message}")
            }
        }
    }

    // --- Code Editor Operations ---
    fun openFileInEditor(relativePath: String) {
        val project = _activeProject.value ?: return
        val existing = _openTabs.value.find { it.relativePath == relativePath }
        if (existing != null) {
            _activeTabPath.value = relativePath
            return
        }
        viewModelScope.launch {
            val content = projectRepo.readFile(project, relativePath)
            val name = relativePath.substringAfterLast('/')
            _openTabs.value = _openTabs.value + EditorTab(relativePath, name, content)
            _activeTabPath.value = relativePath
        }
    }

    fun closeTab(relativePath: String) {
        val updated = _openTabs.value.filterNot { it.relativePath == relativePath }
        _openTabs.value = updated
        if (_activeTabPath.value == relativePath) {
            _activeTabPath.value = updated.lastOrNull()?.relativePath
        }
    }

    fun updateActiveTabContent(newContent: String) {
        val path = _activeTabPath.value ?: return
        val project = _activeProject.value ?: return
        _openTabs.value = _openTabs.value.map { tab ->
            if (tab.relativePath == path) {
                val updatedUndo = (tab.undoStack + tab.content).takeLast(30)
                tab.copy(content = newContent, undoStack = updatedUndo, redoStack = emptyList(), isDirty = true)
            } else tab
        }
        // Auto-save after 1.2s of inactivity
        autoSaveJob?.cancel()
        autoSaveJob = viewModelScope.launch {
            delay(1200)
            saveTab(project, path)
        }
    }

    fun saveActiveTabNow() {
        val path = _activeTabPath.value
        val project = _activeProject.value
        if (path == null || project == null) {
            emitMessage("Save karne ke liye pehle koi file kholen")
            return
        }
        autoSaveJob?.cancel()
        viewModelScope.launch {
            try {
                saveTab(project, path)
                emitMessage("File save ho gayi: $path")
            } catch (e: Exception) {
                emitMessage("Save fail ho gaya: ${e.message}")
            }
        }
    }

    fun saveActiveFileToPhone(uri: Uri) {
        val path = _activeTabPath.value
        val tab = _openTabs.value.find { it.relativePath == path }
        if (tab == null) {
            emitMessage("Koi file khuli nahi hai")
            return
        }
        viewModelScope.launch {
            try {
                projectRepo.saveContentToExternalUri(tab.content, uri)
                emitMessage("Phone storage me save ho gayi: ${tab.name}")
            } catch (e: Exception) {
                emitMessage("Phone me save nahi hui: ${e.message}")
            }
        }
    }

    fun uploadFilesToProject(uris: List<Uri>, targetFolder: String = "") {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _isBusy.value = true
            try {
                val project = _activeProject.value ?: projectRepo.createProject("MyProject", "ANDROID").also {
                    selectProject(it)
                }
                val uploaded = projectRepo.importFilesFromUris(project, uris, targetFolder)
                refreshProjectFiles(project)
                uploaded.firstOrNull()?.let { openFileInEditor(it) }
                emitMessage("${uploaded.size} file(s) upload ho gayi")
            } catch (e: Exception) {
                emitMessage("Upload fail: ${e.message}")
            } finally {
                _isBusy.value = false
            }
        }
    }

    fun createFileInProject(relativePath: String, isDir: Boolean) {
        val cleanPath = relativePath.trim().trimStart('/', '\\')
        if (cleanPath.isBlank()) {
            emitMessage("Sahi file path ya naam dalein")
            return
        }
        viewModelScope.launch {
            try {
                val project = _activeProject.value ?: projectRepo.createProject("MyProject", "ANDROID").also {
                    selectProject(it)
                }
                projectRepo.createFileOrFolder(project, cleanPath, isDir)
                refreshProjectFiles(project)
                if (!isDir) openFileInEditor(cleanPath)
                emitMessage("Save ho gaya: $cleanPath")
            } catch (e: Exception) {
                emitMessage("Create fail: ${e.message}")
            }
        }
    }

    fun deleteFileInProject(path: String) {
        val project = _activeProject.value ?: return
        viewModelScope.launch {
            try {
                projectRepo.deleteFile(project, path)
                closeTab(path)
                refreshProjectFiles(project)
                emitMessage("Delete ho gaya: $path")
            } catch (e: Exception) {
                emitMessage("Delete fail: ${e.message}")
            }
        }
    }

    fun deleteMultipleFilesInProject(paths: List<String>) {
        val project = _activeProject.value ?: return
        if (paths.isEmpty()) return
        viewModelScope.launch {
            try {
                val count = projectRepo.deleteMultipleFiles(project, paths)
                paths.forEach { closeTab(it) }
                refreshProjectFiles(project)
                emitMessage("$count file(s) delete ho gayi")
            } catch (e: Exception) {
                emitMessage("Delete fail: ${e.message}")
            }
        }
    }

    private suspend fun saveTab(project: ProjectEntity, path: String) {
        val tab = _openTabs.value.find { it.relativePath == path } ?: return
        projectRepo.writeFile(project, path, tab.content)
        _openTabs.value = _openTabs.value.map {
            if (it.relativePath == path) it.copy(isDirty = false) else it
        }
    }

    fun undoActiveTab() {
        val path = _activeTabPath.value ?: return
        _openTabs.value = _openTabs.value.map { tab ->
            if (tab.relativePath == path && tab.undoStack.isNotEmpty()) {
                val prev = tab.undoStack.last()
                tab.copy(
                    content = prev,
                    undoStack = tab.undoStack.dropLast(1),
                    redoStack = (tab.redoStack + tab.content).takeLast(30),
                    isDirty = true
                )
            } else tab
        }
    }

    fun redoActiveTab() {
        val path = _activeTabPath.value ?: return
        _openTabs.value = _openTabs.value.map { tab ->
            if (tab.relativePath == path && tab.redoStack.isNotEmpty()) {
                val next = tab.redoStack.last()
                tab.copy(
                    content = next,
                    undoStack = (tab.undoStack + tab.content).takeLast(30),
                    redoStack = tab.redoStack.dropLast(1),
                    isDirty = true
                )
            } else tab
        }
    }

    fun formatActiveTab() {
        val path = _activeTabPath.value ?: return
        val tab = _openTabs.value.find { it.relativePath == path } ?: return
        val formatted = SyntaxHighlighter.formatCode(tab.content, tab.name)
        updateActiveTabContent(formatted)
        emitMessage("Formatted ${tab.name}")
    }

    fun replaceInActiveTab(findText: String, replaceText: String) {
        if (findText.isEmpty()) return
        val path = _activeTabPath.value ?: return
        val tab = _openTabs.value.find { it.relativePath == path } ?: return
        val replaced = tab.content.replace(findText, replaceText)
        updateActiveTabContent(replaced)
        emitMessage("Replaced occurrences of '$findText'")
    }

    fun renameFileInProject(oldPath: String, newPath: String) {
        val project = _activeProject.value ?: return
        viewModelScope.launch {
            val ok = projectRepo.renameFile(project, oldPath, newPath)
            if (ok) {
                closeTab(oldPath)
                refreshProjectFiles(project)
                emitMessage("Renamed to $newPath")
            } else {
                emitMessage("Rename failed")
            }
        }
    }

    

    // --- AI Coding Agent ---
        fun sendAiPrompt(prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _isAiThinking.value = true
            val project = _activeProject.value ?: try {
                val autoProject = projectRepo.createProject("AI_Project_${System.currentTimeMillis() % 10000}", "ANDROID")
                selectProject(autoProject)
                autoProject
            } catch (e: Exception) {
                emitMessage("Project create failed: ${e.message}")
                _isAiThinking.value = false
                return@launch
            }

            val res = aiRepo.sendCodingPrompt(
                project = project,
                userPrompt = prompt,
                generateCode = _codeGenerationEnabled.value
            )
            _totalTokens.value = secureStorage.totalTokensUsed
            res.onFailure { emitMessage(it.message ?: "AI request failed") }
            _isAiThinking.value = false
        }
    }

    fun generateNewProjectWithAi(projectName: String, projectType: String, prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _isAiThinking.value = true
            try {
                val cleanName = projectName.trim().ifBlank { "AI_${projectType}_App" }
                val created = projectRepo.createProject(cleanName, projectType)
                selectProject(created)
                _codeGenerationEnabled.value = true
                val fullPrompt = "Build a complete, production-ready $projectType project named '$cleanName'. Requirements: $prompt"
                val res = aiRepo.sendCodingPrompt(created, fullPrompt, generateCode = true)
                _totalTokens.value = secureStorage.totalTokensUsed
                res.onFailure { emitMessage(it.message ?: "AI generation failed") }
            } catch (e: Exception) {
                emitMessage("Failed to generate project: ${e.message}")
            } finally {
                _isAiThinking.value = false
            }
        }
    }


    fun decodeProposedFiles(json: String): List<ProposedFileChange> = aiRepo.decodeProposedFiles(json)

    fun approveAndApplyAiChanges(changes: List<ProposedFileChange>, chatMessageId: Long? = null) {
        val project = _activeProject.value ?: return
        viewModelScope.launch {
            val res = aiRepo.applyProposedChanges(project, changes, chatMessageId)
            res.onSuccess { count ->
                refreshProjectFiles(project)
                // Refresh any open tabs that were modified
                val updatedTabs = _openTabs.value.map { tab ->
                    val match = changes.find { it.path == tab.relativePath }
                    if (match != null) tab.copy(content = match.content, isDirty = false) else tab
                }
                _openTabs.value = updatedTabs
                _pendingBuildFix.value = null
                emitMessage("Applied $count file change(s)")
            }.onFailure {
                emitMessage("Apply failed: ${it.message}")
            }
        }
    }

    fun clearAiChat() {
        val project = _activeProject.value ?: return
        viewModelScope.launch {
            aiRepo.clearHistory(project.id)
            emitMessage("Chat history cleared")
        }
    }

    // --- GitHub Integration ---
    fun connectGitHubToken(token: String) {
        viewModelScope.launch {
            _isBusy.value = true
            val res = ghRepo.verifyAndSaveToken(token)
            res.onSuccess { user ->
                _githubUser.value = user.login
                emitMessage("Connected GitHub as @${user.login}")
                loadGitHubRepos()
            }.onFailure {
                emitMessage(it.message ?: "GitHub login failed")
            }
            _isBusy.value = false
        }
    }

    fun disconnectGitHub() {
        secureStorage.clearGitHubCredentials()
        _githubUser.value = ""
        _githubRepos.value = emptyList()
        _selectedRepo.value = null
        emitMessage("Disconnected GitHub")
    }

    fun loadGitHubRepos() {
        viewModelScope.launch {
            _isBusy.value = true
            ghRepo.listRepos()
                .onSuccess { _githubRepos.value = it }
                .onFailure { emitMessage(it.message ?: "Could not load repositories") }
            _isBusy.value = false
        }
    }

    fun createGitHubRepo(name: String, description: String, isPrivate: Boolean) {
        viewModelScope.launch {
            _isBusy.value = true
            ghRepo.createRepo(name, description, isPrivate)
                .onSuccess { repo ->
                    emitMessage("Created repo ${repo.fullName}")
                    loadGitHubRepos()
                    selectGitHubRepo(repo)
                }
                .onFailure { emitMessage(it.message ?: "Failed to create repo") }
            _isBusy.value = false
        }
    }

    fun selectGitHubRepo(repo: GitHubRepo) {
        _selectedRepo.value = repo
        viewModelScope.launch {
            ghRepo.listBranches(repo.owner.login, repo.name).onSuccess { _branches.value = it }
            ghRepo.listCommits(repo.owner.login, repo.name, repo.defaultBranch).onSuccess { _commits.value = it }
            ghRepo.listRepoDirectory(repo.owner.login, repo.name, "", repo.defaultBranch).onSuccess { _repoContents.value = it }
        }
    }

    fun createBranch(newBranchName: String) {
        val repo = _selectedRepo.value ?: return
        val baseSha = _branches.value.firstOrNull()?.commit?.sha ?: return
        viewModelScope.launch {
            ghRepo.createBranch(repo.owner.login, repo.name, newBranchName, baseSha)
                .onSuccess {
                    emitMessage("Created branch '$newBranchName'")
                    selectGitHubRepo(repo)
                }
                .onFailure { emitMessage(it.message ?: "Create branch failed") }
        }
    }

    fun linkActiveProjectToRepo(repo: GitHubRepo) {
        val project = _activeProject.value ?: return
        viewModelScope.launch {
            projectRepo.updateProjectGitHub(project, repo.owner.login, repo.name, repo.defaultBranch)
            emitMessage("Linked '${project.name}' to ${repo.fullName}")
        }
    }

    fun cloneRepoAsProject(repo: GitHubRepo) {
        viewModelScope.launch {
            _isBusy.value = true
            ghRepo.cloneOrPullRepoIntoProject(repo.owner.login, repo.name, repo.defaultBranch, null)
                .onSuccess { project ->
                    selectProject(project)
                    emitMessage("Cloned ${repo.fullName}")
                }
                .onFailure { emitMessage("Clone failed: ${it.message}") }
            _isBusy.value = false
        }
    }

    fun pullLatestForActiveProject() {
        val project = _activeProject.value ?: return
        if (project.githubOwner.isBlank() || project.githubRepo.isBlank()) {
            emitMessage("Link a GitHub repository first")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            ghRepo.cloneOrPullRepoIntoProject(project.githubOwner, project.githubRepo, project.defaultBranch, project)
                .onSuccess {
                    refreshProjectFiles(it)
                    emitMessage("Pulled latest from ${project.githubOwner}/${project.githubRepo}")
                }
                .onFailure { emitMessage("Pull failed: ${it.message}") }
            _isBusy.value = false
        }
    }

    fun pushActiveProject(commitMessage: String) {
        val project = _activeProject.value ?: return
        val repo = _selectedRepo.value
        val owner = project.githubOwner.ifBlank { repo?.owner?.login.orEmpty() }
        val repoName = project.githubRepo.ifBlank { repo?.name.orEmpty() }
        val branch = project.defaultBranch.ifBlank { repo?.defaultBranch ?: "main" }
        if (owner.isBlank() || repoName.isBlank()) {
            emitMessage("Select or link a GitHub repository first")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            ghRepo.pushProjectToGitHub(project, owner, repoName, branch, commitMessage)
                .onSuccess { count ->
                    emitMessage("Pushed $count file(s) to $owner/$repoName ($branch)")
                }
                .onFailure { emitMessage("Push failed: ${it.message}") }
            _isBusy.value = false
        }
    }

    // --- GitHub Actions APK Builder & AI Error Fixing ---
    fun triggerApkBuild(buildType: String) {
        val project = _activeProject.value
        if (project == null) {
            emitMessage("Select an Android project first")
            return
        }
        viewModelScope.launch {
            _isBusy.value = true
            ghRepo.ensureWorkflowAndTriggerBuild(project, buildType)
                .onSuccess { record ->
                    BuildMonitorWorker.enqueue(app, record.workflowRunId)
                    emitMessage("Triggered $buildType APK build (#${record.workflowRunId})")
                }
                .onFailure { emitMessage(it.message ?: "Failed to trigger build") }
            _isBusy.value = false
        }
    }

    fun refreshBuild(record: BuildRecordEntity) {
        viewModelScope.launch {
            ghRepo.refreshBuildStatus(record)
                .onSuccess { updated ->
                    emitMessage("Build status: ${updated.status}")
                    if (updated.status == "FAILED" && updated.logsExcerpt.isBlank()) {
                        ghRepo.fetchBuildErrorLogs(updated)
                    }
                }
                .onFailure { emitMessage("Refresh failed: ${it.message}") }
        }
    }

    fun fetchLogsAndAnalyzeWithAi(record: BuildRecordEntity) {
        val project = _activeProject.value ?: return
        viewModelScope.launch {
            _isBusy.value = true
            val logsResult = if (record.logsExcerpt.isNotBlank()) {
                Result.success(record.logsExcerpt)
            } else {
                ghRepo.fetchBuildErrorLogs(record)
            }
            logsResult.onSuccess { logs ->
                aiRepo.analyzeBuildFailure(project, logs)
                    .onSuccess { fix ->
                        _pendingBuildFix.value = fix
                        _totalTokens.value = secureStorage.totalTokensUsed
                        emitMessage("AI prepared fix (${fix.proposedFiles.size} file(s)). Review & approve.")
                    }
                    .onFailure { emitMessage("AI diagnosis failed: ${it.message}") }
            }.onFailure {
                emitMessage("Could not fetch build logs: ${it.message}")
            }
            _isBusy.value = false
        }
    }

    fun dismissPendingBuildFix() {
        _pendingBuildFix.value = null
    }

    fun downloadAndInstallApk(record: BuildRecordEntity) {
        viewModelScope.launch {
            _isBusy.value = true
            val existing = record.apkLocalPath.takeIf { it.isNotBlank() }?.let { File(it) }
            val apkResult = if (existing != null && existing.exists()) {
                Result.success(existing)
            } else {
                ghRepo.downloadApkArtifact(record)
            }
            apkResult.onSuccess { apkFile ->
                emitMessage("APK ready: ${apkFile.name}")
                installApkFile(apkFile)
            }.onFailure {
                emitMessage("APK download failed: ${it.message}")
            }
            _isBusy.value = false
        }
    }

    private fun installApkFile(apkFile: File) {
        try {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(intent)
        } catch (e: Exception) {
            emitMessage("Saved APK at ${apkFile.name}. Open file manager to install.")
        }
    }

    private fun shareFile(file: File, mimeType: String, title: String) {
        try {
            val uri = FileProvider.getUriForFile(app, "${app.packageName}.fileprovider", file)
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            val chooser = Intent.createChooser(intent, title).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            app.startActivity(chooser)
        } catch (_: Exception) { }
    }

    // --- Settings ---
    fun saveAiSettings(
        provider: AiProviderType,
        apiKey: String,
        model: String,
        customBaseUrl: String
    ) {
        secureStorage.aiProvider = provider
        when (provider) {
            AiProviderType.GEMINI -> secureStorage.geminiApiKey = apiKey
            AiProviderType.OPENAI -> secureStorage.openAiApiKey = apiKey
            AiProviderType.CUSTOM -> {
                secureStorage.customApiKey = apiKey
                secureStorage.customBaseUrl = customBaseUrl
            }
        }
        secureStorage.selectedModel = model.ifBlank { provider.defaultModel }
        emitMessage("AI settings saved securely")
    }

    fun testAiConnection() {
        viewModelScope.launch {
            _isBusy.value = true
            aiRepo.testConnection()
                .onSuccess {
                    _totalTokens.value = secureStorage.totalTokensUsed
                    emitMessage(it)
                }
                .onFailure { emitMessage("Connection failed: ${it.message}") }
            _isBusy.value = false
        }
    }
}
