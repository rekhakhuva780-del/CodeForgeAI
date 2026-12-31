package com.codeforge.ai.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import com.codeforge.ai.data.local.AiProviderType
import com.codeforge.ai.ui.viewmodel.MainViewModel

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(viewModel: MainViewModel) {
    val storage = viewModel.secureStorage
    val darkTheme by viewModel.darkTheme.collectAsState()
    val totalTokens by viewModel.totalTokens.collectAsState()

    var provider by remember { mutableStateOf(storage.aiProvider) }
    var apiKey by remember(provider) {
        mutableStateOf(
            when (provider) {
                AiProviderType.GEMINI -> storage.geminiApiKey
                AiProviderType.OPENAI -> storage.openAiApiKey
                AiProviderType.CUSTOM -> storage.customApiKey
            }
        )
    }
    var model by remember(provider) {
        mutableStateOf(storage.selectedModel.ifBlank { provider.defaultModel })
    }
    var customBaseUrl by remember { mutableStateOf(storage.customBaseUrl) }
    var showKey by remember { mutableStateOf(false) }

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings & AI Providers", fontWeight = FontWeight.Bold) })
        }
    ) { padding ->
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("AI Provider Configuration", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            AiProviderType.entries.forEach { item ->
                                FilterChip(
                                    selected = provider == item,
                                    onClick = {
                                        provider = item
                                        model = item.defaultModel
                                    },
                                    label = { Text(item.displayName) }
                                )
                            }
                        }

                        OutlinedTextField(
                            value = apiKey,
                            onValueChange = { apiKey = it },
                            label = { Text("${provider.displayName} API Key") },
                            singleLine = true,
                            visualTransformation = if (showKey) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showKey = !showKey }) {
                                    Icon(
                                        imageVector = if (showKey) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle visibility"
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = model,
                            onValueChange = { model = it },
                            label = { Text("Model Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (provider == AiProviderType.CUSTOM) {
                            OutlinedTextField(
                                value = customBaseUrl,
                                onValueChange = { customBaseUrl = it },
                                label = { Text("OpenAI-Compatible Base URL") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                        }

                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Button(
                                onClick = { viewModel.saveAiSettings(provider, apiKey, model, customBaseUrl) },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save Securely")
                            }
                            OutlinedButton(
                                onClick = {
                                    viewModel.saveAiSettings(provider, apiKey, model, customBaseUrl)
                                    viewModel.testAiConnection()
                                },
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Test Connection")
                            }
                        }
                    }
                }
            }

            item {
                Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Usage & Security", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                        Text("Total AI Tokens Used: $totalTokens", style = MaterialTheme.typography.bodyMedium)
                        Text(
                            "All API keys and GitHub tokens are encrypted locally with Android Keystore (AES-256-GCM) and never written to logs.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            }

            item {
                Card(shape = RoundedCornerShape(14.dp), modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(16.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column {
                            Text("Dark Developer Theme", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text("Switch between Dark and Light Material 3 themes", style = MaterialTheme.typography.bodySmall)
                        }
                        Switch(checked = darkTheme, onCheckedChange = { viewModel.toggleTheme(it) })
                    }
                }
            }
        }
    }
}
