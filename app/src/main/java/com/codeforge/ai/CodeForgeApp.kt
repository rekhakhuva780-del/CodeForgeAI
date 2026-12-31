package com.codeforge.ai

import android.app.Application
import com.codeforge.ai.data.local.AppDatabase
import com.codeforge.ai.data.local.SecureStorage
import com.codeforge.ai.data.remote.AiApiService
import com.codeforge.ai.data.remote.GitHubApiService
import com.codeforge.ai.data.repository.AiRepository
import com.codeforge.ai.data.repository.GitHubRepository
import com.codeforge.ai.data.repository.ProjectRepository

class CodeForgeApp : Application() {

    lateinit var database: AppDatabase
        private set
    lateinit var secureStorage: SecureStorage
        private set
    lateinit var projectRepository: ProjectRepository
        private set
    lateinit var aiRepository: AiRepository
        private set
    lateinit var gitHubRepository: GitHubRepository
        private set

    override fun onCreate() {
        super.onCreate()
        database = AppDatabase.getInstance(this)
        secureStorage = SecureStorage(this)
        projectRepository = ProjectRepository(this, database.projectDao())
        aiRepository = AiRepository(
            aiApi = AiApiService.create(),
            chatDao = database.chatDao(),
            projectRepository = projectRepository,
            secureStorage = secureStorage
        )
        gitHubRepository = GitHubRepository(
            context = this,
            api = GitHubApiService.create(),
            buildDao = database.buildDao(),
            projectRepository = projectRepository,
            secureStorage = secureStorage
        )
    }
}
