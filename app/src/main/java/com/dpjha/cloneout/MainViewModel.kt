package com.dpjha.cloneout

import android.app.Activity
import androidx.activity.ComponentActivity
import android.app.Application
import android.content.Intent
import android.content.IntentSender
import android.media.MediaScannerConnection
import android.os.Build
import android.provider.MediaStore
import androidx.core.app.NotificationManagerCompat
import android.os.SystemClock
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.dpjha.cloneout.ads.AdManager
import com.dpjha.cloneout.billing.BillingManager
import com.dpjha.cloneout.billing.Entitlements
import com.dpjha.cloneout.billing.PlayStoreClient
import com.dpjha.cloneout.billing.StoreClient
import com.dpjha.cloneout.cloud.CloudController
import com.dpjha.cloneout.cloud.CloudPhase
import com.dpjha.cloneout.cloud.CloudProvider
import com.dpjha.cloneout.cloud.CloudProviders
import com.dpjha.cloneout.cloud.CloudSection
import com.dpjha.cloneout.cloud.CloudState
import com.dpjha.cloneout.data.CleanMode
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.DuplicateScanner
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.FileFinder
import com.dpjha.cloneout.data.FileHashCache
import com.dpjha.cloneout.data.AndroidMediaIndex
import com.dpjha.cloneout.data.MediaIndex
import com.dpjha.cloneout.data.MediaLister
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.Prefs
import com.dpjha.cloneout.data.ScanProgress
import com.dpjha.cloneout.data.SimilarCandidate
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.SimilarPhoto
import com.dpjha.cloneout.data.SimilarPhotoScanner
import com.dpjha.cloneout.data.SmartChoice
import com.dpjha.cloneout.data.SmartKeeper
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.StorageAccessCheck
import com.dpjha.cloneout.data.StorageInfo
import com.dpjha.cloneout.data.isWaSent
import com.dpjha.cloneout.widget.StorageWidget
import com.dpjha.cloneout.work.StorageWatch
import com.dpjha.cloneout.data.ThemeMode
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.data.USUAL_KINDS
import com.dpjha.cloneout.data.Trash
import com.dpjha.cloneout.data.WaCategory
import com.dpjha.cloneout.data.waCategoryOf
import com.dpjha.cloneout.telemetry.Telemetry
import com.dpjha.cloneout.work.WeeklyCheck
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * TOOL = the Large files / WhatsApp media screen (its own list, not duplicate groups).
 * CLOUD = a cloud storage provider (see [CloudState]).
 */
enum class Phase { IDLE, SCANNING, RESULTS, TOOL, CLOUD }

/** Free users see this many similar-photo groups in full; the rest are blurred teasers. Tune freely. */
const val FREE_SIMILAR_GROUPS = 3

enum class Tab { HOME, TRASH, SETTINGS }

/** The two kinds of results: identical files and similar-looking photos. */
enum class ResultsTab { IDENTICAL, SIMILAR }

/** Which copy to keep in every duplicate group. Everything else is pre-selected. */
enum class KeepRule { SMART, OLDEST, NEWEST, SHORTEST_PATH, IN_FOLDER }

/** One-off things only the Activity can do (system dialogs, Play rating). */
sealed class UiEvent {
    /** Media-only mode: ask the system to trash or delete files (the user confirms in a system dialog). */
    class SystemClean(val sender: IntentSender) : UiEvent()
    /** Android 13+: show the notification permission dialog. */
    object AskNotifications : UiEvent()
    /** A cloud provider's own "allow access" page. */
    class CloudConsent(val sender: IntentSender) : UiEvent()
    /** Show the Google Play rating card. */
    object RequestReview : UiEvent()
}

/**
 * One-tap selections on the WhatsApp and Screenshots lists. Each picks the matching files that are
 * shown; tapping it again unpicks them.
 */
enum class QuickPick { OLD, SENT }

/** Sizes shown on the Home cards; null while (or until) they are counted. */
data class HomeCounts(
    val waBytes: Long, val waFiles: Int, val shotsBytes: Long, val shotsCount: Int,
    /** Null until counted: it takes the longest, and the others shouldn't wait for it. */
    val largeBytes: Long? = null
)

/** Android accepts only so many files in one trash / delete request; the rest stay selected. */
const val SYSTEM_CLEAN_MAX = 2000

/** An empty answer from Android's index is asked again this often, this far apart (2.5 s in total). */
internal const val RELIST_TRIES = 5
private const val RELIST_WAIT_MS = 500L

/** Optional button on a snackbar message. */
enum class SnackAction { VIEW_TRASH, UNDO }

data class FolderStat(val folder: String, val files: Int, val bytes: Long)

/** What a "Clean up" tap would act on right now. */
data class SelectionSummary(
    val files: List<MediaFile>,
    val bytes: Long,
    /** Groups where every copy is selected (nothing would be left). */
    val fullyRemovedGroups: Int
) {
    val count: Int get() = files.size
}

