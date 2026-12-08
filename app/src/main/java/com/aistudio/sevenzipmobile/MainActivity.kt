package com.aistudio.sevenzipmobile

import android.content.ContentResolver
import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import com.aistudio.sevenzipmobile.ui.detail.ArchiveDetailRouteScreen
import com.aistudio.sevenzipmobile.ui.home.HomeRouteScreen
import com.aistudio.sevenzipmobile.ui.navigation.ArchiveDetailRoute
import com.aistudio.sevenzipmobile.ui.navigation.HomeRoute
import com.aistudio.sevenzipmobile.ui.navigation.OperationProgressRoute
import com.aistudio.sevenzipmobile.ui.progress.OperationProgressRouteScreen
import com.aistudio.sevenzipmobile.ui.theme.SevenZipMobileTheme
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    private var pendingIntentUri by mutableStateOf<String?>(null)
    private var externalArchiveUri by mutableStateOf<String?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)
        pendingIntentUri = if (savedInstanceState == null) {
            extractArchiveUri(intent)
        } else {
            savedInstanceState.getString(KEY_PENDING_EXTERNAL_URI)
        }
        enableEdgeToEdge()
        setContent {
            SevenZipMobileTheme {
                val navController = rememberNavController()
                LaunchedEffect(pendingIntentUri) {
                    val incomingUri = pendingIntentUri
                    if (!incomingUri.isNullOrBlank()) {
                        navController.popBackStack(HomeRoute, inclusive = false)
                        externalArchiveUri = incomingUri
                        pendingIntentUri = null
                    }
                }
                NavHost(
                    navController = navController,
                    startDestination = HomeRoute,
                ) {
                    composable<HomeRoute> {
                        HomeRouteScreen(
                            onOpenArchiveDetail = { uri, name ->
                                navController.navigate(ArchiveDetailRoute(uri, name))
                            },
                            onOpenProgress = { opId, title ->
                                navController.navigate(OperationProgressRoute(opId, title))
                            },
                            externalArchiveUri = externalArchiveUri,
                            onExternalArchiveConsumed = { externalArchiveUri = null },
                        )
                    }
                    composable<ArchiveDetailRoute> {
                        ArchiveDetailRouteScreen(
                            onNavigateBack = { navController.popBackStack() },
                            onOpenProgress = { opId, title ->
                                navController.navigate(OperationProgressRoute(opId, title))
                            },
                        )
                    }
                    composable<OperationProgressRoute> {
                        OperationProgressRouteScreen(
                            onFinished = { navController.popBackStack() },
                        )
                    }
                }
            }
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_PENDING_EXTERNAL_URI, pendingIntentUri ?: externalArchiveUri)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        extractArchiveUri(intent)?.let { uriString ->
            pendingIntentUri = uriString
        }
    }

    private fun extractArchiveUri(intent: Intent?): String? {
        if (intent == null || intent.action != Intent.ACTION_VIEW) return null
        val uri = intent.data
            ?: intent.clipData?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.uri
            ?: return null
        if (uri.scheme != ContentResolver.SCHEME_CONTENT) return null
        val authority = uri.authority?.substringAfterLast('@')
        if (authority.isNullOrBlank()) return null
        if (authority.equals("$packageName.fileprovider", ignoreCase = true) &&
            (intent.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION) == 0
        ) {
            return null
        }
        return uri.toString()
    }

    private companion object {
        const val KEY_PENDING_EXTERNAL_URI = "pending_external_archive_uri"
    }
}
