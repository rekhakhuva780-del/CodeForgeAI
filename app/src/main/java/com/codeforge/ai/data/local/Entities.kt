package com.codeforge.ai.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "projects")
data class ProjectEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val type: String, // "ANDROID", "WEB", "PYTHON"
    val localPath: String,
    val githubOwner: String = "",
    val githubRepo: String = "",
    val defaultBranch: String = "main",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val role: String, // "user" or "assistant"
    val content: String,
    val proposedFilesJson: String = "", // Serialized list of proposed file edits
    val isApplied: Boolean = false,
    val tokenCount: Int = 0,
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "build_records")
data class BuildRecordEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val projectId: Long,
    val repoFullName: String,
    val workflowRunId: Long,
    val branch: String,
    val buildType: String, // "debug" or "release"
    val status: String, // "QUEUED", "RUNNING", "SUCCESS", "FAILED"
    val conclusion: String = "",
    val logsExcerpt: String = "",
    val apkLocalPath: String = "",
    val htmlUrl: String = "",
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis()
)
