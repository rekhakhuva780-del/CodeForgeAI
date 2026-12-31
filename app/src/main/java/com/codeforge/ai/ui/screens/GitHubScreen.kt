package com.codeforge.ai.ui.screens

import androidx.compose.foundation.clickable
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
import androidx.compose.material.icons.filled.AccountTree
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.codeforge.ai.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GitHubScreen(viewModel: MainViewModel) {
    val githubUser by viewModel.githubUser.collectAsState()
    val repos by viewModel.githubRepos.collectAsState()
    val selectedRepo by viewModel.selectedRepo.collectAsState()
    val branches by viewModel.branches.collectAsState()
    val commits by viewModel.commits.collectAsState()
    val repoContents by viewModel.repoContents.collectAsState()
    val activeProject by viewModel.activeProject.collectAsState()

    var tokenInput by remember { mutableStateOf("") }
    var showCreateRepo by remember { mutableStateOf(false) }
    var showCreateBranch by remember { mutableStateOf(false) }
    var showPushDialog by remember { mutableStateOf(false) }

    LaunchedEffect(githubUser) {
        if (githubUser.isNotBlank() && repos.isEmpty()) {
            viewModel.loadGitHubRepos()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("GitHub Integration", fontWeight = FontWeight.Bold)
                        Text(
                            text = if (githubUser.isBlank()) "Not connected" else "Signed in as @$githubUser",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    if (githubUser.isNotBlank()) {
                        IconButton(onClick = { viewModel.loadGitHubRepos() }) {
                            Icon(Icons.Default.Refresh, contentDescription = "Refresh Repos")
                        }
                        IconButton(onClick = { showCreateRepo = true }) {
                            Icon(Icons.Default.Add, contentDescription = "Create Repo")
                        }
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
            if (githubUser.isBlank()) {
                item {
                    Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text("Connect GitHub Account", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "Enter a GitHub Personal Access Token (classic with 'repo' & 'workflow' scopes, or fine-grained token). Stored with AES-256 encryption on device.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            OutlinedTextField(
                                value = tokenInput,
                                onValueChange = { tokenInput = it },
                                label = { Text("GitHub Token (ghp_...)") },
                                visualTransformation = PasswordVisualTransformation(),
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Button(
                                onClick = {
                                    if (tokenInput.isNotBlank()) {
                                        viewModel.connectGitHubToken(tokenInput)
                                        tokenInput = ""
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Text("Connect GitHub")
                            }
                        }
                    }
                }
            } else {
                // Active Project Sync Controls
                item {
                    Card(
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.primaryContainer),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text(
                                text = "Active Project: ${activeProject?.name ?: "None"}",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = if (activeProject?.githubRepo?.isNotBlank() == true)
                                    "Linked Repo: ${activeProject?.githubOwner}/${activeProject?.githubRepo} (${activeProject?.defaultBranch})"
                                else "Not linked to a repository yet",
                                style = MaterialTheme.typography.bodySmall
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = { showPushDialog = true }) {
                                    Icon(Icons.Default.CloudUpload, contentDescription = null)
                                    Text(" Push Code")
                                }
                                OutlinedButton(onClick = { viewModel.pullLatestForActiveProject() }) {
                                    Icon(Icons.Default.CloudDownload, contentDescription = null)
                                    Text(" Pull")
                                }
                                TextButton(onClick = { viewModel.disconnectGitHub() }) {
                                    Text("Sign Out")
                                }
                            }
                        }
                    }
                }

                // Selected Repository Inspector (Branches, Commits, Files)
                selectedRepo?.let { repo ->
                    item {
                        Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                            Column(modifier = Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Text(repo.fullName, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Button(onClick = { viewModel.linkActiveProjectToRepo(repo) }) {
                                        Text("Link Project")
                                    }
                                    OutlinedButton(onClick = { viewModel.cloneRepoAsProject(repo) }) {
                                        Text("Clone / Import")
                                    }
                                    OutlinedButton(onClick = { showCreateBranch = true }) {
                                        Icon(Icons.Default.AccountTree, contentDescription = null)
                                        Text(" Branch")
                                    }
                                }

                                if (branches.isNotEmpty()) {
                                    Text("Branches: ${branches.joinToString(", ") { it.name }}", style = MaterialTheme.typography.bodySmall)
                                }
                                if (commits.isNotEmpty()) {
                                    Text("Recent Commits:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    commits.take(4).forEach { c ->
                                        Text(
                                            text = "• ${c.sha.take(7)} — ${c.commit.message.lines().firstOrNull().orEmpty()}",
                                            style = MaterialTheme.typography.bodySmall,
                                            fontFamily = FontFamily.Monospace
                                        )
                                    }
                                }
                                if (repoContents.isNotEmpty()) {
                                    Text("Repository Root Files:", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.Bold)
                                    Text(
                                        text = repoContents.take(10).joinToString("  •  ") { it.name },
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                            }
                        }
                    }
                }

                item {
                    Text("Your Repositories (${repos.size})", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                }

                items(repos, key = { it.id }) { repo ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { viewModel.selectGitHubRepo(repo) },
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (selectedRepo?.id == repo.id) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(repo.fullName, fontWeight = FontWeight.Bold)
                            Text(
                                text = "${if (repo.private) "Private" else "Public"} • Branch: ${repo.defaultBranch}",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
        }
    }

    if (showCreateRepo) {
        var name by remember { mutableStateOf("") }
        var desc by remember { mutableStateOf("Built with CodeForge AI") }
        var isPrivate by remember { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { showCreateRepo = false },
            title = { Text("Create GitHub Repository") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Repo Name") }, singleLine = true)
                    OutlinedTextField(value = desc, onValueChange = { desc = it }, label = { Text("Description") }, singleLine = true)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = isPrivate, onCheckedChange = { isPrivate = it })
                        Text("Private Repository")
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    if (name.isNotBlank()) viewModel.createGitHubRepo(name, desc, isPrivate)
                    showCreateRepo = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateRepo = false }) { Text("Cancel") } }
        )
    }

    if (showCreateBranch) {
        var branchName by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { showCreateBranch = false },
            title = { Text("Create New Branch") },
            text = {
                OutlinedTextField(value = branchName, onValueChange = { branchName = it }, label = { Text("Branch Name") }, singleLine = true)
            },
            confirmButton = {
                Button(onClick = {
                    if (branchName.isNotBlank()) viewModel.createBranch(branchName)
                    showCreateBranch = false
                }) { Text("Create") }
            },
            dismissButton = { TextButton(onClick = { showCreateBranch = false }) { Text("Cancel") } }
        )
    }

    if (showPushDialog) {
        var commitMsg by remember { mutableStateOf("Update project from CodeForge AI") }
        AlertDialog(
            onDismissRequest = { showPushDialog = false },
            title = { Text("Commit & Push to GitHub") },
            text = {
                OutlinedTextField(value = commitMsg, onValueChange = { commitMsg = it }, label = { Text("Commit Message") })
            },
            confirmButton = {
                Button(onClick = {
                    viewModel.pushActiveProject(commitMsg)
                    showPushDialog = false
                }) { Text("Push") }
            },
            dismissButton = { TextButton(onClick = { showPushDialog = false }) { Text("Cancel") } }
        )
    }
}
