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
import androidx.activity.result.ActivityResultLauncher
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

    /**
     * They really left for that page. Android hands over the prompt's answer just before onResume, so when a
     * blocked prompt sends them to Settings, that same onResume must not count as coming back.
     */
    private var leftForSettings = false

    /** False when they went there from the "Allow" banner: just refresh, don't start a scan. */
    private var runAfterSettings = true

    /** The settings page we sent them to is for photos & videos (the prompt is blocked), not All files access. */
    private var settingsForMedia = false

    /** What to open once access is granted: null = the duplicate scan. */
    private var pendingTool: Tool? = null

    /** What to do once access is granted is comparing the phone with the open cloud account, not a scan. */
    private var pendingPhoneCheck = false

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
        if (pendingPhoneCheck) {
            pendingPhoneCheck = false
            viewModel.checkPhoneAgainstCloud()
            return
        }
        val t = pendingTool
        pendingTool = null
        if (t == null) viewModel.startScan() else viewModel.openTool(t)
    }

    private fun refreshAccess(): StorageAccess {
        val access = StorageAccessCheck.current(this)
        viewModel.setAccess(access, StorageAccessCheck.onlySelectedPhotos(this))
        return access
    }

    /** "scan" or the list the user asked for: goes on the access events. */
    private fun pendingName() = if (pendingPhoneCheck) "cloud_phone" else pendingTool?.name?.lowercase() ?: "scan"

    /** Whether Android offered to explain just before the prompt was shown (tells a no from a blocked prompt). */
    private var rationaleBefore = false

    /** The prompt was opened to allow more photos than the chosen ones. */
    private var widening = false

    private fun canExplain() = shouldShowRequestPermissionRationale(
        if (Build.VERSION.SDK_INT >= 33) Manifest.permission.READ_MEDIA_IMAGES else Manifest.permission.READ_EXTERNAL_STORAGE
    )

    /** Android's own prompt: photos & videos on 11+, storage (everything) on 8-10. */
    private fun askForFiles(launcher: ActivityResultLauncher<Array<String>>) {
        rationaleBefore = canExplain()
        if (StorageAccessCheck.mediaModeSupported) {
            Telemetry.event("media_permission_request", "for" to pendingName())
            launcher.launch(StorageAccessCheck.mediaPermissions())
        } else {
            Telemetry.event("storage_permission_request", "for" to pendingName())
            launcher.launch(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE))
        }
    }

    /** The answer to [askForFiles]: carry on with what they tapped, or say calmly what is missing. */
    private fun onFilesAnswer() {
        val media = StorageAccessCheck.mediaModeSupported
        val ok = refreshAccess() != StorageAccess.NONE
        val partial = StorageAccessCheck.onlySelectedPhotos(this)
        Telemetry.event(
            if (media) "media_permission_result" else "storage_permission_result",
            "granted" to ok, "partial" to partial, "for" to pendingName()
        )
        if (ok) {
            // Asked for from Home's banner: other photos may be readable now, but nobody tapped a scan.
            if (widening && viewModel.state.value.phase == Phase.IDLE) viewModel.refreshHome(force = true) else runPending()
            return
        }
        val prefs = Prefs(this)
        val after = canExplain()
        // After a second no Android answers for the user without showing anything: their settings page is
        // the only way left.
        val blocked = !rationaleBefore && !after && prefs.storageDenied
        if (rationaleBefore || after) prefs.storageDenied = true
        if (blocked) openAppSettings()
        else viewModel.showMessage(
            if (media) "Cloneout needs your photos and videos to look for copies"
            else "Cloneout needs storage access to look for copies"
        )
    }

    private fun openAppSettings() {
        Telemetry.event("app_settings_open", "for" to pendingName())
        android.widget.Toast.makeText(
            this,
            if (StorageAccessCheck.mediaModeSupported) "Tap Permissions, then allow photos and videos"
            else "Tap Permissions, then allow Storage",
            android.widget.Toast.LENGTH_LONG
        ).show()
        try {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:$packageName")))
            scanAfterSettings = true
            runAfterSettings = true
            settingsForMedia = true
        } catch (e: Exception) {
            Telemetry.error("app_settings", e)
        }
    }

    /** Android may drop the activity while its settings page is in front: remember what was asked for. */
    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putBoolean("scanAfterSettings", scanAfterSettings)
        outState.putBoolean("runAfterSettings", runAfterSettings)
        outState.putBoolean("settingsForMedia", settingsForMedia)
        outState.putBoolean("rationaleBefore", rationaleBefore)
        outState.putString("pendingTool", pendingTool?.name)
        outState.putBoolean("pendingPhoneCheck", pendingPhoneCheck)
    }

    private fun restoreAsked(saved: Bundle?) {
        if (saved == null) return
        scanAfterSettings = saved.getBoolean("scanAfterSettings")
        leftForSettings = scanAfterSettings
        runAfterSettings = saved.getBoolean("runAfterSettings", true)
        settingsForMedia = saved.getBoolean("settingsForMedia")
        rationaleBefore = saved.getBoolean("rationaleBefore")
        pendingTool = Tool.entries.firstOrNull { it.name == saved.getString("pendingTool") }
        pendingPhoneCheck = saved.getBoolean("pendingPhoneCheck")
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
        settingsForMedia = false
        Telemetry.event("storage_permission_request", "for" to if (runAfter) pendingName() else "upgrade")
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
        restoreAsked(savedInstanceState)
        Telemetry.init(application)
        refreshAccess()
        WeeklyCheck.sync(this, Prefs(this).weeklyCheck)
        com.dpjha.cloneout.work.StorageWatch.sync(this, Prefs(this).lowStorageAlert)
        // Ads and analytics only start once the consent flow allows it.
        gatherConsent()
        setContent {
            val state by viewModel.state.collectAsState()
            AppTheme(state.themeMode, state.dynamicColor, onGradient = state.welcome) {
              Box(Modifier.fillMaxSize()) {
                Surface(color = MaterialTheme.colorScheme.background) {
                    val filesLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.RequestMultiplePermissions()
                    ) { grants -> if (grants.isNotEmpty()) onFilesAnswer() }
                    // Media-only mode: the system's own trash / delete confirmation.
                    val systemCleanLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartIntentSenderForResult()
                    ) { result -> viewModel.onSystemCleanResult(result.resultCode == Activity.RESULT_OK) }
                    val cloudLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartIntentSenderForResult()
                    ) { result -> viewModel.cloud.onAnswer(result.data.takeIf { result.resultCode == Activity.RESULT_OK }) }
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
                                is UiEvent.CloudConsent -> try {
                                    cloudLauncher.launch(IntentSenderRequest.Builder(e.sender).build())
                                } catch (ex: Exception) {
                                    Telemetry.error("cloud_consent", ex)
                                    viewModel.cloud.onAnswer(null)
                                }
                                UiEvent.AskNotifications -> if (Build.VERSION.SDK_INT >= 33) {
                                    notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                                }
                                UiEvent.RequestReview -> requestReview()
                            }
                        }
                    }

                    // Uses what they allowed, or asks: explained first if they said no before.
                    val withFiles: () -> Unit = {
                        widening = false
                        val access = refreshAccess()
                        Telemetry.event("scan_tap", "for" to pendingName(), "access" to access.name.lowercase())
                        when {
                            access != StorageAccess.NONE -> runPending()
                            StorageAccessCheck.mediaModeSupported && Prefs(this@MainActivity).storageDenied -> {
                                Telemetry.event("access_explainer_view")
                                showAccessDialog = true
                            }
                            // First time: straight to Android's own prompt, then the scan.
                            else -> askForFiles(filesLauncher)
                        }
                    }

                    MainScreen(
                        state = state,
                        vm = viewModel,
                        onScan = { tool ->
                            pendingTool = tool
                            pendingPhoneCheck = false
                            withFiles()
                        },
                        onCheckPhone = {
                            pendingTool = null
                            pendingPhoneCheck = true
                            withFiles()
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
                            // From Home, coming back just refreshes the screen; no surprise scan. From results or a
                            // list, the same thing runs again, now over everything.
                            val s = viewModel.state.value
                            pendingTool = if (s.place == Place.WHATSAPP && s.phase != Phase.IDLE) Tool.WHATSAPP else s.tool
                            pendingPhoneCheck = s.phase == Phase.CLOUD
                            if (s.onlyChosen) {
                                // Android's own prompt again: all photos, or a different choice.
                                widening = true
                                askForFiles(filesLauncher)
                            } else openAllFilesSettings(runAfter = s.phase != Phase.IDLE)
                        }
                    )

                    if (showAccessDialog) {
                        AccessExplainerDialog(
                            onFull = {
                                Telemetry.event("access_choice", "choice" to "full")
                                showAccessDialog = false
                                openAllFilesSettings()
                            },
                            onMedia = {
                                Telemetry.event("access_choice", "choice" to "media")
                                showAccessDialog = false
                                askForFiles(filesLauncher)
                            },
                            onDismiss = {
                                Telemetry.event("access_choice", "choice" to "dismiss")
                                showAccessDialog = false
                                pendingTool = null
                                pendingPhoneCheck = false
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

    override fun onPause() {
        super.onPause()
        if (scanAfterSettings) leftForSettings = true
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
        if (scanAfterSettings && leftForSettings) {
            scanAfterSettings = false
            leftForSettings = false
            val granted = if (settingsForMedia) access != StorageAccess.NONE else access == StorageAccess.FULL
            Telemetry.event(
                if (settingsForMedia) "media_permission_result" else "storage_permission_result",
                "granted" to granted, "for" to if (runAfterSettings) pendingName() else "upgrade", "via" to "settings"
            )
            if (granted && runAfterSettings) runPending()
        }
    }
}
