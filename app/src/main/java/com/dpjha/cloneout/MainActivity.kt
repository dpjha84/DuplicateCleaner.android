package com.dpjha.cloneout

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.dpjha.cloneout.ads.ConsentManager
import com.dpjha.cloneout.data.Prefs
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.StorageAccessCheck
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.telemetry.Telemetry
import com.dpjha.cloneout.ui.AccessExplainerDialog
import com.dpjha.cloneout.ui.MainScreen
import com.dpjha.cloneout.ui.ProActions
import com.dpjha.cloneout.ui.theme.AppTheme
import com.dpjha.cloneout.work.WeeklyCheck
import com.google.android.play.core.review.ReviewManagerFactory

class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    /** Set when we sent the user to Settings for All files access (checked when they come back). */
    private var scanAfterSettings = false

    /** False when they went there from the "Allow" banner: just refresh, don't start a scan. */
    private var runAfterSettings = true

    /** What to open once access is granted: null = the duplicate scan. */
    private var pendingTool: Tool? = null

    /** Consent flow state: retried on resume if an attempt ended without an answer (e.g. offline). */
    private var consentReady = false
    private var consentRunning = false

    private fun gatherConsent() {
        if (consentReady || consentRunning) return
        consentRunning = true
        ConsentManager.gather(
            this,
            onReady = {
                consentReady = true
                Telemetry.setConsent(true)
                viewModel.startAds()
            },
            onFinished = { consentRunning = false }
        )
    }

    /** The "why we need access" dialog shown before the system's permission screens. */
    private var showAccessDialog by mutableStateOf(false)

    private fun runPending() {
        val t = pendingTool
        pendingTool = null
        if (t == null) viewModel.startScan() else viewModel.openTool(t)
    }

    private fun refreshAccess(): StorageAccess {
        val access = StorageAccessCheck.current(this)
        viewModel.setAccess(access)
        return access
    }

    /**
     * Sends the user to the system page for All files access (Android 11+). Where Android allows it
     * (up to Android 13), the page closes by itself as soon as the switch is on; on 14+ the user presses
     * Back. Either way onResume carries on: the scan or list they asked for starts.
     */
    @Suppress("DEPRECATION") // startActivityForResult: finishActivity() needs our own request code.
    private fun openAllFilesSettings(runAfter: Boolean = true) {
        scanAfterSettings = true
        runAfterSettings = runAfter
        Telemetry.event("storage_permission_request")
        // Android 14+ won't let an app close the Settings page or come back by itself (tested on
        // emulators: 11 returns on its own, 14-16 don't), so say what to do there. The scan starts as
        // soon as the user is back either way.
        android.widget.Toast.makeText(
            this,
            if (Build.VERSION.SDK_INT >= 34) "Turn on Cloneout, then press Back" else "Turn on Cloneout to continue",
            android.widget.Toast.LENGTH_LONG
        ).show()
        try {
            startActivityForResult(
                Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")),
                REQ_ALL_FILES
            )
        } catch (e: Exception) {
            // Some phones lack the per-app page; fall back to the general list.
            startActivityForResult(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION), REQ_ALL_FILES)
        }
        watchForAllFilesAccess()
    }

    private val accessWatch = android.os.Handler(android.os.Looper.getMainLooper())
    private var accessWatchUntil = 0L

    /** Checks twice a second (for up to 3 minutes) whether access was granted, then closes the settings page. */
    private fun watchForAllFilesAccess() {
        accessWatch.removeCallbacksAndMessages(null)
        accessWatchUntil = android.os.SystemClock.uptimeMillis() + 3 * 60_000L
        val tick = object : Runnable {
            override fun run() {
                if (StorageAccessCheck.hasFull(this@MainActivity)) {
                    Telemetry.event("storage_permission_auto_return")
                    // Closes only the page we opened; we come back to the front and onResume starts the scan.
                    finishActivity(REQ_ALL_FILES)
                } else if (android.os.SystemClock.uptimeMillis() < accessWatchUntil && !isFinishing) {
                    accessWatch.postDelayed(this, 500)
                }
            }
        }
        accessWatch.postDelayed(tick, 500)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        Telemetry.init(application)
        refreshAccess()
        WeeklyCheck.sync(this, Prefs(this).weeklyCheck)
        com.dpjha.cloneout.work.StorageWatch.sync(this, Prefs(this).lowStorageAlert)
        // Ads and analytics only start once the consent flow allows it.
        gatherConsent()
        setContent {
            val state by viewModel.state.collectAsState()
            AppTheme(state.themeMode, state.dynamicColor) {
              Box(Modifier.fillMaxSize()) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    // Android 8-10: the classic storage permission gives full access.
                    val legacyLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestMultiplePermissions()
                    ) { grants ->
                        if (grants.isNotEmpty()) {
                            val ok = refreshAccess() == StorageAccess.FULL
                            Telemetry.event("storage_permission_result", "granted" to ok)
                            if (ok) runPending()
                        }
                    }
                    // Android 11+: photos, videos and audio only.
                    val mediaLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestMultiplePermissions()
                    ) { grants ->
                        if (grants.isNotEmpty()) {
                            val ok = refreshAccess() != StorageAccess.NONE
                            Telemetry.event("media_permission_result", "granted" to ok)
                            if (ok) runPending() else viewModel.showMessage("Cloneout needs access to your photos and videos to look for copies")
                        }
                    }
                    // Media-only mode: the system's own trash / delete confirmation.
                    val systemCleanLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartIntentSenderForResult()
                    ) { result -> viewModel.onSystemCleanResult(result.resultCode == Activity.RESULT_OK) }
                    val notifLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestPermission()
                    ) { granted -> Telemetry.event("notif_permission_result", "granted" to granted) }

                    LaunchedEffect(Unit) {
                        viewModel.events.collect { e ->
                            when (e) {
                                is UiEvent.SystemClean -> try {
                                    systemCleanLauncher.launch(IntentSenderRequest.Builder(e.sender).build())
                                } catch (ex: Exception) {
                                    viewModel.onSystemCleanResult(false)
                                }
                                UiEvent.AskNotifications -> if (Build.VERSION.SDK_INT >= 33) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                UiEvent.RequestReview -> requestReview()
                            }
                        }
                    }

                    MainScreen(
                        state = state,
                        vm = viewModel,
                        onScan = { tool ->
                            pendingTool = tool
                            when {
                                refreshAccess() != StorageAccess.NONE -> runPending()
                                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                                    Telemetry.event("access_explainer_view")
                                    showAccessDialog = true
                                }
                                else -> {
                                    Telemetry.event("storage_permission_request")
                                    legacyLauncher.launch(
                                        arrayOf(
                                            Manifest.permission.READ_EXTERNAL_STORAGE,
                                            Manifest.permission.WRITE_EXTERNAL_STORAGE
                                        )
                                    )
                                }
                            }
                        },
                        pro = ProActions(
                            openPaywall = viewModel::openPaywall,
                            closePaywall = viewModel::closePaywall,
                            buy = { viewModel.buyPro(this@MainActivity) },
                            watchAd = { viewModel.watchAd(this@MainActivity) },
                            cleanFree = viewModel::cleanFreePortion,
                            restore = viewModel::restorePurchase
                        ),
                        onUpgradeAccess = {
                            Telemetry.event("access_upgrade_tap")
                            pendingTool = null
                            // Coming back with full access just refreshes the screen; no surprise scan.
                            openAllFilesSettings(runAfter = false)
                        }
                    )

                    if (showAccessDialog) {
                        AccessExplainerDialog(
                            mediaAvailable = StorageAccessCheck.mediaModeSupported,
                            onFull = {
                                Telemetry.event("access_choice", "choice" to "full")
                                showAccessDialog = false
                                openAllFilesSettings()
                            },
                            onMedia = {
                                Telemetry.event("access_choice", "choice" to "media")
                                showAccessDialog = false
                                mediaLauncher.launch(StorageAccessCheck.mediaPermissions())
                            },
                            onDismiss = {
                                Telemetry.event("access_choice", "choice" to "dismiss")
                                showAccessDialog = false
                                pendingTool = null
                            }
                        )
                    }
                }
              }
            }
        }
        if (savedInstanceState == null) handleOpenIntent(intent)
    }

    private companion object {
        const val REQ_ALL_FILES = 4101
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenIntent(intent)
    }

    /** A tap on the weekly notification: go straight to the scan or the WhatsApp list. */
    private fun handleOpenIntent(intent: Intent?) {
        val open = intent?.getStringExtra(WeeklyCheck.EXTRA_OPEN) ?: return
        intent.removeExtra(WeeklyCheck.EXTRA_OPEN)
        Telemetry.event("notification_open", "open" to open)
        // Low-storage alert: opening the app is the point; an open list stays as it was.
        if (open == com.dpjha.cloneout.work.StorageWatch.OPEN_HOME) return
        if (refreshAccess() == StorageAccess.NONE) return
        when (open) {
            WeeklyCheck.OPEN_SCAN -> viewModel.startScan()
            WeeklyCheck.OPEN_WHATSAPP -> viewModel.openTool(Tool.WHATSAPP)
        }
    }

    /** Google Play's rating card. Play decides whether it actually appears (it has its own quota). */
    private fun requestReview() {
        try {
            val manager = ReviewManagerFactory.create(this)
            manager.requestReviewFlow().addOnCompleteListener { task ->
                if (task.isSuccessful && !isFinishing) {
                    manager.launchReviewFlow(this, task.result)
                }
            }
        } catch (e: Exception) {
            Telemetry.error("review", e)
        }
    }

    override fun onResume() {
        super.onResume()
        // Back from the settings page (by itself or by the user): stop watching.
        accessWatch.removeCallbacksAndMessages(null)
        val access = refreshAccess()
        gatherConsent()
        Telemetry.setUserProperty(
            "notifications",
            if (androidx.core.app.NotificationManagerCompat.from(this).areNotificationsEnabled()) "on" else "off"
        )
        viewModel.refreshTrash()
        // Free space and the Home card sizes can change while the app is in the background.
        viewModel.refreshHome()
        if (scanAfterSettings) {
            scanAfterSettings = false
            val granted = access == StorageAccess.FULL
            Telemetry.event("storage_permission_result", "granted" to granted)
            if (granted && runAfterSettings) runPending()
        }
    }
}
