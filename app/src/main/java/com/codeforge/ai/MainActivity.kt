package com.codeforge.ai

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import com.codeforge.ai.ui.navigation.AppNavigation
import com.codeforge.ai.ui.theme.CodeForgeTheme
import com.codeforge.ai.ui.viewmodel.MainViewModel

class MainActivity : ComponentActivity() {

    private val mainViewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val darkTheme by mainViewModel.darkTheme.collectAsState()
            CodeForgeTheme(darkTheme = darkTheme) {
                AppNavigation(viewModel = mainViewModel)
            }
        }
    }
}
