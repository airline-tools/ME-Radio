package org.onedroid.radiowave.app.navigation

import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import org.onedroid.radiowave.presentation.settings.SettingViewModel
import org.koin.compose.viewmodel.koinViewModel
import org.onedroid.radiowave.presentation.news.NewsMatchesViewModel

@Composable
fun NavigationScreenRoot(
    settingViewModel: SettingViewModel
) {
    val rootNavController = rememberNavController()
    // Keep the bulletin controller alive while navigating back to the radio.
    val newsMatchesViewModel = koinViewModel<NewsMatchesViewModel>()
    Scaffold {
        NavHost(
            navController = rootNavController,
            startDestination = Route.Home,
        ) {
            navGraphBuilder(
                rootNavController = rootNavController,
                settingViewModel = settingViewModel,
                newsMatchesViewModel = newsMatchesViewModel
            )
        }
    }
}