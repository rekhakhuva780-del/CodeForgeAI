package com.codeforge.ai.ui.navigation

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Code
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.SmartToy
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.navigation.NavGraph.Companion.findStartDestination
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.codeforge.ai.ui.screens.AiChatScreen
import com.codeforge.ai.ui.screens.BuildApkScreen
import com.codeforge.ai.ui.screens.CodeEditorScreen
import com.codeforge.ai.ui.screens.DashboardScreen
import com.codeforge.ai.ui.screens.GitHubScreen
import com.codeforge.ai.ui.screens.ProjectsScreen
import com.codeforge.ai.ui.screens.SettingsScreen
import com.codeforge.ai.ui.viewmodel.MainViewModel

data class BottomNavItem(val route: String, val label: String, val icon: ImageVector)

@Composable
fun AppNavigation(viewModel: MainViewModel) {
    val navController = rememberNavController()
    val snackbarHostState = remember { SnackbarHostState() }
    val isBusy by viewModel.isBusy.collectAsState()

    LaunchedEffect(Unit) {
        viewModel.toastMessage.collect { msg ->
            snackbarHostState.showSnackbar(msg)
        }
    }

    val navItems = listOf(
        BottomNavItem("dashboard", "Home", Icons.Default.Home),
        BottomNavItem("ai_chat", "AI Agent", Icons.Default.SmartToy),
        BottomNavItem("editor", "Editor", Icons.Default.Code),
        BottomNavItem("github", "GitHub", Icons.Default.CloudUpload),
        BottomNavItem("build_apk", "Build", Icons.Default.Build)
    )

    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route

    Scaffold(
        snackbarHost = { SnackbarHost(snackbarHostState) },
        bottomBar = {
            NavigationBar {
                navItems.forEach { item ->
                    NavigationBarItem(
                        selected = currentRoute == item.route,
                        onClick = {
                            navController.navigate(item.route) {
                                popUpTo(navController.graph.findStartDestination().id) { saveState = true }
                                launchSingleTop = true
                                restoreState = true
                            }
                        },
                        icon = { Icon(item.icon, contentDescription = item.label) },
                        label = { Text(item.label) }
                    )
                }
            }
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding)) {
            NavHost(navController = navController, startDestination = "dashboard") {
                composable("dashboard") {
                    DashboardScreen(
                        viewModel = viewModel,
                        onNavigate = { route -> navController.navigate(route) }
                    )
                }
                composable(
                    route = "projects?create={create}",
                    arguments = listOf(navArgument("create") { type = NavType.BoolType; defaultValue = false })
                ) { entry ->
                    val create = entry.arguments?.getBoolean("create") ?: false
                    ProjectsScreen(
                        viewModel = viewModel,
                        openCreateInitially = create,
                        onOpenEditor = { navController.navigate("editor") }
                    )
                }
                composable("editor") {
                    CodeEditorScreen(viewModel = viewModel)
                }
                composable("ai_chat") {
                    AiChatScreen(viewModel = viewModel)
                }
                composable("github") {
                    GitHubScreen(viewModel = viewModel)
                }
                composable("build_apk") {
                    BuildApkScreen(viewModel = viewModel)
                }
                composable("settings") {
                    SettingsScreen(viewModel = viewModel)
                }
            }

            if (isBusy) {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }
    }
}