data class UiState(
    val tab: Tab = Tab.HOME,
    val phase: Phase = Phase.IDLE,
    val progress: ScanProgress = ScanProgress(),

    // Results
    val groups: List<DuplicateGroup> = emptyList(),
    /** Paths of files that Clean up will act on. */
    val selected: Set<String> = emptySet(),
    val keepRule: KeepRule = KeepRule.SMART,
    val keepFolder: String? = null,
    /** Smart's decision for every copy path (all copies of a group map to the same choice). */
    val smart: Map<String, SmartChoice> = emptyMap(),
    /** Paths of groups the user has looked at, so they stop showing as "needs review". */
    val reviewed: Set<String> = emptySet(),
    val reviewOnly: Boolean = false,
    /** Show and clean only this file type; null = everything. */
    val typeFilter: FileKind? = null,

    /** The page with one card per clean type is in front, not one of the types. */
    val overview: Boolean = false,

    /** The storage that is open (unless a cloud provider is). */
    val place: Place = Place.DEVICE,
    /** Files WhatsApp has, while it is open. */
    val placeFiles: Int = 0,
    /** [groups] is the result of a scan. False when a list was opened straight from Home. */
    val exactScanned: Boolean = false,

    // Similar photos of the open storage, also of a cloud provider
    val resultsTab: ResultsTab = ResultsTab.IDENTICAL,
    /** The check was started (it only starts when its tab is opened). */
    val similarScanned: Boolean = false,
    /** Photos there are to compare. */
    val similarPhotos: Int = 0,
    /** Photos in groups the user decided about themself. */
    val similarTouched: Set<String> = emptySet(),
    /** Never picked for the user: shared with others, say. */
    val similarGuarded: Set<String> = emptySet(),
    val similarRunning: Boolean = false,
    val similarProgress: Float = 0f,
    val similarGroups: List<SimilarGroup> = emptyList(),
    /** Photos Clean up will act on while the Similar tab is open. */
    val similarSelected: Set<String> = emptySet(),

    // Large files / WhatsApp media
    val tool: Tool? = null,
    val toolRunning: Boolean = false,
    val toolScanned: Int = 0,
    val toolFiles: List<MediaFile> = emptyList(),
    val toolSelected: Set<String> = emptySet(),
    /** The other lists of the open storage that are known already. */
    val toolLists: Map<Tool, ToolList> = emptyMap(),
    /** Large files: only show files at least this big. */
    val largeMinBytes: Long = FileFinder.LARGE_FLOOR,
    val toolKind: FileKind? = null,
    val waCategory: WaCategory? = null,
    /** How the open list is sorted; null = as usual for it. */
    val fileOrder: FileOrder? = null,
    /** WhatsApp: extra copies of files received more than once (one copy of each is kept). */
    val toolDupes: Set<String> = emptySet(),

    // Cloud storage
    val cloud: CloudState = CloudState(),
    /** Files are being moved to a provider's trash (it takes a moment, unlike on the phone). */
    val cloudCleaning: Boolean = false,

    /** First start: the welcome page is in front. */
    val welcome: Boolean = false,

    // Home
    val storage: StorageInfo? = null,
    val homeCounts: HomeCounts? = null,
    val lowStorageAlert: Boolean = true,

    // Settings
    val scanKinds: Set<FileKind> = USUAL_KINDS,
    val tickRules: TickRules = TickRules(),
    val minSizeBytes: Long = 1024L,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val dynamicColor: Boolean = false,
    val cleanMode: CleanMode = CleanMode.TRASH,
    val lifetimeFreedBytes: Long = 0L,
    val lifetimeFiles: Int = 0,

    // Trash
    val trashItems: List<MediaFile> = emptyList(),
    val trashSelected: Set<String> = emptySet(),

    // Monetization
    val isPro: Boolean = false,
    /** Testing aid is on: the Free plan is shown even if Google Play says Pro is owned. */
    val testFree: Boolean = false,
    /** Play Billing could not provide the Pro product (e.g. a sideloaded build). */
    val storeUnavailable: Boolean = false,
    val freeRemaining: Long = Entitlements.FREE_BYTES,
    val freeTotal: Long = Entitlements.FREE_BYTES,
    val proPrice: String? = null,
    val rewardReady: Boolean = false,
    /** True once the consent flow has allowed ads (banner ads wait for this). */
    val adsAllowed: Boolean = false,
    /** Ad top-ups still available today (daily cap). */
    val adsLeftToday: Int = Entitlements.MAX_ADS_PER_DAY,
    val showPaywall: Boolean = false,
    /** Buy was tapped and the store is still connecting; checkout follows by itself. */
    val buyWaiting: Boolean = false,
    /** Store and ad messages while the Pro screen is open (the snackbar would sit behind it). */
    val paywallNotice: String? = null,
    /** "Clean what fits free" was chosen, but it deletes for good, removes every copy or cleans a list: ask first. */
    val confirmFreeClean: Boolean = false,
    /** A free clean just ran and left files over the allowance (one line says what Pro would clean). */
    val freeCleanLeftovers: Boolean = false,
    /** "Share anonymous usage data" setting. */
    val shareUsage: Boolean = true,

    /** What the app can see: all files, photos/videos/audio only, or nothing yet. */
    val access: StorageAccess = StorageAccess.NONE,
    /** Android 14+: of the photos and videos, only the ones the user chose. */
    val onlyChosen: Boolean = false,
    /** Weekly "new duplicates" check (notification). */
    val weeklyCheck: Boolean = true,

    val message: String? = null,
    val messageAction: SnackAction? = null
) {
    val trashCount: Int get() = trashItems.size
    val trashBytes: Long get() = trashItems.sumOf { it.size }

    /** Groups for the current type filter. Heavy on big lists: wrap in remember(). */
    val scopedGroups: List<DuplicateGroup>
        get() = typeFilter?.let { k -> groups.filter { it.kind == k } } ?: groups

    fun selectionSummary(): SelectionSummary {
        val files = ArrayList<MediaFile>()
        var fully = 0
        for (g in scopedGroups) {
            var all = true
            for (f in g.files) {
                if (f.path in selected) files += f else all = false
            }
            if (all) fully++
        }
        return SelectionSummary(files, files.sumOf { it.size }, fully)
    }

    /** What the open storage shows. */
    val cleanType: CleanType
        get() = when {
            phase == Phase.CLOUD -> cloud.section.type
            tool != null -> tool.type
            resultsTab == ResultsTab.SIMILAR -> CleanType.SIMILAR
            else -> CleanType.DUPLICATES
        }

    /** What the open storage is called. */
    val storageName: String
        get() = if (phase == Phase.CLOUD) cloud.open?.name.orEmpty() else if (place == Place.WHATSAPP) "WhatsApp" else "Device"

    val order: FileOrder get() = fileOrder ?: cleanType.usualOrder

    /** Back leads to the page with all the clean types, not to Home. */
    val hasOverview: Boolean
        get() = if (phase == Phase.CLOUD) cloud.phase == CloudPhase.READY || cloud.previewing else exactScanned

    /** [files] as a list of this storage, with what is likely junk ticked. */
    fun tickedList(type: CleanType, files: List<MediaFile>): ToolList = ToolList(files, type.junk(files, tickRules, groups, selected))

    /** The same after the rules changed: only what they decide changes, what the user ticked or unticked stays so. */
    fun withRules(rules: TickRules): UiState {
        val next = copy(tickRules = rules)
        fun again(type: CleanType, files: List<MediaFile>, ticked: Set<String>): Set<String> {
            val before = tickedList(type, files).selected
            val after = next.tickedList(type, files).selected
            return ticked - (before - after) + (after - before)
        }
        return next.copy(
            toolSelected = tool?.let { again(it.type, toolFiles, toolSelected) } ?: toolSelected,
            toolLists = toolLists.mapValues { (t, list) -> ToolList(list.files, again(t.type, list.files, list.selected)) },
            cloud = cloud.withRules(rules)
        )
    }

    fun toolList(type: CleanType): ToolList? =
        if (type.tool != null && type.tool == tool) ToolList(toolFiles, toolSelected).takeIf { !toolRunning } else toolLists[type.tool]

    /** All but the best one, except what is never picked for the user. */
    fun similarPicksOf(g: SimilarGroup): List<String> = g.photos.drop(1).filter { it.sure }.map { it.file.path }.filter { it !in similarGuarded }

    fun similarPicks(): Set<String> = similarGroups.flatMapTo(HashSet()) { similarPicksOf(it) }

    fun similarSummary(): SelectionSummary {
        val files = ArrayList<MediaFile>()
        var fully = 0
        for (g in similarGroups) {
            var all = true
            for (p in g.photos) {
                if (p.file.path in similarSelected) files += p.file else all = false
            }
            if (all) fully++
        }
        return SelectionSummary(files, files.sumOf { it.size }, fully)
    }

    /**
     * The part of the selection the free allowance covers: biggest files first, as many as fit. Empty when
     * nothing fits, and for similar photos (Pro only).
     */
    fun freeSummary(): SelectionSummary {
        if (isPro || similarLocked || phase == Phase.CLOUD && !cloud.canClean) return SelectionSummary(emptyList(), 0L, 0)
        var budget = freeRemaining
        val files = activeSummary().files.sortedByDescending { it.size }.filter { f ->
            (f.size <= budget).also { if (it) budget -= f.size }
        }
        val paths = files.mapTo(HashSet()) { it.path }
        val fully = if (phase == Phase.CLOUD) {
            if (cloud.section == CloudSection.DUPLICATES) cloud.emptied(paths) else 0
        } else if (tool != null) 0 else scopedGroups.count { g -> g.files.all { it.path in paths } }
        return SelectionSummary(files, files.sumOf { it.size }, fully)
    }

    /** Files the tool screen shows right now (after the size / type filters), in no order the user chose. Heavy: wrap in remember(). */
    val toolShown: List<MediaFile>
        get() = when (tool) {
            Tool.LARGE -> toolFiles.filter { it.size >= largeMinBytes && (toolKind == null || it.kind == toolKind) }
            Tool.WHATSAPP -> toolFiles.filter { waCategory == null || waCategoryOf(it.path) == waCategory }
            Tool.SCREENSHOTS -> toolFiles
            null -> emptyList()
        }

    /** [files] of the open list as it shows them. [ticked]: what was ticked there for the user. */
    fun ordered(files: List<MediaFile>, ticked: Set<String>): List<MediaFile> =
        if (fileOrder == null && order != FileOrder.TICKED) files else files.inOrder(order, ticked)

    /** The files among [visible] that a quick pick selects. */
    fun quickPickFiles(pick: QuickPick, visible: List<MediaFile>): List<MediaFile> = when (pick) {
        QuickPick.SENT -> if (tool == Tool.WHATSAPP) visible.filter { isWaSent(it.path) } else emptyList()
        // Screenshots all start ticked; which ones do is chosen under "Change" ([TickRules]).
        QuickPick.OLD -> if (tool == Tool.SCREENSHOTS) emptyList() else cleanType.oldOnes(visible)
    }

    /** Selected files among the ones shown; filtered-out files are never cleaned. */
    fun toolSummary(visible: List<MediaFile> = toolShown): SelectionSummary {
        val files = visible.filter { it.path in toolSelected }
        return SelectionSummary(files, files.sumOf { it.size }, 0)
    }

    /** What Clean up acts on: only ever what the open page shows. */
    fun activeSummary(): SelectionSummary = when {
        phase == Phase.CLOUD -> if (cloud.section == CloudSection.SIMILAR) similarSummary() else cloud.summary()
        tool != null -> toolSummary()
        resultsTab == ResultsTab.SIMILAR -> similarSummary()
        else -> selectionSummary()
    }

    /**
     * Whether Clean up asks first. Moving to Trash is undoable, so Pro skips the question; free users
     * see it because it uses their allowance. Deleting for good and removing every copy always ask.
     * In photos & videos mode Android shows its own confirmation.
     */
    fun cleanNeedsConfirm(summary: SelectionSummary): Boolean = when {
        summary.fullyRemovedGroups > 0 || syncedIn(summary) > 0 -> true
        cleansCloud -> !cloud.section.keepsOne || !isPro
        access == StorageAccess.MEDIA -> false
        cleanMode == CleanMode.DELETE -> true
        else -> !isPro
    }

    /**
     * Whether "Clean what fits free" asks once more. For duplicates the tap itself is the go-ahead for a
     * clean that can be undone, so only deleting for good and removing every copy ask. The lists always
     * ask, as their own Clean up does: those files are often the only copy.
     */
    fun freeCleanNeedsConfirm(summary: SelectionSummary): Boolean =
        tool != null || summary.fullyRemovedGroups > 0 || syncedIn(summary) > 0 ||
            (phase == Phase.CLOUD && !cloud.section.keepsOne) ||
            (!cleansCloud && access != StorageAccess.MEDIA && cleanMode == CleanMode.DELETE)

    /** Files to clean in the cloud that a computer may lose as well. */
    fun syncedIn(summary: SelectionSummary): Int = if (cleansCloud) summary.files.count { it.path in cloud.synced } else 0

    /** Clean up moves files to a cloud provider's trash, not the phone's. */
    val cleansCloud: Boolean get() = phase == Phase.CLOUD && cloud.section != CloudSection.PHONE

    /** Cleaning similar photos is a Pro feature (finding and previewing them stays free). */
    val similarLocked: Boolean get() = cleanType == CleanType.SIMILAR && !isPro

    /** True when [bytes] can be cleaned without paying. */
    fun fits(bytes: Long): Boolean =
        isPro || (!similarLocked && bytes <= freeRemaining)

    fun choiceFor(group: DuplicateGroup): SmartChoice? =
        group.files.firstNotNullOfOrNull { smart[it.path] }

    /** Groups where Smart wasn't sure and the user hasn't looked yet. Heavy: wrap in remember(). */
    val reviewGroups: List<DuplicateGroup>
        get() = if (keepRule != KeepRule.SMART) emptyList() else scopedGroups.filter { g ->
            !g.unknownType && choiceFor(g)?.confident == false && g.files.none { it.path in reviewed }
        }

    /** Groups in display order: ones needing review first (or only those, if the filter is on). */
    val visibleGroups: List<DuplicateGroup>
        get() {
            val base = scopedGroups
            val review = reviewGroups
            if (review.isEmpty()) return base
            if (reviewOnly) return review
            val inReview = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<DuplicateGroup, Boolean>())
            inReview.addAll(review)
            return review + base.filter { it !in inReview }
        }
}

/** The group after some photos were cleaned; if the best one went, the next best takes over. */
fun SimilarGroup.without(gone: Set<String>): SimilarGroup {
    if (photos.none { it.file.path in gone }) return this
    val left: List<SimilarPhoto> = photos.filter { it.file.path !in gone }
    val bestSurvived = left.isNotEmpty() && left.first().file.path == bestPath
    return SimilarGroup(left, if (bestSurvived) reason else "Best remaining photo", kind)
}

/** Folders ranked by how much duplicate data they contain. */
fun folderStats(groups: List<DuplicateGroup>): List<FolderStat> =
    groups.flatMap { it.files }
        .groupBy { it.folder }
        .map { (folder, files) -> FolderStat(folder, files.size, files.sumOf { it.size }) }
        .sortedByDescending { it.bytes }

