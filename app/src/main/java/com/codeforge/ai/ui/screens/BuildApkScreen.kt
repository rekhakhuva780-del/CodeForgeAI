package com.codeforge.ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.codeforge.ai.ui.components.BuildStatusBadge
import com.codeforge.ai.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BuildApkScreen(viewModel: MainViewModel) {
    val activeProject by viewModel.activeProject.collectAsState()
    val builds by viewModel.buildRecords.collectAsState()
    val pendingFix by viewModel.pendingBuildFix.collectAsState()

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("GitHub Actions APK Builder", fontWeight = FontWeight.Bold)
                        Text(
                            text = activeProject?.let {
                                if (it.githubRepo.isNotBlank()) "${it.githubOwner}/${it.githubRepo}" else "${it.name} (Link GitHub first)"
                            } ?: "No active project",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            )
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Trigger Build Card
            item {
                Card(
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Cloud Android Build (No PC Needed)", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text(
                            "Automatically generates .github/workflows/android-build.yml, triggers Gradle on GitHub Actions, tracks status in the background, and downloads APK artifacts directly to your phone.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { viewModel.triggerApkBuild("debug") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Build, contentDescription = null)
                                Text(" Debug APK")
                            }
                            OutlinedButton(
                                onClick = { viewModel.triggerApkBuild("release") },
                                modifier = Modifier.weight(1f)
                            ) {
                                Icon(Icons.Default.Build, contentDescription = null)
                                Text(" Release APK")
                            }
                        }
                    }
                }
            }

            item {
                Text("Build History (${builds.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            }

            if (builds.isEmpty()) {
                item {
                    Text(
                        "No builds triggered yet. Push your Android project to GitHub, then tap 'Debug APK' or 'Release APK'.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                items(builds, key = { it.id }) { build ->
                    Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(build.repoFullName, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = "${build.buildType.uppercase()} • ${build.branch} • Run #${build.workflowRunId}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                BuildStatusBadge(build.status)
                            }

                            if (build.logsExcerpt.isNotBlank()) {
                                Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.background)) {
                                    Text(
                                        text = build.logsExcerpt.takeLast(600),
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.bodySmall,
                                        modifier = Modifier.padding(10.dp)
                                    )
                                }
                            }

                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                IconButton(onClick = { viewModel.refreshBuild(build) }) {
                                    Icon(Icons.Default.Refresh, contentDescription = "Refresh Status")
                                }
                                if (build.status == "SUCCESS") {
                                    Button(onClick = { viewModel.downloadAndInstallApk(build) }) {
                                        Icon(Icons.Default.Download, contentDescription = null)
                                        Text(" Download & Install APK")
                                    }
                                }
                                if (build.status == "FAILED") {
                                    Button(onClick = { viewModel.fetchLogsAndAnalyzeWithAi(build) }) {
                                        Icon(Icons.Default.AutoFixHigh, contentDescription = null)
                                        Text(" AI Diagnose & Fix")
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    // Explicit User Approval Dialog for AI Error Fixer
    pendingFix?.let { fix ->
        AlertDialog(
            onDismissRequest = { viewModel.dismissPendingBuildFix() },
            title = { Text("AI Build Fix Proposal", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(fix.explanation.take(700), style = MaterialTheme.typography.bodySmall)
                    if (fix.proposedFiles.isNotEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text("Files to Modify (${fix.proposedFiles.size}):", fontWeight = FontWeight.Bold)
                        fix.proposedFiles.forEach { file ->
                            Text("• ${file.path}", fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.approveAndApplyAiChanges(fix.proposedFiles)
                    },
                    enabled = fix.proposedFiles.isNotEmpty()
                ) {
                    Text("Approve & Apply Fix")
                }
            },
            dismissButton = {
                TextButton(onClick = { viewModel.dismissPendingBuildFix() }) {
                    Text("Reject")
                }
            }
        )
    }
}
