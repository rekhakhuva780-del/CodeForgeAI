package com.codeforge.ai.ui.screens

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.codeforge.ai.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AiChatScreen(viewModel: MainViewModel) {
    val activeProject by viewModel.activeProject.collectAsState()
    val messages by viewModel.chatMessages.collectAsState()
    val isThinking by viewModel.isAiThinking.collectAsState()
    val codeGenEnabled by viewModel.codeGenerationEnabled.collectAsState()

    var input by remember { mutableStateOf("") }
    var showNewAppDialog by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Column {
                        Text("AI Coding Agent", fontWeight = FontWeight.Bold)
                        Text(
                            text = activeProject?.let { "Context: ${it.name} (${it.type})" } ?: "Ready to create a new project",
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                },
                actions = {
                    IconButton(onClick = { showNewAppDialog = true }) {
                        Icon(Icons.Default.Add, contentDescription = "Generate New App")
                    }
                    IconButton(onClick = { viewModel.clearAiChat() }) {
                        Icon(Icons.Default.Delete, contentDescription = "Clear History")
                    }
                }
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            // Mode Switcher: Code Mode vs Chat Only (No Code) + New App Button
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = codeGenEnabled,
                    onClick = { viewModel.setCodeGenerationEnabled(true) },
                    leadingIcon = { Icon(Icons.Default.Code, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Code Mode") }
                )
                FilterChip(
                    selected = !codeGenEnabled,
                    onClick = { viewModel.setCodeGenerationEnabled(false) },
                    leadingIcon = { Icon(Icons.Default.Chat, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Chat Only (No Code)") }
                )
                FilledTonalButton(
                    onClick = { showNewAppDialog = true },
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(4.dp))
                    Text("New App / Code")
                }
            }

            // Quick coding agent actions
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 12.dp, vertical = 2.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                listOf("Generate Code", "Add feature", "Fix bugs", "Explain code", "Optimize").forEach { quick ->
                    SuggestionChip(
                        onClick = {
                            input = when (quick) {
                                "Generate Code" -> "Create a complete, working screen with clean Material 3 UI and full functionality."
                                "Add feature" -> "Add a clean settings screen to this project without replacing unrelated files."
                                "Fix bugs" -> "Audit this project for compilation or runtime bugs and fix only the affected files."
                                "Explain code" -> "Explain the architecture and key files of this project."
                                else -> "Optimize performance and clean up code quality in this project."
                            }
                        },
                        label = { Text(quick) }
                    )
                }
            }

            LazyColumn(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentPadding = PaddingValues(12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                items(messages, key = { it.id }) { msg ->
                    val isUser = msg.role == "user"
                    val proposedFiles = remember(msg.proposedFilesJson) {
                        viewModel.decodeProposedFiles(msg.proposedFilesJson)
                    }

                    Card(
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(14.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (isUser) MaterialTheme.colorScheme.primaryContainer
                            else MaterialTheme.colorScheme.surfaceVariant
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Text(
                                text = if (isUser) "You" else "CodeForge AI",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.primary
                            )
                            Spacer(Modifier.height(4.dp))
                            Text(text = msg.content, style = MaterialTheme.typography.bodyMedium)

                            if (proposedFiles.isNotEmpty()) {
                                Spacer(Modifier.height(10.dp))
                                Text(
                                    text = "Proposed File Changes (${proposedFiles.size}):",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.Bold
                                )
                                proposedFiles.forEach { file ->
                                    Text(
                                        text = "• ${file.path} (${file.content.lines().size} lines)",
                                        fontFamily = FontFamily.Monospace,
                                        style = MaterialTheme.typography.bodySmall
                                    )
                                }
                                Spacer(Modifier.height(8.dp))
                                if (msg.isApplied) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.tertiary)
                                        Spacer(Modifier.width(6.dp))
                                        Text("Applied to project", color = MaterialTheme.colorScheme.tertiary)
                                    }
                                } else {
                                    Button(onClick = {
                                        viewModel.approveAndApplyAiChanges(proposedFiles, msg.id)
                                    }) {
                                        Text("Approve & Apply Changes")
                                    }
                                }
                            }
                        }
                    }
                }

                if (isThinking) {
                    item {
                        Row(
                            modifier = Modifier.padding(8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            CircularProgressIndicator()
                            Text(if (codeGenEnabled) "Analyzing project & generating code..." else "Thinking...")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                OutlinedTextField(
                    value = input,
                    onValueChange = { input = it },
                    placeholder = {
                        Text(
                            if (codeGenEnabled) "Ask AI to build, edit, or debug code..."
                            else "Ask anything (Chat Only — no code edits)..."
                        )
                    },
                    modifier = Modifier.weight(1f),
                    maxLines = 4
                )
                Spacer(Modifier.width(8.dp))
                IconButton(
                    onClick = {
                        val prompt = input.trim()
                        if (prompt.isNotBlank() && !isThinking) {
                            input = ""
                            viewModel.sendAiPrompt(prompt)
                        }
                    }
                ) {
                    Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                }
            }
        }
    }

    if (showNewAppDialog) {
        var projName by remember { mutableStateOf("") }
        var projType by remember { mutableStateOf("ANDROID") }
        var projPrompt by remember { mutableStateOf("") }

        AlertDialog(
            onDismissRequest = { showNewAppDialog = false },
            title = { Text("Generate New App / Code with AI", fontWeight = FontWeight.Bold) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = projName,
                        onValueChange = { projName = it },
                        label = { Text("Project Name") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf("ANDROID", "WEB", "PYTHON").forEach { type ->
                            FilterChip(
                                selected = projType == type,
                                onClick = { projType = type },
                                label = { Text(type) }
                            )
                        }
                    }
                    OutlinedTextField(
                        value = projPrompt,
                        onValueChange = { projPrompt = it },
                        label = { Text("Describe what you want to build") },
                        minLines = 3,
                        maxLines = 5,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            },
            confirmButton = {
                Button(
                    onClick = {
                        if (projPrompt.isNotBlank()) {
                            viewModel.generateNewProjectWithAi(projName, projType, projPrompt)
                            showNewAppDialog = false
                        }
                    }
                ) {
                    Text("Generate")
                }
            },
            dismissButton = {
                TextButton(onClick = { showNewAppDialog = false }) {
                    Text("Cancel")
                }
            }
        )
    }
}
