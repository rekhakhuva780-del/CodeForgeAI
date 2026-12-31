package com.codeforge.ai.data.repository

import android.content.Context
import android.util.Base64
import com.codeforge.ai.data.local.BuildDao
import com.codeforge.ai.data.local.BuildRecordEntity
import com.codeforge.ai.data.local.ProjectEntity
import com.codeforge.ai.data.local.SecureStorage
import com.codeforge.ai.data.remote.CreateRefRequest
import com.codeforge.ai.data.remote.CreateRepoRequest
import com.codeforge.ai.data.remote.GitHubApiService
import com.codeforge.ai.data.remote.GitHubBranch
import com.codeforge.ai.data.remote.GitHubCommitItem
import com.codeforge.ai.data.remote.GitHubContentItem
import com.codeforge.ai.data.remote.GitHubRepo
import com.codeforge.ai.data.remote.GitHubUser
import com.codeforge.ai.data.remote.PutFileRequest
import com.codeforge.ai.data.remote.WorkflowDispatchRequest
import com.codeforge.ai.data.remote.WorkflowRun
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.util.zip.ZipInputStream

class GitHubRepository(
    private val context: Context,
    private val api: GitHubApiService,
    private val buildDao: BuildDao,
    private val projectRepository: ProjectRepository,
    private val secureStorage: SecureStorage
) {
    private val apksDir: File
        get() = File(context.filesDir, "apks").apply { mkdirs() }

    private fun authHeader(): String {
        val token = secureStorage.githubToken
        require(token.isNotBlank()) { "GitHub account not connected. Add your GitHub token in GitHub or Settings." }
        return "Bearer $token"
    }

    fun observeAllBuilds(): Flow<List<BuildRecordEntity>> = buildDao.observeAll()

    suspend fun verifyAndSaveToken(token: String): Result<GitHubUser> = withContext(Dispatchers.IO) {
        try {
            val res = api.getAuthenticatedUser("Bearer ${token.trim()}")
            if (res.isSuccessful && res.body() != null) {
                val user = res.body()!!
                secureStorage.githubToken = token.trim()
                secureStorage.githubUsername = user.login
                Result.success(user)
            } else {
                Result.failure(Exception("GitHub authentication failed (${res.code()})"))
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun listRepos(): Result<List<GitHubRepo>> = withContext(Dispatchers.IO) {
        try {
            val res = api.listRepos(authHeader())
            if (res.isSuccessful) Result.success(res.body().orEmpty())
            else Result.failure(Exception("Failed to fetch repos (${res.code()})"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createRepo(name: String, description: String, isPrivate: Boolean): Result<GitHubRepo> =
        withContext(Dispatchers.IO) {
            try {
                val res = api.createRepo(
                    authHeader(),
                    CreateRepoRequest(name = name.trim(), description = description, private = isPrivate)
                )
                if (res.isSuccessful && res.body() != null) Result.success(res.body()!!)
                else Result.failure(Exception("Create repo failed (${res.code()}): ${res.errorBody()?.string()?.take(200)}"))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun listBranches(owner: String, repo: String): Result<List<GitHubBranch>> = withContext(Dispatchers.IO) {
        try {
            val res = api.listBranches(authHeader(), owner, repo)
            if (res.isSuccessful) Result.success(res.body().orEmpty())
            else Result.failure(Exception("Failed to list branches (${res.code()})"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun createBranch(owner: String, repo: String, newBranch: String, baseSha: String): Result<Unit> =
        withContext(Dispatchers.IO) {
            try {
                val res = api.createBranchRef(
                    authHeader(),
                    owner,
                    repo,
                    CreateRefRequest(ref = "refs/heads/${newBranch.trim()}", sha = baseSha)
                )
                if (res.isSuccessful) Result.success(Unit)
                else Result.failure(Exception("Failed to create branch (${res.code()})"))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun listCommits(owner: String, repo: String, branch: String): Result<List<GitHubCommitItem>> =
        withContext(Dispatchers.IO) {
            try {
                val res = api.listCommits(authHeader(), owner, repo, branch)
                if (res.isSuccessful) Result.success(res.body().orEmpty())
                else Result.failure(Exception("Failed to load commits (${res.code()})"))
            } catch (e: Exception) {
                Result.failure(e)
            }
        }

    suspend fun listRepoDirectory(
        owner: String,
        repo: String,
        path: String,
        branch: String
    ): Result<List<GitHubContentItem>> = withContext(Dispatchers.IO) {
        try {
            val res = api.getContentDir(authHeader(), owner, repo, path, branch)
            if (res.isSuccessful) Result.success(res.body().orEmpty())
            else Result.failure(Exception("Failed to browse repo (${res.code()})"))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun cloneOrPullRepoIntoProject(
        owner: String,
        repo: String,
        branch: String,
        existingProject: ProjectEntity? = null
    ): Result<ProjectEntity> = withContext(Dispatchers.IO) {
        try {
            val project = existingProject ?: projectRepository.createProject(repo, "ANDROID")
            projectRepository.updateProjectGitHub(project, owner, repo, branch)
            pullDirectoryRecursive(owner, repo, "", branch, project)
            val updated = projectRepository.getProject(project.id) ?: project
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private suspend fun pullDirectoryRecursive(
        owner: String,
        repo: String,
        path: String,
        branch: String,
        project: ProjectEntity
    ) {
        val dirRes = api.getContentDir(authHeader(), owner, repo, path, branch)
        if (!dirRes.isSuccessful) return
        val items = dirRes.body().orEmpty()
        for (item in items) {
            if (item.type == "dir") {
                pullDirectoryRecursive(owner, repo, item.path, branch, project)
            } else if (item.type == "file") {
                val fileRes = api.getContentFile(authHeader(), owner, repo, item.path, branch)
                val encoded = fileRes.body()?.content?.replace("\n", "")
                if (!encoded.isNullOrBlank()) {
                    val bytes = Base64.decode(encoded, Base64.DEFAULT)
                    projectRepository.writeFile(project, item.path, String(bytes, Charsets.UTF_8))
                }
            }
        }
    }

    suspend fun pushProjectToGitHub(
        project: ProjectEntity,
        owner: String,
        repo: String,
        branch: String,
        commitMessage: String
    ): Result<Int> = withContext(Dispatchers.IO) {
        try {
            val auth = authHeader()
            val files = projectRepository.listFiles(project).filter { !it.isDirectory }
            var uploadedCount = 0

            for (item in files) {
                val content = projectRepository.readFile(project, item.relativePath)
                val encoded = Base64.encodeToString(content.toByteArray(Charsets.UTF_8), Base64.NO_WRAP)

                val existingSha = try {
                    val existing = api.getContentFile(auth, owner, repo, item.relativePath, branch)
                    if (existing.isSuccessful) existing.body()?.sha else null
                } catch (_: Exception) {
                    null
                }

                val putRes = api.createOrUpdateFile(
                    auth = auth,
                    owner = owner,
                    repo = repo,
                    path = item.relativePath,
                    request = PutFileRequest(
                        message = commitMessage.ifBlank { "Update ${item.relativePath} via CodeForge AI" },
                        content = encoded,
                        branch = branch,
                        sha = existingSha
                    )
                )
                if (putRes.isSuccessful) uploadedCount++
            }

            projectRepository.updateProjectGitHub(project, owner, repo, branch)
            Result.success(uploadedCount)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun ensureWorkflowAndTriggerBuild(
        project: ProjectEntity,
        buildType: String
    ): Result<BuildRecordEntity> = withContext(Dispatchers.IO) {
        try {
            require(project.githubOwner.isNotBlank() && project.githubRepo.isNotBlank()) {
                "Link this project to a GitHub repository first."
            }
            val owner = project.githubOwner
            val repo = project.githubRepo
            val branch = project.defaultBranch.ifBlank { "main" }
            val auth = authHeader()

            val workflowPath = ".github/workflows/android-build.yml"
            val workflowYaml = projectRepository.readFile(project, workflowPath)
                .ifBlank { projectRepository.getAndroidBuildWorkflowYaml() }
            projectRepository.writeFile(project, workflowPath, workflowYaml)

            val existingSha = try {
                val res = api.getContentFile(auth, owner, repo, workflowPath, branch)
                if (res.isSuccessful) res.body()?.sha else null
            } catch (_: Exception) { null }

            api.createOrUpdateFile(
                auth = auth,
                owner = owner,
                repo = repo,
                path = workflowPath,
                request = PutFileRequest(
                    message = "Configure Android APK GitHub Actions workflow",
                    content = Base64.encodeToString(workflowYaml.toByteArray(Charsets.UTF_8), Base64.NO_WRAP),
                    branch = branch,
                    sha = existingSha
                )
            )

            val dispatchRes = api.dispatchWorkflow(
                auth = auth,
                owner = owner,
                repo = repo,
                workflowId = "android-build.yml",
                request = WorkflowDispatchRequest(
                    ref = branch,
                    inputs = mapOf("build_type" to buildType)
                )
            )
            if (!dispatchRes.isSuccessful) {
                return@withContext Result.failure(
                    Exception("Workflow dispatch failed (${dispatchRes.code()}). Ensure token has 'workflow' & 'repo' scopes.")
                )
            }

            delay(2500)
            val runsRes = api.listWorkflowRuns(auth, owner, repo, perPage = 5)
            val latestRun = runsRes.body()?.workflowRuns?.firstOrNull()

            val record = BuildRecordEntity(
                projectId = project.id,
                repoFullName = "$owner/$repo",
                workflowRunId = latestRun?.id ?: System.currentTimeMillis(),
                branch = branch,
                buildType = buildType,
                status = mapStatus(latestRun),
                conclusion = latestRun?.conclusion.orEmpty(),
                htmlUrl = latestRun?.htmlUrl.orEmpty()
            )
            val id = buildDao.insert(record)
            Result.success(record.copy(id = id))
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun refreshBuildStatus(record: BuildRecordEntity): Result<BuildRecordEntity> = withContext(Dispatchers.IO) {
        try {
            val parts = record.repoFullName.split("/")
            if (parts.size != 2) return@withContext Result.failure(Exception("Invalid repo name"))
            val res = api.getWorkflowRun(authHeader(), parts[0], parts[1], record.workflowRunId)
            if (!res.isSuccessful || res.body() == null) {
                return@withContext Result.failure(Exception("Unable to fetch run status (${res.code()})"))
            }
            val run = res.body()!!
            val updated = record.copy(
                status = mapStatus(run),
                conclusion = run.conclusion.orEmpty(),
                htmlUrl = run.htmlUrl,
                updatedAt = System.currentTimeMillis()
            )
            buildDao.update(updated)
            Result.success(updated)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun fetchBuildErrorLogs(record: BuildRecordEntity): Result<String> = withContext(Dispatchers.IO) {
        try {
            val parts = record.repoFullName.split("/")
            if (parts.size != 2) return@withContext Result.failure(Exception("Invalid repo name"))
            val auth = authHeader()
            val jobsRes = api.getWorkflowJobs(auth, parts[0], parts[1], record.workflowRunId)
            val targetJob = jobsRes.body()?.jobs?.firstOrNull { it.conclusion == "failure" }
                ?: jobsRes.body()?.jobs?.firstOrNull()
                ?: return@withContext Result.failure(Exception("No jobs found for this workflow run"))

            val logRes = api.downloadJobLogs(auth, parts[0], parts[1], targetJob.id)
            if (!logRes.isSuccessful || logRes.body() == null) {
                return@withContext Result.failure(Exception("Unable to fetch logs (${logRes.code()})"))
            }
            val rawLogs = logRes.body()!!.string()
            val extracted = extractRelevantErrorLines(rawLogs)
            buildDao.update(record.copy(logsExcerpt = extracted, updatedAt = System.currentTimeMillis()))
            Result.success(extracted)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun downloadApkArtifact(record: BuildRecordEntity): Result<File> = withContext(Dispatchers.IO) {
        try {
            val parts = record.repoFullName.split("/")
            if (parts.size != 2) return@withContext Result.failure(Exception("Invalid repo name"))
            val auth = authHeader()
            val artifactsRes = api.listRunArtifacts(auth, parts[0], parts[1], record.workflowRunId)
            val artifact = artifactsRes.body()?.artifacts?.firstOrNull { !it.expired }
                ?: return@withContext Result.failure(Exception("No downloadable APK artifact found for this build."))

            val zipRes = api.downloadBinaryUrl(artifact.archiveDownloadUrl, auth)
            if (!zipRes.isSuccessful || zipRes.body() == null) {
                return@withContext Result.failure(Exception("Failed to download artifact (${zipRes.code()})"))
            }

            var extractedApk: File? = null
            ZipInputStream(BufferedInputStream(zipRes.body()!!.byteStream())).use { zis ->
                var entry = zis.nextEntry
                while (entry != null) {
                    if (!entry.isDirectory && entry.name.endsWith(".apk", ignoreCase = true)) {
                        val outApk = File(apksDir, "${parts[1]}_${record.buildType}_${record.workflowRunId}.apk")
                        FileOutputStream(outApk).use { fos -> zis.copyTo(fos) }
                        extractedApk = outApk
                        break
                    }
                    zis.closeEntry()
                    entry = zis.nextEntry
                }
            }

            val apkFile = extractedApk ?: return@withContext Result.failure(Exception("ZIP artifact did not contain an APK file."))
            buildDao.update(record.copy(apkLocalPath = apkFile.absolutePath, updatedAt = System.currentTimeMillis()))
            Result.success(apkFile)
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    private fun mapStatus(run: WorkflowRun?): String {
        if (run == null) return "QUEUED"
        return when (run.status) {
            "queued", "waiting", "pending" -> "QUEUED"
            "in_progress" -> "RUNNING"
            "completed" -> if (run.conclusion == "success") "SUCCESS" else "FAILED"
            else -> "RUNNING"
        }
    }

    private fun extractRelevantErrorLines(rawLogs: String): String {
        val lines = rawLogs.lines()
        val errorLines = lines.filter { line ->
            line.contains("e: ", ignoreCase = false) ||
                line.contains("ERROR", ignoreCase = true) ||
                line.contains("FAILURE:", ignoreCase = true) ||
                line.contains("Exception", ignoreCase = true) ||
                line.contains("Unresolved reference", ignoreCase = true)
        }
        return if (errorLines.isNotEmpty()) {
            errorLines.takeLast(80).joinToString("\n")
        } else {
            lines.takeLast(80).joinToString("\n")
        }
    }
}