class MainViewModel internal constructor(
    private val app: Application,
    store: StoreClient,
    private val mediaIndex: MediaIndex = AndroidMediaIndex(app),
    cloudProviders: List<CloudProvider> = CloudProviders.all(app)
) : AndroidViewModel(app) {

    constructor(app: Application) : this(app, PlayStoreClient(app))

    private val hashCache = FileHashCache(app)
    private val scanner = DuplicateScanner(hashCache)
    private val similarScanner = SimilarPhotoScanner(app)
    private val entitlements = Entitlements(app)
    private val billing = BillingManager(store, entitlements)
    private val ads = AdManager(app)

    /** Called once the consent flow says ads may be requested. */
    fun startAds() {
        ads.init()
        _state.update { it.copy(adsAllowed = true) }
    }
    private val prefs = Prefs(app)

    private val _state = MutableStateFlow(
        UiState(
            scanKinds = prefs.scanKinds,
            tickRules = prefs.tickRules,
            cloud = CloudState(rules = prefs.tickRules),
            minSizeBytes = prefs.minSizeBytes,
            themeMode = prefs.themeMode,
            dynamicColor = prefs.dynamicColor,
            cleanMode = prefs.cleanMode,
            lifetimeFreedBytes = prefs.lifetimeFreedBytes,
            lifetimeFiles = prefs.lifetimeFiles,
            isPro = entitlements.isProCached && !entitlements.testForceFree,
            testFree = entitlements.testForceFree,
            freeRemaining = entitlements.freeRemaining(),
            freeTotal = entitlements.freeTotal(),
            adsLeftToday = entitlements.adsLeftToday(),
            shareUsage = prefs.shareUsage,
            weeklyCheck = prefs.weeklyCheck,
            lowStorageAlert = prefs.lowStorageAlert,
            storage = StorageInfo.read()
        )
    )
    val state: StateFlow<UiState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<UiEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<UiEvent> = _events

    /** A media-only clean waiting for the user's answer in the system dialog. */
    private class PendingSystemClean(
        val paths: List<String>,
        val sizeByPath: Map<String, Long>,
        val mode: CleanMode,
        val tabName: String,
        val startedAt: Long,
        val countsAgainstAllowance: Boolean,
        val skipped: Int
    )
    private var pendingSystemClean: PendingSystemClean? = null

    val cloud = CloudController(
        app, cloudProviders, viewModelScope,
        state = { _state.value.cloud },
        update = { change -> _state.update { it.copy(cloud = change(it.cloud)) } },
        askUser = { screen -> _events.tryEmit(UiEvent.CloudConsent(screen.intentSender)) },
        onRefused = { info ->
            leaveResults()
            toast("Cloneout needs your OK to look for copies in ${info.name}")
        },
        onForget = { id ->
            if (_state.value.cloud.open?.id == id) {
                // It saves how far it got when it stops: wait, then forget that too.
                val running = similarJob
                resetSimilar()
                running?.join()
            }
            withContext(Dispatchers.IO) { similarScanner.forget("cloud:$id:") }
        },
        similarGroups = { _state.value.similarGroups.map { it.files } }
    )

    private val newInstall: Boolean by lazy {
        try {
            app.packageManager.getPackageInfo(app.packageName, 0).let { it.firstInstallTime == it.lastUpdateTime }
        } catch (e: Exception) {
            false
        }
    }

    private var scanJob: Job? = null
    private var similarJob: Job? = null
    private var regroupJob: Job? = null
    private var scanStartedAt = 0L
    /** Android's index has answered since access last changed, so an empty list is simply empty. */
    private var indexSettled = false
    /** True while a clean is running, so a double tap can't start a second one against the same allowance. */
    private var cleaning = false
    /** The running clean is "what fits free" out of a bigger selection. */
    private var cleaningFreePortion = false

    /** Photos the Similar tab would compare, newest first. Exact copies of each other count once. */
    private var similarCandidates: List<MediaFile> = emptyList()
    private var listJob: Job? = null
    private var sideJob: Job? = null

    /** Signatures of this scan's photos, kept so an undo doesn't rescan. */
    private var similarSigs: List<SimilarCandidate> = emptyList()
    /** Files cleaned during this results session (a still-running similar scan must not resurrect them). */
    private val gonePaths = HashSet<String>()

    init {
        Telemetry.setUserProperty("weekly_check", if (prefs.weeklyCheck) "on" else "off")
        Telemetry.setUserProperty("cleans", cleansBucket(prefs.cleanCount))
        // Someone new, who hasn't given access yet. Updaters and everyone who has seen it go straight to Home.
        val welcome = !prefs.welcomeSeen && newInstall && StorageAccessCheck.current(app) == StorageAccess.NONE
        _state.update { it.copy(welcome = welcome, cloud = CloudState(cards = cloud.cards(), rules = it.tickRules)) }
        if (welcome) Telemetry.screen("welcome")
        refreshTrash()
        billing.connect()

        viewModelScope.launch {
            billing.isPro.collect { pro ->
                Telemetry.setPlan(pro)
                _state.update {
                    val shown = pro && !it.testFree
                    it.copy(
                        isPro = shown, showPaywall = it.showPaywall && !shown,
                        message = if (shown) it.message ?: it.paywallNotice else it.message,
                        paywallNotice = if (shown) null else it.paywallNotice
                    )
                }
            }
        }
        viewModelScope.launch { billing.price.collect { p -> _state.update { it.copy(proPrice = p) } } }
        viewModelScope.launch { billing.storeUnavailable.collect { u -> _state.update { it.copy(storeUnavailable = u) } } }
        viewModelScope.launch { billing.events.collect { m -> toast(m) } }
        viewModelScope.launch { billing.buyWaiting.collect { w -> _state.update { it.copy(buyWaiting = w) } } }
        // However the Pro screen went away, a purchase still waiting for the store must not open later.
        viewModelScope.launch {
            _state.map { it.showPaywall }.distinctUntilChanged().collect { open ->
                if (!open) {
                    billing.cancelPendingBuy()
                    _state.update { if (it.paywallNotice == null) it else it.copy(paywallNotice = null) }
                }
            }
        }
        viewModelScope.launch { ads.rewardReady.collect { r -> _state.update { it.copy(rewardReady = r) } } }
    }

    /** Testing aid: where the allowance numbers come from (shown in Settings only in test mode). */
    fun allowanceDiagnostics(): String = entitlements.diagnostics()

    /** Testing aid (7 taps on the version in Settings): flips between the real plan and a forced Free view. */
    fun toggleTestFree() {
        val on = !entitlements.testForceFree
        entitlements.testForceFree = on
        Telemetry.event("test_mode_toggle", "on" to on)
        _state.update { it.copy(testFree = on, isPro = billing.isPro.value && !on, showPaywall = false) }
        toast(if (on) "Test mode on: showing the Free plan. Tap the version 7 times to turn it off." else "Test mode off.")
    }

    private fun toast(text: String, action: SnackAction? = null) =
        _state.update {
            if (it.showPaywall && action == null) it.copy(paywallNotice = text) else it.copy(message = text, messageAction = action)
        }

    fun showMessage(text: String) = toast(text)

    fun messageShown() = _state.update { it.copy(message = null, messageAction = null) }

    // ---- Navigation ----

    fun setTab(tab: Tab) {
        if (tab != _state.value.tab) {
            Telemetry.screen(when (tab) { Tab.HOME -> "home"; Tab.TRASH -> "trash"; Tab.SETTINGS -> "settings" })
        }
        _state.update { it.copy(tab = tab) }
        if (tab == Tab.TRASH) refreshTrash()
        if (tab == Tab.SETTINGS) {
            // A new day may have started since the screen last looked; also retries a failed ad load.
            refreshAllowance()
            ads.loadRewarded()
        }
    }

    /** One step back: from a clean type to the page with all of them, from there to Home. */
    fun back() {
        val s = _state.value
        if (s.overview || !s.hasOverview) return leaveResults()
        listJob?.cancel()
        _state.update {
            it.keepingList().copy(
                phase = if (it.phase == Phase.CLOUD) Phase.CLOUD else Phase.RESULTS, overview = true,
                resultsTab = ResultsTab.IDENTICAL, typeFilter = null, reviewOnly = false,
                // The cards count everything, so the page opens with everything again.
                largeMinBytes = if (it.place == Place.WHATSAPP) WA_LARGE_FLOOR else FileFinder.LARGE_FLOOR
            )
        }
    }

    /** Back to Home. */
    fun leaveResults() {
        val s = _state.value
        // The list that was just open has the size of the large files; no need to walk the storage again.
        val large = s.toolList(CleanType.LARGE)?.files?.takeIf { s.place == Place.DEVICE && s.phase != Phase.CLOUD }
        if (large != null) {
            largeCountedAt = SystemClock.elapsedRealtime()
            _state.update { it.copy(homeCounts = it.homeCounts?.copy(largeBytes = large.sumOf { f -> f.size })) }
        } else if (gonePaths.isNotEmpty() && s.phase != Phase.CLOUD) largeCountedAt = 0L
        cloud.stop()
        closePlace()
        _state.update { it.copy(phase = Phase.IDLE, cloud = it.cloud.closed()) }
        // Something may have been cleaned: count again.
        refreshHome(force = true)
    }

    /** Stops what is running and forgets everything about the open storage, before leaving it or opening another. */
    private fun closePlace() {
        scanJob?.cancel()
        listJob?.cancel()
        sideJob?.cancel()
        homeJob?.cancel()
        resetSimilar()
        _state.update {
            it.copy(
                groups = emptyList(), selected = emptySet(), exactScanned = false, placeFiles = 0, overview = false, fileOrder = null,
                smart = emptyMap(), reviewed = emptySet(), reviewOnly = false, typeFilter = null,
                tool = null, toolRunning = false, toolFiles = emptyList(), toolSelected = emptySet(), toolLists = emptyMap(),
                toolKind = null, waCategory = null, toolDupes = emptySet(), showPaywall = false,
                confirmFreeClean = false, freeCleanLeftovers = false
            )
        }
    }

    private fun resetSimilar() {
        similarJob?.cancel()
        regroupJob?.cancel()
        similarSigs = emptyList()
        similarCandidates = emptyList()
        gonePaths.clear()
        _state.update {
            it.copy(
                resultsTab = ResultsTab.IDENTICAL, similarScanned = false, similarRunning = false, similarPhotos = 0,
                similarProgress = 0f, similarGroups = emptyList(), similarSelected = emptySet(),
                similarTouched = emptySet(), similarGuarded = emptySet()
            )
        }
    }

    /** Tests only: show results for [groups] (and [similar]) as if a scan had just found them. */
    @androidx.annotation.VisibleForTesting
    internal fun showResultsForTest(groups: List<DuplicateGroup>, similar: List<SimilarGroup> = emptyList()) {
        val smart = SmartKeeper.decideAll(groups)
        _state.update {
            it.copy(
                tab = Tab.HOME,
                phase = Phase.RESULTS,
                exactScanned = true,
                groups = groups,
                keepRule = KeepRule.SMART,
                keepFolder = null,
                smart = smart,
                selected = selectionFor(groups, KeepRule.SMART, null, smart),
                similarScanned = similar.isNotEmpty(),
                similarRunning = false,
                similarGroups = similar,
                similarSelected = similar.flatMap { g -> g.photos.drop(1).map { p -> p.file.path } }.toSet()
            )
        }
    }

    /** Opens one clean type of the open storage. What it shows is looked for now if it isn't known yet. */
    fun showType(type: CleanType) {
        val s = _state.value
        if (s.phase == Phase.CLOUD) return showCloud(CloudSection.entries.first { it.type == type })
        val list = type.tool
        if (list != null) {
            if (s.overview || type != s.cleanType) showList(list)
            return
        }
        listJob?.cancel()
        _state.update { it.keepingList().copy(phase = Phase.RESULTS, overview = false) }
        setResultsTab(if (type == CleanType.SIMILAR) ResultsTab.SIMILAR else ResultsTab.IDENTICAL)
    }

    /** The list on screen steps back, with what is ticked in it. */
    private fun UiState.keepingList(): UiState = copy(
        toolLists = if (tool == null || toolRunning) toolLists else toolLists + (tool to ToolList(toolFiles, toolSelected)),
        tool = null, toolRunning = false, toolFiles = emptyList(), toolSelected = emptySet(), toolKind = null, waCategory = null,
        fileOrder = null, freeCleanLeftovers = false
    )

    fun setResultsTab(tab: ResultsTab) {
        val s = _state.value
        if (tab != s.resultsTab) {
            Telemetry.event("results_tab_view", "tab" to tab.name.lowercase(), "plan" to plan())
            if (tab == ResultsTab.SIMILAR && !s.isPro && s.similarGroups.size > FREE_SIMILAR_GROUPS) {
                Telemetry.event(
                    "similar_teaser_view",
                    "groups" to s.similarGroups.size,
                    "locked_groups" to (s.similarGroups.size - FREE_SIMILAR_GROUPS)
                )
            }
        }
        _state.update { it.copy(resultsTab = tab) }
        if (tab == ResultsTab.SIMILAR) startSimilar()
    }

    /** One clean type of the open cloud account. */
    private fun showCloud(section: CloudSection) {
        cloud.setSection(section)
        _state.update { it.copy(overview = false, fileOrder = null, freeCleanLeftovers = false) }
        if (section != CloudSection.SIMILAR || _state.value.similarScanned) return
        similarCandidates = cloud.photosToCompare()
        _state.update { it.copy(similarPhotos = similarCandidates.size, similarGuarded = it.cloud.shared) }
        startSimilar()
    }

    /** Looks through the open cloud account again. */
    fun rescanCloud() {
        resetSimilar()
        _state.update { it.copy(overview = true) }
        cloud.retry()
    }

    private fun plan(): String = if (_state.value.isPro) "pro" else "free"

    // ---- Welcome and cloud storage ----

    /** The welcome story is done, whichever way they went on, and from which slide. */
    fun leaveWelcome(choice: String, slide: String) {
        if (!_state.value.welcome) return
        prefs.welcomeSeen = true
        Telemetry.event("welcome_choice", "choice" to choice, "slide" to slide)
        _state.update { it.copy(welcome = false) }
    }

    /** Opens a cloud provider: connects if needed, then scans it. */
    fun openCloud(id: String) {
        refreshAllowance()
        closePlace()
        _state.update { it.copy(tab = Tab.HOME, phase = Phase.CLOUD, overview = true, message = null, messageAction = null) }
        logFirstScan(id)
        cloud.open(id)
    }

    /** Compares the phone with the open cloud account. Needs access to the phone's files. */
    fun checkPhoneAgainstCloud() {
        val s = _state.value
        if (s.phase != Phase.CLOUD || s.access == StorageAccess.NONE) return
        cloud.checkPhone {
            val floor = com.dpjha.cloneout.cloud.CloudMatcher.PHONE_FLOOR
            // With full access the same index also has documents and downloads.
            MediaLister.list(app, floor, includeAndroidMedia = true).map { it.file }
        }
    }

    fun disconnectCloud(id: String) {
        val name = _state.value.cloud.cards.firstOrNull { it.info.id == id }?.info?.name ?: return
        cloud.disconnect(id) { ok ->
            toast(if (ok) "Disconnected from $name" else "Disconnected here. You can also remove access in your $name account.")
        }
    }

    // ---- Settings ----

    fun toggleKind(kind: FileKind) {
        val next = _state.value.scanKinds.let { if (kind in it) it - kind else it + kind }
        if (next.isEmpty()) return toast("Keep at least one file type")
        Telemetry.event("settings_change", "setting" to "scan_kind", "value" to "${kind.name.lowercase()}:${if (kind in next) "on" else "off"}")
        prefs.scanKinds = next
        _state.update { it.copy(scanKinds = next) }
    }

    fun setTickRules(rules: TickRules) {
        val was = _state.value.tickRules
        if (rules == was) return
        if (rules.screenshotDays != was.screenshotDays) Telemetry.event("settings_change", "setting" to "tick_screenshots", "value" to rules.screenshotDays)
        if (rules.videoDays != was.videoDays) Telemetry.event("settings_change", "setting" to "tick_videos", "value" to rules.videoDays)
        prefs.tickRules = rules
        _state.update { it.withRules(rules) }
    }

    fun setMinSize(bytes: Long) {
        Telemetry.event("settings_change", "setting" to "min_size_kb", "value" to (bytes shr 10))
        prefs.minSizeBytes = bytes
        _state.update { it.copy(minSizeBytes = bytes) }
    }

    fun setThemeMode(mode: ThemeMode) {
        Telemetry.event("settings_change", "setting" to "theme", "value" to mode.name.lowercase())
        prefs.themeMode = mode
        _state.update { it.copy(themeMode = mode) }
    }

    fun setDynamicColor(on: Boolean) {
        Telemetry.event("settings_change", "setting" to "dynamic_color", "value" to on)
        prefs.dynamicColor = on
        _state.update { it.copy(dynamicColor = on) }
    }

    fun setCleanMode(mode: CleanMode) {
        Telemetry.event("settings_change", "setting" to "clean_mode", "value" to mode.name.lowercase())
        prefs.cleanMode = mode
        _state.update { it.copy(cleanMode = mode) }
    }

    /** Turns analytics and crash reports on or off. The change is logged first, while still allowed. */
    fun setShareUsage(on: Boolean) {
        Telemetry.event("settings_change", "setting" to "share_usage", "value" to on)
        prefs.shareUsage = on
        Telemetry.setShareUsage(on)
        _state.update { it.copy(shareUsage = on) }
    }

    // ---- Storage access ----

    /** Called by the Activity on every resume: access can change in system Settings at any time. */
    fun setAccess(access: StorageAccess, onlyChosen: Boolean = false) {
        Telemetry.setUserProperty("access", if (onlyChosen) "chosen" else access.name.lowercase())
        val before = _state.value
        if (access == before.access && onlyChosen == before.onlyChosen) return
        _state.update { it.copy(access = access, onlyChosen = onlyChosen) }
        largeCountedAt = 0L
        indexSettled = false
        if (access == StorageAccess.FULL) {
            // The allowance marker and our Trash folder are readable now.
            refreshAllowance()
            refreshTrash()
        }
        refreshHome(force = true)
    }

    // ---- Weekly check and prompts ----

    fun setWeeklyCheck(on: Boolean) {
        Telemetry.event("settings_change", "setting" to "weekly_check", "value" to on)
        prefs.weeklyCheck = on
        Telemetry.setUserProperty("weekly_check", if (on) "on" else "off")
        WeeklyCheck.sync(app, on)
        _state.update { it.copy(weeklyCheck = on) }
        // Turning it on is pointless if notifications are blocked: ask (Android 13+).
        if (on && Build.VERSION.SDK_INT >= 33 && !NotificationManagerCompat.from(app).areNotificationsEnabled()) {
            _events.tryEmit(UiEvent.AskNotifications)
        }
    }

    fun setLowStorageAlert(on: Boolean) {
        Telemetry.event("settings_change", "setting" to "low_storage_alert", "value" to on)
        prefs.lowStorageAlert = on
        StorageWatch.sync(app, on)
        _state.update { it.copy(lowStorageAlert = on) }
        if (on && Build.VERSION.SDK_INT >= 33 && !NotificationManagerCompat.from(app).areNotificationsEnabled()) {
            _events.tryEmit(UiEvent.AskNotifications)
        }
    }

    // ---- Home ----

    private var homeJob: Job? = null
    private var homeCountedAt = 0L
    private var largeCountedAt = 0L

    /**
     * Free space, and the sizes of WhatsApp, screenshots and large files. Counted with the same code the
     * screens use, so the numbers match what opens. Skipped while a scan or a list is open.
     */
    fun refreshHome(force: Boolean = false) {
        val storage = StorageInfo.read()
        _state.update { it.copy(storage = storage) }
        StorageWidget.updateAll(app)
        val s = _state.value
        if (s.phase == Phase.IDLE) cloud.refreshAccounts()
        if (s.access == StorageAccess.NONE || s.phase != Phase.IDLE) return
        if (homeJob?.isActive == true && !force) return
        // Coming back to the app often (permission screens, the share sheet) shouldn't re-walk WhatsApp.
        if (!force && SystemClock.elapsedRealtime() - homeCountedAt < 60_000 && s.homeCounts != null) return
        homeJob?.cancel()
        homeJob = viewModelScope.launch {
            try {
                val media = s.access == StorageAccess.MEDIA
                val wa = if (media) FileFinder.findWhatsAppMedia(app) else FileFinder.findWhatsApp()
                val shots = FileFinder.findScreenshots(app)
                homeCountedAt = SystemClock.elapsedRealtime()
                _state.update {
                    it.copy(
                        homeCounts = HomeCounts(
                            wa.sumOf { f -> f.size }, wa.size, shots.sumOf { f -> f.size }, shots.size, it.homeCounts?.largeBytes
                        )
                    )
                }
                // With full access this looks into every folder, as the list does: not each time Home comes to the front.
                if (largeCountedAt == 0L || SystemClock.elapsedRealtime() - largeCountedAt > LARGE_AGAIN_MS || _state.value.homeCounts?.largeBytes == null) {
                    val large = if (media) FileFinder.findLargeMedia(app) else FileFinder.findLarge()
                    largeCountedAt = SystemClock.elapsedRealtime()
                    _state.update { it.copy(homeCounts = it.homeCounts?.copy(largeBytes = large.sumOf { f -> f.size })) }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Telemetry.error("home_counts", e)
                // No sizes rather than a spinner that never stops.
                _state.update { if (it.homeCounts == null) it.copy(homeCounts = HomeCounts(0, 0, 0, 0)) else it }
            }
        }
    }


    /**
     * After a clean that freed something: first time, offer the weekly heads-up (Android 13+ needs
     * permission); after a big clean, ask Google Play for the rating card (Play limits how often it shows).
     */
    private fun afterCleanPrompts(bytes: Long) {
        val needsPermission = Build.VERSION.SDK_INT >= 33 &&
            !NotificationManagerCompat.from(app).areNotificationsEnabled()
        if (needsPermission && (prefs.weeklyCheck || prefs.lowStorageAlert) && !prefs.notificationsAsked) {
            // The weekly check and the low-storage alert are on by default (Settings turns them off).
            // Android 13+ only lets them show once the user allows notifications: ask once, straight
            // with Android's own prompt, after the first clean.
            prefs.notificationsAsked = true
            Telemetry.event("notif_prompt_view", "kind" to "system")
            _events.tryEmit(UiEvent.AskNotifications)
            return
        }
        val now = System.currentTimeMillis()
        if (bytes >= REVIEW_MIN_BYTES && prefs.reviewAskCount < REVIEW_MAX_ASKS &&
            now - prefs.reviewAskedAt > REVIEW_GAP_MS
        ) {
            prefs.reviewAskedAt = now
            prefs.reviewAskCount = prefs.reviewAskCount + 1
            Telemetry.event("review_prompt", "count" to prefs.reviewAskCount)
            _events.tryEmit(UiEvent.RequestReview)
        }
    }

    // ---- Scanning ----

    /** Re-reads the allowance marker (storage access may have just been granted) and today's ad count. */
    private fun refreshAllowance() {
        entitlements.syncFromMarker()
        val free = entitlements.freeRemaining()
        val total = entitlements.freeTotal()
        val left = entitlements.adsLeftToday()
        _state.update {
            if (it.freeRemaining == free && it.freeTotal == total && it.adsLeftToday == left) it
            else it.copy(freeRemaining = free, freeTotal = total, adsLeftToday = left)
        }
    }

    /** Looks for exact copies on the device, then shows what there is to clean. */
    fun startScan() {
        refreshAllowance()
        val s = _state.value
        closePlace()
        scanStartedAt = SystemClock.elapsedRealtime()
        Telemetry.event(
            "scan_start",
            "kinds" to s.scanKinds.joinToString(",") { it.name.lowercase() },
            "min_size_kb" to (s.minSizeBytes shr 10),
            "plan" to plan()
        )
        _state.update {
            it.copy(
                tab = Tab.HOME, phase = Phase.SCANNING, place = Place.DEVICE, progress = ScanProgress(),
                message = null, messageAction = null, largeMinBytes = FileFinder.LARGE_FLOOR
            )
        }
        logFirstScan("duplicates")
        scanJob = viewModelScope.launch {
            try {
                // Photos & videos mode can't walk folders; MediaStore lists what it may see. Right after access was
                // given it once listed nothing at all, so an empty answer is asked again before it is believed.
                var listed = -1
                var relists = 0
                val lister: (suspend () -> List<MediaFile>)? = if (s.access == StorageAccess.MEDIA) {
                    {
                        var files = mediaIndex.scanFiles(s.minSizeBytes, s.scanKinds)
                        while (files.isEmpty() && relists < RELIST_TRIES) {
                            delay(RELIST_WAIT_MS)
                            relists++
                            files = mediaIndex.scanFiles(s.minSizeBytes, s.scanKinds)
                        }
                        listed = files.size
                        files
                    }
                } else null
                val result = scanner.scan(s.scanKinds, s.minSizeBytes, lister) { p ->
                    _state.update { it.copy(progress = p) }
                }
                val groups = result.groups
                val smart = withContext(Dispatchers.IO) { SmartKeeper.decideAll(groups) }
                Telemetry.event(
                    "scan_complete",
                    "duration_ms" to (SystemClock.elapsedRealtime() - scanStartedAt),
                    "groups" to groups.size,
                    "files" to groups.sumOf { it.files.size },
                    "reclaimable_mb" to (groups.sumOf { it.reclaimable } shr 20),
                    "photos" to result.images.size,
                    "access" to s.access.name.lowercase(),
                    // Photos & videos mode only: files Android listed (-1 = folders were walked), and extra tries it took.
                    "listed" to listed,
                    "relists" to relists
                )
                showExact(groups, smart, result.images, s.minSizeBytes)
                countLists()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Telemetry.error("scan", e)
                _state.update { it.copy(phase = Phase.IDLE) }
                toast("Scan failed: ${e.message}")
            }
        }
    }

    /** The exact copies are found: that is the result. Similar [images] wait until they are asked for. */
    private fun showExact(groups: List<DuplicateGroup>, smart: Map<String, SmartChoice>, images: List<MediaFile>, minBytes: Long) {
        val extraCopies = HashSet<String>()
        for (g in groups) {
            if (g.kind != FileKind.IMAGE) continue
            val keep = g.files.firstNotNullOfOrNull { smart[it.path] }?.keeperPath ?: g.files.first().path
            g.files.forEach { if (it.path != keep) extraCopies += it.path }
        }
        val floor = maxOf(minBytes, SimilarPhotoScanner.MIN_BYTES)
        // Recent photos first: those are the ones people look for, so their groups show first.
        similarCandidates = images.filter { it.path !in extraCopies && it.size >= floor }.sortedByDescending { it.dateModified }
        val picked = selectionFor(groups, KeepRule.SMART, null, smart)
        _state.update {
            it.copy(
                phase = Phase.RESULTS,
                overview = true,
                toolDupes = picked,
                exactScanned = true,
                groups = groups,
                keepRule = KeepRule.SMART,
                keepFolder = null,
                smart = smart,
                reviewed = emptySet(),
                reviewOnly = false,
                selected = picked,
                similarPhotos = similarCandidates.size
            )
        }
    }

    /** After the scan: what the lists of the device have, so their cards say so and they open at once. */
    private fun countLists() {
        sideJob?.cancel()
        sideJob = viewModelScope.launch {
            for (tool in listOf(Tool.SCREENSHOTS, Tool.LARGE)) {
                try {
                    val files = findFiles(tool)
                    _state.update {
                        // They may have opened it meanwhile.
                        if (it.place != Place.DEVICE || it.toolList(tool.type) != null || it.tool == tool) it
                        else it.copy(toolLists = it.toolLists + (tool to it.tickedList(tool.type, files.filter { f -> f.path !in gonePaths })))
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // No number then; opening the tab looks again and says so if it fails.
                    Telemetry.error("count_lists", e)
                }
            }
        }
    }

    /**
     * The first scan of a new install (duplicates or any list), once: together with Firebase's first_open
     * this gives the share of new users who ever start one, whatever they opened first.
     */
    private fun logFirstScan(what: String) {
        if (prefs.firstScanLogged) return
        prefs.firstScanLogged = true
        // People who updated from an older version had their first scan long ago.
        if (!newInstall) return
        Telemetry.event("first_scan", "what" to what, "access" to _state.value.access.name.lowercase())
    }

    fun cancelScan() {
        Telemetry.event("scan_cancel", "elapsed_ms" to (SystemClock.elapsedRealtime() - scanStartedAt))
        closePlace()
        _state.update { it.copy(phase = Phase.IDLE) }
    }

    // ---- Large files / WhatsApp media ----

    /** Opens what Home offers besides the duplicate scan: WhatsApp, or a list of the device. */
    fun openTool(tool: Tool) {
        refreshAllowance()
        closePlace()
        Telemetry.event("tool_open", "tool" to tool.name.lowercase(), "plan" to plan())
        _state.update { it.copy(tab = Tab.HOME, message = null, messageAction = null) }
        logFirstScan(tool.name.lowercase())
        if (tool == Tool.WHATSAPP) openWhatsApp() else {
            _state.update { it.copy(place = Place.DEVICE, largeMinBytes = FileFinder.LARGE_FLOOR) }
            showList(tool)
        }
    }

    /** Shows a list of the open storage, looking for its files if that hasn't happened yet. What is likely junk starts ticked (see [junk]). */
    private fun showList(tool: Tool) {
        listJob?.cancel()
        _state.update { before ->
            val s = before.keepingList()
            val known = s.toolLists[tool]
            s.copy(
                phase = Phase.TOOL, overview = false, tool = tool, toolRunning = known == null, toolScanned = 0,
                toolFiles = known?.files.orEmpty(), toolSelected = known?.selected.orEmpty(), toolLists = s.toolLists - tool
            )
        }
        if (!_state.value.toolRunning) return
        val startedAt = SystemClock.elapsedRealtime()
        listJob = viewModelScope.launch {
            try {
                val files = findFiles(tool) { n -> _state.update { st -> st.copy(toolScanned = n) } }
                logList(tool, files, startedAt)
                _state.update {
                    val list = it.tickedList(tool.type, files.filter { f -> f.path !in gonePaths })
                    it.copy(toolFiles = list.files, toolSelected = list.selected, toolRunning = false)
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Telemetry.error("tool_scan", e)
                _state.update { it.copy(toolRunning = false) }
                toast("Couldn't finish looking through your files")
            }
        }
    }

    private fun logList(tool: Tool, files: List<MediaFile>, startedAt: Long, dupes: Int = 0) = Telemetry.event(
        "tool_scan_complete",
        "tool" to tool.name.lowercase(),
        "files" to files.size,
        "total_mb" to (files.sumOf { it.size } shr 20),
        "dupes" to dupes,
        "duration_ms" to (SystemClock.elapsedRealtime() - startedAt)
    )

    private suspend fun findFiles(tool: Tool, onProgress: (Int) -> Unit = {}): List<MediaFile> = when {
        tool == Tool.SCREENSHOTS || _state.value.access == StorageAccess.MEDIA -> listTool(tool)
        tool == Tool.LARGE -> FileFinder.findLarge(onProgress = onProgress)
        else -> FileFinder.findWhatsApp(onProgress = onProgress)
    }

    /**
     * WhatsApp's media, as a storage of its own. It keeps a separate copy each time the same photo or video arrives
     * in another chat; those extra copies are byte-identical (full SHA-256), so they start selected.
     */
    private fun openWhatsApp() {
        scanStartedAt = SystemClock.elapsedRealtime()
        _state.update {
            it.copy(
                phase = Phase.SCANNING, place = Place.WHATSAPP, progress = ScanProgress("Looking through WhatsApp…"),
                largeMinBytes = WA_LARGE_FLOOR
            )
        }
        scanJob = viewModelScope.launch {
            try {
                val files = findFiles(Tool.WHATSAPP)
                if (files.size > 1) _state.update { it.copy(progress = ScanProgress("Finding extra copies…")) }
                val (groups, smart) = withContext(Dispatchers.IO) {
                    val known = runCatching { hashCache.loadAll() }.getOrDefault(HashMap())
                    val found = if (files.size > 1) scanner.findDuplicates(files, known, verify = true) else emptyList()
                    found to SmartKeeper.decideAll(found)
                }
                val dupes = selectionFor(groups, KeepRule.SMART, null, smart)
                logList(Tool.WHATSAPP, files, scanStartedAt, dupes.size)
                _state.update { before ->
                    val it = before.copy(groups = groups, selected = dupes)
                    it.copy(
                        placeFiles = files.size,
                        toolDupes = dupes,
                        toolLists = mapOf(
                            Tool.LARGE to it.tickedList(CleanType.LARGE, files.filter { f -> f.size >= WA_LARGE_FLOOR }),
                            Tool.WHATSAPP to it.tickedList(CleanType.OLD_SENT, files.filter { f -> isOldOrSent(f) })
                        )
                    )
                }
                showExact(groups, smart, files.filter { it.kind == FileKind.IMAGE }, 0)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Telemetry.error("tool_scan", e)
                _state.update { it.copy(phase = Phase.IDLE) }
                toast("Couldn't finish looking through your files")
            }
        }
    }

    /**
     * A list read from Android's index. Many are rightly empty (no WhatsApp, no large files), so it only waits
     * when the index shows no photo or video at all, and only once after access changed.
     */
    private suspend fun listTool(tool: Tool): List<MediaFile> {
        var files = mediaIndex.toolFiles(tool)
        var tries = 0
        while (files.isEmpty() && !indexSettled) {
            if (!mediaIndex.isEmpty() || tries++ == RELIST_TRIES) indexSettled = true else delay(RELIST_WAIT_MS)
            files = mediaIndex.toolFiles(tool)
        }
        return files
    }

    fun toggleTool(file: MediaFile) = _state.update {
        it.copy(toolSelected = if (file.path in it.toolSelected) it.toolSelected - file.path else it.toolSelected + file.path)
    }

    /** Ticks every file currently shown, or clears them when they are all ticked already. */
    fun toggleSelectAllTool() = _state.update { s ->
        val paths = s.toolShown.map { it.path }
        val allOn = paths.isNotEmpty() && paths.all { it in s.toolSelected }
        s.copy(toolSelected = if (allOn) s.toolSelected - paths.toSet() else s.toolSelected + paths)
    }

    /** Selects the shown files a quick pick matches, or unselects them when they all are already. */
    fun toggleQuickPick(pick: QuickPick) = _state.update { s ->
        val paths = s.quickPickFiles(pick, s.toolShown).map { it.path }
        if (paths.isEmpty()) return@update s
        val allOn = paths.all { it in s.toolSelected }
        Telemetry.event("quick_pick", "pick" to pick.name.lowercase(), "on" to !allOn, "tool" to (s.tool?.name?.lowercase() ?: ""))
        s.copy(toolSelected = if (allOn) s.toolSelected - paths.toSet() else s.toolSelected + paths)
    }

    fun setOrder(order: FileOrder) {
        Telemetry.event("list_order", "order" to order.name.lowercase())
        _state.update { it.copy(fileOrder = order) }
    }

    fun setLargeMin(bytes: Long) = _state.update { it.copy(largeMinBytes = bytes) }

    fun setToolKind(kind: FileKind?) = _state.update { it.copy(toolKind = kind) }

    fun setWaCategory(category: WaCategory?) = _state.update { it.copy(waCategory = category) }

    // ---- Similar photos ----

    /**
     * Compares the photos of the open storage, once, when Similar photos is opened. What is found so far shows
     * while it goes on, also when they go back meanwhile.
     */
    private fun startSimilar() {
        val s = _state.value
        if (s.similarScanned || (s.phase != Phase.CLOUD && !s.exactScanned)) return
        val cloudId = s.cloud.open?.id?.takeIf { s.phase == Phase.CLOUD }
        val candidates = similarCandidates
        val startedAt = SystemClock.elapsedRealtime()
        _state.update { it.copy(similarScanned = true, similarRunning = true, similarProgress = 0f) }
        similarJob = viewModelScope.launch {
            var soFar: () -> List<SimilarCandidate> = { emptyList() }
            val early = launch {
                var wait = SIMILAR_FIRST_LOOK_MS
                var seen = 0
                while (true) {
                    delay(wait)
                    val sigs = soFar().filter { it.file.path !in gonePaths }
                    if (sigs.size == seen) continue
                    seen = sigs.size
                    val from = SystemClock.elapsedRealtime()
                    val found = similarScanner.group(sigs)
                    if (found.isNotEmpty()) _state.update { it.withSimilar(found.withoutGone()) }
                    // Grouping takes longer the more there is: never spend more than a fifth of the time on it.
                    wait = maxOf(SIMILAR_LOOK_MS, 4 * (SystemClock.elapsedRealtime() - from))
                }
            }
            try {
                val sigs = similarScanner.signatures(
                    candidates,
                    wholeLibrary = cloudId == null && s.place == Place.DEVICE && !s.onlyChosen,
                    read = if (cloudId == null) null else cloud::signature
                ) { done, total, found ->
                    soFar = found
                    _state.update { it.copy(similarProgress = if (total == 0) 1f else done.toFloat() / total) }
                }
                early.cancelAndJoin()
                similarSigs = sigs
                val found = similarScanner.group(liveSigs())
                // Nothing read from a cloud account goes into analytics, not even counts.
                Telemetry.event(
                    "similar_complete",
                    "duration_ms" to (SystemClock.elapsedRealtime() - startedAt),
                    "photos" to candidates.size.takeIf { cloudId == null },
                    "groups" to found.size.takeIf { cloudId == null },
                    "place" to (cloudId ?: s.place.name.lowercase())
                )
                _state.update { it.withSimilar(found.withoutGone()).copy(similarRunning = false, similarProgress = 1f) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                early.cancel()
                // What was found stays; opening the tab again goes on from here.
                _state.update { it.copy(similarRunning = false, similarScanned = false) }
                val info = _state.value.cloud.open?.takeIf { cloudId != null }
                if (info != null) {
                    cloud.logProblem("cloud_similar", e)
                    toast(CloudController.explain(info, e))
                } else {
                    Telemetry.error("similar", e)
                    toast("Couldn't finish looking for similar photos")
                }
            }
        }
    }

    /** Files cleaned while the groups were being made. */
    private fun List<SimilarGroup>.withoutGone(): List<SimilarGroup> =
        if (gonePaths.isEmpty()) this else map { it.without(gonePaths) }.filter { it.photos.size >= 2 }

    /** Signatures minus anything already cleaned in this session. */
    private fun liveSigs(): List<SimilarCandidate> =
        if (gonePaths.isEmpty()) similarSigs else similarSigs.filter { it.file.path !in gonePaths }

    private fun UiState.touchedSimilar(paths: Collection<String>) = copy(similarTouched = similarTouched + paths)

    fun toggleSimilar(file: MediaFile) = _state.update { s ->
        val group = s.similarGroups.firstOrNull { g -> g.photos.any { it.file.path == file.path } }
        s.copy(similarSelected = if (file.path in s.similarSelected) s.similarSelected - file.path else s.similarSelected + file.path)
            .touchedSimilar(group?.files?.map { it.path } ?: listOf(file.path))
    }

    fun keepAllSimilar(group: SimilarGroup) = _state.update { s ->
        val paths = group.files.map { f -> f.path }.toSet()
        s.copy(similarSelected = s.similarSelected - paths).touchedSimilar(paths)
    }

    /** "Keep the best, clean the rest" for one group. Asked for, so that is all the rest. */
    fun resetSimilarGroup(group: SimilarGroup) = _state.update { s ->
        val paths = group.files.map { f -> f.path }.toSet()
        s.copy(similarSelected = (s.similarSelected - paths) + paths.filter { it != group.bestPath && it !in s.similarGuarded }).touchedSimilar(paths)
    }

    // ---- Choosing what to clean ----

    fun applyRule(rule: KeepRule, folder: String? = null) {
        _state.update { s ->
            s.copy(
                keepRule = rule,
                keepFolder = if (rule == KeepRule.IN_FOLDER) folder else null,
                selected = selectionFor(s.groups, rule, folder, s.smart)
            )
        }
    }

    fun setTypeFilter(kind: FileKind?) = _state.update { it.copy(typeFilter = kind, reviewOnly = false) }

    /** Tick or untick one file. Selecting every copy of a group is allowed (the confirm dialog warns). */
    fun toggle(file: MediaFile) {
        _state.update { s ->
            val group = s.groups.firstOrNull { g -> g.files.any { it.path == file.path } }
                ?: return@update s
            val reviewed = s.reviewed + group.files.map { it.path }
            val selected = if (file.path in s.selected) s.selected - file.path else s.selected + file.path
            s.copy(selected = selected, reviewed = reviewed)
        }
    }

    /** Keep every copy in this group (nothing from it will be cleaned). */
    fun keepAll(group: DuplicateGroup) = _state.update { s ->
        val paths = group.files.map { it.path }
        s.copy(selected = s.selected - paths.toSet(), reviewed = s.reviewed + paths)
    }

    /** Clean every copy in this group. */
    fun removeAll(group: DuplicateGroup) = _state.update { s ->
        val paths = group.files.map { it.path }
        s.copy(selected = s.selected + paths, reviewed = s.reviewed + paths)
    }

    /** Back to the automatic pick for this group. */
    fun resetGroup(group: DuplicateGroup) = _state.update { s ->
        val keep = keeper(group, s.keepRule, s.keepFolder, s.smart)
        val paths = group.files.map { it.path }
        val others = group.files.filter { it.path != keep.path }.map { it.path }
        s.copy(selected = (s.selected - paths.toSet()) + others)
    }

    /** "Looks good": the user accepts Smart's pick for this group. */
    fun markReviewed(group: DuplicateGroup) =
        _state.update { it.copy(reviewed = it.reviewed + group.files.map { f -> f.path }) }

    /** What the keep rule picks among the groups shown. */
    fun picks(s: UiState): Set<String> = selectionFor(s.scopedGroups, s.keepRule, s.keepFolder, s.smart)

    /** One tap for all groups shown: the rule's picks, or nothing. */
    fun toggleAllPicks() = _state.update { s ->
        val shown = s.scopedGroups.flatMapTo(HashSet()) { g -> g.files.map { it.path } }
        s.copy(selected = (s.selected - shown) + allOrNone(s.selected.intersect(shown), picks(s)))
    }

    fun toggleAllSimilar() = _state.update { s ->
        s.copy(similarSelected = allOrNone(s.similarSelected, s.similarPicks()))
            .touchedSimilar(s.similarGroups.flatMap { g -> g.files.map { it.path } })
    }

    fun toggleReviewOnly() = _state.update { it.copy(reviewOnly = !it.reviewOnly) }

    // ---- Cleaning ----

    /** Cleans the current selection (to Trash or permanently, per settings), or shows the paywall if over the allowance. */
    fun cleanSelected() {
        if (cleaning) return
        refreshAllowance()
        clean(_state.value.activeSummary(), freePortion = false)
    }

    private fun clean(summary: SelectionSummary, freePortion: Boolean, checked: Boolean = false) {
        if (cleaning || summary.count == 0) return
        val s = _state.value
        if (s.phase == Phase.CLOUD && !s.cloud.canClean) return
        if (s.cleanType == CleanType.SIMILAR && s.similarRunning) return
        if (!s.fits(summary.bytes)) {
            openPaywall()
            return
        }
        if (s.cleansCloud) {
            cleanCloud(summary, freePortion)
            return
        }
        if (s.phase == Phase.CLOUD && !checked) {
            cleanPhoneCopies(summary, freePortion)
            return
        }
        val paths = summary.files.map { it.path }
        val sizeByPath = summary.files.associate { it.path to it.size }
        val mode = s.cleanMode
        val tabName = (if (s.phase == Phase.CLOUD) "cloud_phone" else s.tool?.name ?: s.resultsTab.name).lowercase()
        val startedAt = SystemClock.elapsedRealtime()
        Telemetry.event(
            "clean_start",
            "mode" to mode.name.lowercase(), "tab" to tabName,
            "files" to summary.count, "mb" to (summary.bytes shr 20), "plan" to plan(),
            "free_portion" to freePortion
        )

        cleaningFreePortion = freePortion
        val countsAgainstAllowance = !s.isPro
        cleaning = true
        if (s.access == StorageAccess.MEDIA && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            startSystemClean(paths, sizeByPath, mode, tabName, startedAt, countsAgainstAllowance)
            return
        }
        viewModelScope.launch {
            try {
                // NonCancellable: once files start moving, the usage MUST be recorded even if the screen
                // is closed meanwhile, or a free user would get the cleanup without it being counted.
                val result = withContext(NonCancellable + Dispatchers.IO) {
                    val r = if (mode == CleanMode.TRASH) Trash.moveToTrash(paths) else Trash.deletePermanently(paths)
                    val movedBytes = r.moved.sumOf { sizeByPath[it] ?: 0L }
                    if (countsAgainstAllowance) entitlements.recordUsed(movedBytes)
                    if (mode == CleanMode.DELETE) prefs.addFreed(movedBytes, r.moved.size)
                    // Tell the media library so gallery / music apps drop the old entries.
                    try {
                        if (r.moved.isNotEmpty()) MediaScannerConnection.scanFile(app, r.moved.toTypedArray(), null, null)
                    } catch (e: Exception) {
                        Telemetry.error("media_scan", e)
                    }
                    r
                }
                val gone = result.moved.toSet()
                val doneBytes = result.moved.sumOf { sizeByPath[it] ?: 0L }
                finishClean(gone, doneBytes, result.failed, mode, tabName, startedAt, ownTrash = true, trashTargets = result.targets)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Telemetry.error("clean", e)
                toast("Couldn't finish cleaning. Check the Trash tab to see what was moved.")
                refreshTrash()
            } finally {
                cleaning = false
            }
        }
    }

    /** Files on the phone that are in the cloud too: only the ones whose cloud copy is there right now. */
    private fun cleanPhoneCopies(summary: SelectionSummary, freePortion: Boolean) {
        val info = _state.value.cloud.open ?: return
        cleaning = true
        viewModelScope.launch {
            val safe = try {
                cloud.stillSafe(summary.files)
            } catch (e: CancellationException) {
                cleaning = false
                throw e
            } catch (e: Exception) {
                cleaning = false
                cloud.logProblem("cloud_check", e)
                toast("Nothing was cleaned. " + CloudController.explain(info, e))
                return@launch
            }
            cleaning = false
            // They may have left the screen meanwhile.
            if (_state.value.cloud.open?.id != info.id) return@launch
            if (safe.isEmpty()) toast("Nothing was cleaned: these files aren't in ${info.name} any more. Scan again.")
            else clean(SelectionSummary(safe, safe.sumOf { it.size }, 0), freePortion, checked = true)
        }
    }

    /** Moves files to the open cloud provider's own trash, against the same free allowance as the phone's. */
    private fun cleanCloud(summary: SelectionSummary, freePortion: Boolean) {
        val s = _state.value
        val info = s.cloud.open ?: return
        val tabName = "cloud_" + s.cloud.section.name.lowercase()
        val startedAt = SystemClock.elapsedRealtime()
        val countsAgainstAllowance = !s.isPro
        Telemetry.event(
            "clean_start",
            "mode" to "trash", "tab" to tabName, "provider" to info.id, "plan" to plan(), "free_portion" to freePortion
        )
        cleaning = true
        cleaningFreePortion = freePortion
        _state.update { it.copy(cloudCleaning = true) }
        viewModelScope.launch {
            try {
                val safe = cloud.stillSafe(summary.files)
                if (safe.isEmpty()) {
                    toast("Nothing was cleaned: ${info.name} has changed since this scan. Scan again.")
                    return@launch
                }
                // NonCancellable, as on the phone: whatever moved has to be counted.
                val (gone, bytes, failed) = withContext(NonCancellable) {
                    val (gone, failed) = cloud.trash(safe)
                    val bytes = safe.filter { it.path in gone }.sumOf { it.size }
                    if (countsAgainstAllowance) entitlements.recordUsed(bytes)
                    Triple(gone, bytes, failed + summary.count - safe.size)
                }
                if (gone.isEmpty()) {
                    toast("${info.name} didn't move the files. Please try again.")
                    return@launch
                }
                val before = _state.value
                lastClean = UndoSnapshot(
                    emptyList(), gone, before, cloudId = info.id,
                    cloudFiles = safe.filter { it.path in gone }.associate { it.remote!!.id to it.size }
                )
                prefs.cleanCount = prefs.cleanCount + 1
                Telemetry.setUserProperty("cleans", cleansBucket(prefs.cleanCount))
                gonePaths += gone
                _state.update { st ->
                    val left = st.cloud.without(gone).copy(
                        selected = keepingOne(st.cloud.groups.map { g -> g.files.map { it.path } }, st.cloud.selected, gone)
                    )
                    st.copy(
                        similarGroups = st.similarGroups.map { g -> g.without(gone) }.filter { it.photos.size >= 2 },
                        similarSelected = keepingOne(st.similarGroups.map { g -> g.files.map { it.path } }, st.similarSelected, gone),
                        cloud = if (st.cloud.open?.id == info.id) left.copy(phoneFiles = cloud.phoneFilesLeft(left, gone)) else st.cloud,
                        freeRemaining = entitlements.freeRemaining(), freeTotal = entitlements.freeTotal()
                    )
                }
                val leftovers = freePortion && _state.value.let { !it.fits(it.activeSummary().bytes) }
                _state.update { it.copy(freeCleanLeftovers = leftovers) }
                Telemetry.event(
                    "clean_complete",
                    "mode" to "trash", "tab" to tabName, "provider" to info.id,
                    "duration_ms" to (SystemClock.elapsedRealtime() - startedAt), "plan" to plan()
                )
                toast(
                    "Moved ${countOf(gone.size, "file")} (${formatSize(bytes)}) to ${info.name}'s ${info.bin}" + if (failed > 0) " · $failed failed" else "",
                    SnackAction.UNDO
                )
                cloud.afterChange(info.id, bytes)
                afterCleanPrompts(bytes)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                cloud.logProblem("cloud_clean", e)
                toast("Nothing was cleaned. " + CloudController.explain(info, e))
            } finally {
                cleaning = false
                _state.update { it.copy(cloudCleaning = false) }
            }
        }
    }

    /**
     * Media-only mode: the app may not move other apps' files, so the system does it after the user
     * confirms. Android 11+ keeps trashed items for 30 days (restorable from Files / Google Photos).
     */
    @androidx.annotation.RequiresApi(Build.VERSION_CODES.R)
    private fun startSystemClean(
        paths: List<String>,
        sizeByPath: Map<String, Long>,
        mode: CleanMode,
        tabName: String,
        startedAt: Long,
        countsAgainstAllowance: Boolean
    ) {
        viewModelScope.launch {
            try {
                val uris = MediaLister.urisFor(app, paths)
                if (uris.isEmpty()) {
                    cleaning = false
                    toast("These files can only be cleaned with full file access")
                    return@launch
                }
                // Biggest first, so if there are too many for one request the first one frees the most.
                val picked = uris.keys.sortedByDescending { sizeByPath[it] ?: 0L }.take(SYSTEM_CLEAN_MAX)
                val list = picked.map { uris.getValue(it) }
                val sender = if (mode == CleanMode.TRASH) {
                    MediaStore.createTrashRequest(app.contentResolver, list, true).intentSender
                } else {
                    MediaStore.createDeleteRequest(app.contentResolver, list).intentSender
                }
                pendingSystemClean = PendingSystemClean(
                    picked, sizeByPath, mode, tabName, startedAt, countsAgainstAllowance,
                    skipped = paths.size - uris.size
                )
                _events.emit(UiEvent.SystemClean(sender))
            } catch (e: CancellationException) {
                cleaning = false
                throw e
            } catch (e: Exception) {
                cleaning = false
                Telemetry.error("clean_system", e)
                toast("Couldn't clean these files")
            }
        }
    }

    /** The user answered the system's trash / delete dialog. */
    fun onSystemCleanResult(confirmed: Boolean) {
        val p = pendingSystemClean ?: run { cleaning = false; return }
        pendingSystemClean = null
        if (!confirmed) {
            cleaning = false
            Telemetry.event("clean_system_cancel", "files" to p.paths.size)
            return
        }
        viewModelScope.launch {
            try {
                val (gone, bytes) = withContext(NonCancellable + Dispatchers.IO) {
                    // Count only what really left its place (trashed items are renamed by the system).
                    val gone = p.paths.filter { !java.io.File(it).exists() }.toSet()
                    val bytes = gone.sumOf { p.sizeByPath[it] ?: 0L }
                    if (p.countsAgainstAllowance) entitlements.recordUsed(bytes)
                    if (p.mode == CleanMode.DELETE) prefs.addFreed(bytes, gone.size)
                    gone to bytes
                }
                val failed = p.paths.size - gone.size + p.skipped
                finishClean(gone, bytes, failed, p.mode, p.tabName, p.startedAt, ownTrash = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Telemetry.error("clean_system", e)
                toast("Couldn't finish cleaning")
            } finally {
                cleaning = false
            }
        }
    }

    /** Updates the screen after a clean and says what happened. */
    private fun finishClean(
        gone: Set<String>,
        doneBytes: Long,
        failed: Int,
        mode: CleanMode,
        tabName: String,
        startedAt: Long,
        ownTrash: Boolean,
        trashTargets: List<String> = emptyList()
    ) {
        // Remember the screen as it was, so Undo can put the files and the lists back.
        lastClean = if (trashTargets.isNotEmpty()) UndoSnapshot(trashTargets, gone, _state.value) else null
        gonePaths += gone
        if (gone.isNotEmpty()) {
            prefs.cleanCount = prefs.cleanCount + 1
            Telemetry.setUserProperty("cleans", cleansBucket(prefs.cleanCount))
        }
        _state.update { st ->
            val groups = st.groups
                .map { g -> g.copy(files = g.files.filter { it.path !in gone }) }
                .filter { it.files.size >= 2 }
            val similar = st.similarGroups
                .map { g -> g.without(gone) }
                .filter { it.photos.size >= 2 }
            st.copy(
                groups = groups,
                selected = keepingOne(st.groups.map { g -> g.files.map { it.path } }, st.selected, gone),
                similarGroups = similar,
                similarSelected = keepingOne(st.similarGroups.map { g -> g.files.map { it.path } }, st.similarSelected, gone),
                toolFiles = st.toolFiles.filter { it.path !in gone },
                toolSelected = st.tool?.type?.tickedAfter(gone, st.toolSelected, st.groups) ?: emptySet(),
                toolDupes = st.toolDupes - gone,
                toolLists = st.toolLists.mapValues { (tool, list) -> ToolList(list.files.filter { it.path !in gone }, tool.type.tickedAfter(gone, list.selected, st.groups)) },
                cloud = cloud.sparingTwins(st.cloud.without(gone), gone),
                freeRemaining = entitlements.freeRemaining(),
                freeTotal = entitlements.freeTotal(),
                lifetimeFreedBytes = prefs.lifetimeFreedBytes,
                lifetimeFiles = prefs.lifetimeFiles
            )
        }
        val leftovers = cleaningFreePortion && gone.isNotEmpty() && _state.value.let { !it.fits(it.activeSummary().bytes) }
        _state.update { it.copy(freeCleanLeftovers = leftovers) }
        Telemetry.event(
            "clean_complete",
            "mode" to mode.name.lowercase(), "tab" to tabName,
            "files" to gone.size, "mb" to (doneBytes shr 20), "failed" to failed,
            "duration_ms" to (SystemClock.elapsedRealtime() - startedAt), "plan" to plan(),
            "access" to _state.value.access.name.lowercase()
        )
        val summaryText = when {
            mode == CleanMode.DELETE -> "Deleted ${countOf(gone.size, "file")} · freed ${formatSize(doneBytes)}"
            ownTrash -> "Moved ${countOf(gone.size, "file")} (${formatSize(doneBytes)}) to Trash"
            else -> "Moved ${countOf(gone.size, "file")} (${formatSize(doneBytes)}) to your device's trash"
        }
        val text = summaryText + if (failed > 0) " · $failed failed" else ""
        toast(text, if (lastClean != null) SnackAction.UNDO else null)
        refreshTrash()
        refreshHome()
        if (gone.isNotEmpty()) afterCleanPrompts(doneBytes)
    }

    private class UndoSnapshot(
        val trashPaths: List<String>,
        val gone: Set<String>,
        val before: UiState,
        /** Set when the files went to a cloud provider's trash instead. */
        val cloudId: String? = null,
        /** What went there: file id to size. */
        val cloudFiles: Map<String, Long> = emptyMap()
    )
    private var lastClean: UndoSnapshot? = null

    /** Snackbar "Undo": moves the files just cleaned back and restores the lists as they were. */
    fun undoLastClean() {
        val snap = lastClean ?: return
        lastClean = null
        if (snap.cloudId != null) {
            undoCloud(snap, snap.cloudId)
            return
        }
        viewModelScope.launch {
            val (restored, failed) = withContext(Dispatchers.IO) {
                val r = Trash.restore(snap.trashPaths)
                if (r.first.isNotEmpty()) MediaScannerConnection.scanFile(app, r.first.toTypedArray(), null, null)
                r
            }
            Telemetry.event("clean_undo", "files" to restored.size, "failed" to failed)
            if (failed == 0) {
                restoreLists(snap)
            }
            toast("Restored ${countOf(restored.size, "file")}" + if (failed > 0) " · $failed couldn't be restored" else "")
            refreshTrash()
        }
    }

    /** After Undo: the lists as they were, if the same storage is still open (on any tab). Otherwise the files are simply back. */
    private fun restoreLists(snap: UndoSnapshot) {
        // What starts ticked may have been changed in Settings since.
        val b = snap.before.withRules(_state.value.tickRules)
        val now = _state.value
        val sameKind = (now.phase == Phase.CLOUD) == (b.phase == Phase.CLOUD) && now.phase != Phase.IDLE && now.phase != Phase.SCANNING
        if (!sameKind || now.place != b.place || now.exactScanned != b.exactScanned || now.cloud.open?.id != b.cloud.open?.id) return
        gonePaths -= snap.gone
        // The similar check went on meanwhile: what was on screen before the clean is only part of it.
        val whole = !b.similarRunning && !now.similarRunning
        _state.update {
            val lists = it.toolLists + (if (b.tool == null || b.toolRunning) b.toolLists else b.toolLists + (b.tool to ToolList(b.toolFiles, b.toolSelected)))
            val open = lists[it.tool]?.takeIf { _ -> !it.toolRunning }
            it.copy(
                cloud = b.cloud.copy(section = it.cloud.section, cards = it.cloud.cards),
                groups = b.groups, selected = b.selected, toolDupes = b.toolDupes,
                similarGroups = if (whole) b.similarGroups else it.similarGroups,
                similarSelected = if (whole) b.similarSelected else it.similarSelected,
                toolFiles = open?.files ?: it.toolFiles, toolSelected = open?.selected ?: it.toolSelected,
                toolLists = lists.filterKeys { tool -> tool != it.tool },
                freeCleanLeftovers = false
            )
        }
        if (!whole && !now.similarRunning && similarSigs.isNotEmpty()) {
            regroupJob?.cancel()
            regroupJob = viewModelScope.launch {
                val found = similarScanner.group(liveSigs())
                _state.update { it.withSimilar(found) }
            }
        }
    }

    private fun undoCloud(snap: UndoSnapshot, id: String) {
        val info = snap.before.cloud.open ?: return
        viewModelScope.launch {
            val r = cloud.restore(id, snap.cloudFiles.keys.toList())
            Telemetry.event("clean_undo", "provider" to id)
            if (r.failed == 0) restoreLists(snap)
            cloud.afterChange(id, -r.done.sumOf { snap.cloudFiles[it] ?: 0L })
            toast(
                if (r.failed == 0) "Restored ${countOf(r.done.size, "file")}"
                else "Restored ${countOf(r.done.size, "file")} · ${r.failed} still in ${info.name}'s ${info.bin}"
            )
        }
    }

    // ---- Trash ----

    fun refreshTrash() {
        viewModelScope.launch {
            val items = withContext(Dispatchers.IO) { Trash.list() }
            _state.update { s ->
                val keep = items.map { it.path }.toSet()
                s.copy(trashItems = items, trashSelected = s.trashSelected.filter { it in keep }.toSet())
            }
        }
    }

    fun toggleTrashSelect(path: String) = _state.update {
        it.copy(trashSelected = if (path in it.trashSelected) it.trashSelected - path else it.trashSelected + path)
    }

    fun selectAllTrash() = _state.update { it.copy(trashSelected = it.trashItems.map { f -> f.path }.toSet()) }

    fun clearTrashSelection() = _state.update { it.copy(trashSelected = emptySet()) }

    /** Restores the given trashed files to where they came from. */
    fun restore(paths: List<String>) {
        if (paths.isEmpty()) return
        viewModelScope.launch {
            val (restored, failed) = withContext(Dispatchers.IO) {
                val r = Trash.restore(paths)
                if (r.first.isNotEmpty()) MediaScannerConnection.scanFile(app, r.first.toTypedArray(), null, null)
                r
            }
            Telemetry.event("trash_restore", "files" to restored.size, "failed" to failed)
            toast("Restored ${countOf(restored.size, "file")}" + if (failed > 0) " · $failed failed" else "")
            refreshTrash()
        }
    }

    /** Permanently deletes the given trashed files, freeing the space. */
    fun deleteFromTrash(paths: List<String>) {
        if (paths.isEmpty()) return
        val sizeByPath = _state.value.trashItems.associate { it.path to it.size }
        viewModelScope.launch {
            val removed = withContext(Dispatchers.IO) { Trash.delete(paths) }
            val bytes = paths.sumOf { sizeByPath[it] ?: 0L }
            prefs.addFreed(bytes, removed)
            _state.update { it.copy(lifetimeFreedBytes = prefs.lifetimeFreedBytes, lifetimeFiles = prefs.lifetimeFiles) }
            Telemetry.event("trash_delete_forever", "files" to removed, "mb" to (bytes shr 20))
            toast("Deleted ${countOf(removed, "file")} · freed ${formatSize(bytes)}")
            refreshTrash()
            refreshHome()
        }
    }

    // ---- Pro / allowance ----

    /** Where the open Pro screen was opened from; goes on every event up to the purchase. */
    private var paywallFrom = "unknown"

    fun openPaywall() {
        refreshAllowance()
        val s = _state.value
        if (s.showPaywall || s.isPro) return
        paywallFrom = when {
            s.tab == Tab.SETTINGS -> "settings"
            s.phase == Phase.CLOUD -> "cloud"
            s.tool != null -> s.tool.name.lowercase()
            s.resultsTab == ResultsTab.SIMILAR -> "similar"
            else -> "results"
        }
        Telemetry.event(
            "paywall_view",
            "from" to paywallFrom,
            "selected_mb" to (s.activeSummary().bytes shr 20).takeIf { s.phase != Phase.CLOUD },
            "free_left_mb" to (s.freeRemaining shr 20),
            "ads_left" to s.adsLeftToday
        )
        ads.loadRewarded()
        // The connection may have dropped since the app started: get the price (again) now.
        billing.prepare()
        _state.update { it.copy(showPaywall = true, paywallNotice = null) }
    }

    fun closePaywall() {
        if (_state.value.showPaywall) Telemetry.event("paywall_dismiss", "from" to paywallFrom)
        _state.update { it.copy(showPaywall = false) }
    }

    fun buyPro(activity: ComponentActivity) {
        _state.update { it.copy(paywallNotice = null) }
        billing.buy(activity, paywallFrom)
    }

    fun restorePurchase() {
        Telemetry.event("restore_purchase_tap")
        toast("Checking your purchases…")
        billing.refresh(userInitiated = true)
    }

    fun watchAd(activity: Activity) {
        refreshAllowance()
        if (entitlements.adsLeftToday() <= 0) {
            Telemetry.event("rewarded_ad_cap_reached")
            toast("You've used today's ad top-ups. Come back tomorrow, or unlock Pro.")
            return
        }
        Telemetry.event("rewarded_ad_tap", "ads_left" to entitlements.adsLeftToday())
        ads.onShowFailed = { toast("The ad couldn't be shown. Please try again in a moment.") }
        val started = ads.showRewarded(activity) {
            val added = entitlements.addRewardBonus()
            Telemetry.event(
                "rewarded_ad_earned",
                "granted" to added,
                "ads_left" to entitlements.adsLeftToday(),
                "mb" to (Entitlements.REWARD_BYTES shr 20)
            )
            _state.update {
                val more = it.copy(freeRemaining = entitlements.freeRemaining())
                val bytes = if (it.tab == Tab.SETTINGS) 0L else it.activeSummary().bytes
                it.copy(
                    // The top-up was all that was missing: back to the list, where Clean up now just works.
                    showPaywall = it.showPaywall && !(!it.fits(bytes) && more.fits(bytes)),
                    freeRemaining = more.freeRemaining,
                    freeTotal = entitlements.freeTotal(),
                    adsLeftToday = entitlements.adsLeftToday()
                )
            }
            toast(
                if (added) "Added ${formatSize(Entitlements.REWARD_BYTES)} of free cleanup"
                else "You've used today's ad top-ups. Come back tomorrow."
            )
        }
        if (!started) toast("The ad isn't ready yet. Try again in a moment.")
    }

    /**
     * "Clean what fits free" on the Pro screen: cleans the part of the selection the allowance covers, in
     * one tap with the usual Undo (see [UiState.freeCleanNeedsConfirm] for when it asks). The rest stays selected.
     */
    fun cleanFreePortion() {
        if (cleaning) return
        refreshAllowance()
        val s = _state.value
        if (!s.showPaywall) return
        val part = s.freeSummary()
        if (part.count == 0) return
        val confirm = s.freeCleanNeedsConfirm(part)
        Telemetry.event("paywall_clean_free", "from" to paywallFrom, "mb" to (part.bytes shr 20).takeIf { s.phase != Phase.CLOUD }, "files" to part.count.takeIf { s.phase != Phase.CLOUD })
        _state.update { it.copy(showPaywall = false, confirmFreeClean = confirm) }
        if (!confirm) clean(part, freePortion = true)
    }

    /** The answer to the extra question for a free clean that can't simply be undone. */
    fun answerFreeClean(yes: Boolean) {
        if (!_state.value.confirmFreeClean) return
        _state.update { it.copy(confirmFreeClean = false) }
        if (yes) clean(_state.value.freeSummary(), freePortion = true)
    }

    /** Coarse bucket, so the property stays useful as a retention filter. */
    private fun cleansBucket(n: Int): String = when {
        n <= 0 -> "0"
        n == 1 -> "1"
        n <= 4 -> "2-4"
        else -> "5+"
    }

    private companion object {
        /** Ask for a rating only after a clean at least this big. */
        const val REVIEW_MIN_BYTES = 100L shl 20
        const val REVIEW_MAX_ASKS = 3
        /** Similar photos found so far show this soon, and then at most this often. */
        const val SIMILAR_FIRST_LOOK_MS = 1_200L
        const val SIMILAR_LOOK_MS = 2_500L
        /** How long the size of the large files on Home counts as current. */
        const val LARGE_AGAIN_MS = 10 * 60_000L
        const val REVIEW_GAP_MS = 60L * 24 * 60 * 60 * 1000
    }

    // ---- Keep rules ----

    private fun keeper(
        group: DuplicateGroup,
        rule: KeepRule,
        folder: String?,
        smart: Map<String, SmartChoice>
    ): MediaFile =
        when (rule) {
            KeepRule.SMART -> {
                val path = group.files.firstNotNullOfOrNull { smart[it.path] }?.keeperPath
                group.files.firstOrNull { it.path == path } ?: group.files.minBy { it.dateModified }
            }
            KeepRule.OLDEST -> group.files.minBy { it.dateModified }
            KeepRule.NEWEST -> group.files.maxBy { it.dateModified }
            KeepRule.SHORTEST_PATH -> group.files.minBy { it.path.length }
            KeepRule.IN_FOLDER ->
                group.files.filter { folder != null && it.folder == folder }
                    .minByOrNull { it.dateModified }
                    ?: group.files.minBy { it.dateModified }
        }

    private fun selectionFor(
        groups: List<DuplicateGroup>,
        rule: KeepRule,
        folder: String?,
        smart: Map<String, SmartChoice>
    ): Set<String> = groups.filter { !it.unknownType }.flatMap { g ->
        val keep = keeper(g, rule, folder, smart)
        g.files.filter { it.path != keep.path }.map { it.path }
    }.toSet()
}

/** "1 file", "12 files". */
fun countOf(n: Int, what: String): String = if (n == 1) "1 $what" else "${formatCount(n)} ${what}s"

/** "45,412" */
fun formatCount(n: Int): String = "%,d".format(n)

/**
 * One tap for all groups: exactly the safe [picks], or nothing when they are all selected already. Not added to
 * what was ticked by hand: together they could be every copy of a group.
 */
fun allOrNone(selected: Set<String>, picks: Set<String>): Set<String> =
    if (selected.isNotEmpty() && selected.containsAll(picks)) emptySet() else picks

fun formatSize(bytes: Long): String {
    if (bytes < 1024) return "$bytes B"
    val units = listOf("KB", "MB", "GB", "TB")
    var value = bytes.toDouble()
    var i = -1
    while (value >= 1024 && i < units.lastIndex) {
        value /= 1024
        i++
    }
    return "%.1f %s".format(value, units[i])
}
