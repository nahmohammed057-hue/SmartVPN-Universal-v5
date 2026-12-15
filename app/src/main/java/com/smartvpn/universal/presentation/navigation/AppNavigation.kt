package com.smartvpn.universal.presentation.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.smartvpn.universal.presentation.ui.screens.MainScreen
import com.smartvpn.universal.presentation.ui.screens.ManualImportScreen
import com.smartvpn.universal.presentation.ui.screens.PermissionsHubScreen
import com.smartvpn.universal.presentation.ui.screens.SettingsScreen
import com.smartvpn.universal.presentation.viewmodel.MainViewModel

sealed class ScreenRoute(val route: String) {
    data object Main : ScreenRoute("main")
    data object Settings : ScreenRoute("settings")
    data object ManualImport : ScreenRoute("manual_import")
    data object PermissionsHub : ScreenRoute("permissions_hub")
}

@Composable
fun AppNavigation(viewModel: MainViewModel) {
    val navController = rememberNavController()

    NavHost(
        navController = navController,
        startDestination = ScreenRoute.Main.route
    ) {
        composable(ScreenRoute.Main.route) {
            MainScreen(
                viewModel = viewModel,
                onNavigateToSettings = {
                    navController.navigate(ScreenRoute.Settings.route)
                },
                onNavigateToManualImport = {
                    navController.navigate(ScreenRoute.ManualImport.route)
                },
                onNavigateToPermissions = {
                    navController.navigate(ScreenRoute.PermissionsHub.route)
                }
            )
        }
        composable(ScreenRoute.Settings.route) {
            SettingsScreen(
                viewModel = viewModel,
                onNavigateBack = {
                    navController.popBackStack()
                },
                onNavigateToManualImport = {
                    navController.navigate(ScreenRoute.ManualImport.route)
                },
                onNavigateToPermissions = {
                    navController.navigate(ScreenRoute.PermissionsHub.route)
                }
            )
        }
        composable(ScreenRoute.ManualImport.route) {
            ManualImportScreen(
                viewModel = viewModel,
                onNavigateBack = {
                    navController.popBackStack()
                }
            )
        }
        composable(ScreenRoute.PermissionsHub.route) {
            PermissionsHubScreen(
                viewModel = viewModel,
                onNavigateBack = {
                    navController.popBackStack()
                }
            )
        }
    }
}
