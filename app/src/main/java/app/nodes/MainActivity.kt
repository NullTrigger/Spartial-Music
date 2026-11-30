/*
 * Copyright (C) 2026 The Spartial Music Authors.
 * Licensed under GPL-3.0-or-later. See LICENSE.
 */

package app.nodes

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import app.nodes.core.data.AppSettings
import app.nodes.core.crash.CrashReport
import app.nodes.core.crash.CrashStore
import app.nodes.core.data.SettingsRepository
import app.nodes.core.integrations.IntegrationRedirects
import app.nodes.core.source.youtubemusic.InnerTubeAuth
import app.nodes.core.update.UpdateNotifier
import app.nodes.ui.navigation.SpartialApp
import app.nodes.ui.screens.crash.CrashActivity
import app.nodes.ui.screens.crash.CrashDialog
import app.nodes.ui.screens.onboarding.OnboardingRules
import app.nodes.ui.screens.onboarding.hasExistingLibraryData
import app.nodes.ui.theme.SpartialBlack
import app.nodes.ui.theme.SpartialTheme
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    @Inject
    lateinit var settings: SettingsRepository

    @Inject
    lateinit var innerTubeAuth: InnerTubeAuth

    @Inject
    lateinit var updateNotifier: UpdateNotifier

    @Inject
    lateinit var integrationRedirects: IntegrationRedirects

    @Volatile
    private var settingsLoaded = false

    /**
     * Captured before anything can write: an existing library database means
     * this device already had the app, so the first-run wizard stays hidden.
     */
    private var existingInstall = false

    /** The browser has come back with an OAuth code while the screen was up. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntegrationRedirect(intent)
    }

    private fun handleIntegrationRedirect(intent: Intent?) {
        val data = intent?.data ?: return
        if (data.scheme == IntegrationRedirects.SCHEME) integrationRedirects.deliver(data)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        splashScreen.setKeepOnScreenCondition { !settingsLoaded }
        super.onCreate(savedInstanceState)
        existingInstall = hasExistingLibraryData(this)
        enableEdgeToEdge()
        handleIntegrationRedirect(intent)

        setContent {
            // The previous run died: ask before Home appears. The report itself
            // is only read if the user decides to look at it.
            var pendingCrash by remember {
                mutableStateOf(CrashReport.pendingReport(this@MainActivity))
            }
            var appSettings by remember { mutableStateOf<AppSettings?>(null) }

            LaunchedEffect(Unit) {
                settings.settings.collect { current ->
                    appSettings = current
                    settingsLoaded = true
                }
            }

            // Installs that signed in before account names were adopted keep
            // the default profile name. Pick the name up from the stored
            // session once, without overwriting a name the user chose.
            LaunchedEffect(Unit) {
                OnboardingRules.suggestedUsername(innerTubeAuth.account.value?.name.orEmpty())
                    ?.let { settings.adoptProfileNameIfDefault(it) }
            }

            val current = appSettings
            // Decided once, and never re-decided: finishing the wizard flips the
            // stored flag, and a NavHost whose start destination changes would
            // rebuild its graph under the user's feet.
            var startOnboarding by remember { mutableStateOf<Boolean?>(null) }
            LaunchedEffect(current) {
                if (current != null && startOnboarding == null) {
                    startOnboarding = OnboardingRules.showOnboarding(
                        onboardingCompleted = current.onboardingCompleted,
                        existingInstall = existingInstall,
                    )
                }
            }

            SpartialTheme {
                val firstRun = startOnboarding
                if (current == null || firstRun == null) {
                    Box(
                        Modifier
                            .fillMaxSize()
                            .background(SpartialBlack),
                    )
                } else {
                    SpartialApp(startOnboarding = firstRun)
                }
            }

            val crash = pendingCrash
            if (crash != null) {
                CrashDialog(
                    report = crash,
                    onView = {
                        val text = CrashStore.read(crash.file)
                        CrashReport.markSeen(this@MainActivity)
                        pendingCrash = null
                        val intent = Intent(this@MainActivity, CrashActivity::class.java)
                        if (text != null) intent.putExtra(CrashActivity.EXTRA_REPORT, text)
                        startActivity(intent)
                    },
                    onDismiss = {
                        CrashReport.markSeen(this@MainActivity)
                        pendingCrash = null
                    },
                )
            }

            NotificationPermissionRequest(
                onGranted = {
                    // The launch-time check ran before the permission existed on
                    // a first run; repeat it now that notifications can be posted.
                    this@MainActivity.lifecycleScope.launch { updateNotifier.notifyIfAvailable() }
                },
            )
        }
    }
}

/**
 * Playback and update notifications need POST_NOTIFICATIONS on Android 13+.
 * Asked when missing; declining only costs the notification, not playback.
 */
@Composable
private fun NotificationPermissionRequest(onGranted: () -> Unit) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) onGranted()
    }
    LaunchedEffect(Unit) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
        if (!granted) {
            launcher.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
}
