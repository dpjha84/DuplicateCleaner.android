package com.dpjha.cloneout.cloud

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.allOrNone
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.PhotoSignature
import com.dpjha.cloneout.data.SimilarPhotoScanner
import com.dpjha.cloneout.telemetry.Telemetry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Connecting, scanning and choosing for cloud storage, whichever provider is open. The view model owns the
 * screen state and the free allowance; it reaches this through [state] and [update], and does the cleaning
 * with [stillSafe], [trash] and [restore].
 */
class CloudController(
    context: Context,
    private val providers: List<CloudProvider>,
    private val scope: CoroutineScope,
    private val state: () -> CloudState,
    private val update: ((CloudState) -> CloudState) -> Unit,
    private val askUser: (PendingIntent) -> Unit,
    /** The user didn't give access: leave the screen and say so. */
    private val onRefused: (CloudInfo) -> Unit,
    /** The account of this provider is given up: forget what was worked out about its photos. */
    private val onForget: suspend (String) -> Unit = {},
    /** The groups of similar photos on screen. */
    private val similarGroups: () -> List<List<MediaFile>> = { emptyList() }
) {
    private val prefs = CloudPrefs(context)
    private var job: Job? = null
    private var phoneJob: Job? = null

    /** Everything the open scan listed, by path. */
    private var files: Map<String, CloudFile> = emptyMap()
    private var phoneMatches: List<PhoneMatch> = emptyList()
    /** List everything again instead of only what changed. */
    private var fresh = false
    /** New picture addresses by file path, for the ones that had stopped working. */
    private val newPictures = ConcurrentHashMap<String, String>()

    fun cards(): List<CloudCard> = providers.map { CloudCard(it.info, prefs.account(it.info.id), prefs.reclaimable(it.info.id)) }

    private fun provider(id: String?): CloudProvider? = providers.firstOrNull { it.info.id == id }
    private val open: CloudProvider? get() = provider(state().open?.id)

    // ---- Connecting ----

    /** Opens a provider: asks for access if needed, then scans, building on the last scan unless [fresh]. */
    fun open(id: String, fresh: Boolean = false) {
        val p = provider(id) ?: return
        stop()
        this.fresh = fresh
        files = emptyMap()
        phoneMatches = emptyList()
        update { CloudState(cards = it.cards, rules = it.rules, open = p.info, phase = CloudPhase.CONNECTING) }
        val account = prefs.account(id)
        Telemetry.event("cloud_open", "provider" to id, "connected" to (account != null))
        run(p) { step(p, p.connect(account?.email)) }
    }

    /** "Scan again" on results looks at everything; "Try again" after a problem goes on where it stopped. */
    fun retry() = open?.let { open(it.info.id, fresh = state().phase == CloudPhase.READY) }

    /** The user answered the provider's own access page. */
    fun onAnswer(data: Intent?) {
        val p = open ?: return
        if (state().phase != CloudPhase.CONNECTING) return
        run(p) { step(p, p.finishConnect(data)) }
    }

    private suspend fun step(p: CloudProvider, step: ConnectStep) {
        when (step) {
            is ConnectStep.AskUser -> askUser(step.screen)
            ConnectStep.Refused -> {
                Telemetry.event("cloud_connect_result", "provider" to p.info.id, "granted" to false)
                onRefused(p.info)
            }
            ConnectStep.Connected -> {
                val first = prefs.account(p.info.id) == null
                refreshAccount(p)
                if (first) Telemetry.event("cloud_connect_result", "provider" to p.info.id, "granted" to true)
                scan(p)
            }
        }
    }

    private suspend fun refreshAccount(p: CloudProvider) {
        prefs.save(p.info.id, p.account())
        accountsAt[p.info.id] = System.currentTimeMillis()
        update { it.copy(cards = cards()) }
    }

    private val accountsAt = HashMap<String, Long>()

    /** For Home: how full the connected accounts are now. Without a question to the user, and not more often than it changes. */
    fun refreshAccounts() {
        val now = System.currentTimeMillis()
        for (p in providers) {
            val account = prefs.account(p.info.id) ?: continue
            if (now - (accountsAt[p.info.id] ?: 0L) < ACCOUNT_AGAIN_MS) continue
            accountsAt[p.info.id] = now
            scope.launch {
                try {
                    if (p.connect(account.email) != ConnectStep.Connected) return@launch
                    val fresh = p.account()
                    // Disconnected or cleaned meanwhile: then what is known here is newer.
                    if (prefs.account(p.info.id) != account || fresh.email != account.email) return@launch
                    prefs.save(p.info.id, fresh)
                    update { it.copy(cards = cards()) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Offline, say: the last known figures stay.
                }
            }
        }
    }

    /** Runs [block] for the open provider; what goes wrong is explained on its screen. */
    private fun run(p: CloudProvider, block: suspend () -> Unit) {
        val before = job
        before?.cancel()
        job = scope.launch {
            // A cancelled scan still saves how far it got; this one goes on from there.
            before?.join()
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logProblem("cloud_scan", e)
                update { if (it.open?.id == p.info.id) it.copy(phase = CloudPhase.FAILED, problem = explain(p.info, e)) else it }
            }
        }
    }

    /** Gives access back. The account is forgotten here also when the provider can't be reached. */
    fun disconnect(id: String, done: (Boolean) -> Unit) {
        val p = provider(id) ?: return
        val email = prefs.account(id)?.email ?: return
        Telemetry.event("cloud_disconnect", "provider" to id)
        prefs.forget(id)
        update { it.copy(cards = cards()) }
        val running = job?.takeIf { it.isActive && state().open?.id == id }
        running?.cancel()
        scope.launch {
            // Not before the scan has stopped: it would save its list again.
            running?.let {
                it.join()
                update { s -> if (s.open?.id == id) s.copy(phase = CloudPhase.FAILED, problem = explain(p.info, CloudException.NeedsSignIn())) else s }
            }
            onForget(id)
            val ok = try {
                p.disconnect(email)
                true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logProblem("cloud_disconnect", e)
                false
            }
            done(ok)
        }
    }

    fun stop() {
        job?.cancel()
        phoneJob?.cancel()
    }

    // ---- Scanning ----

    private suspend fun scan(p: CloudProvider) {
        val startedAt = System.currentTimeMillis()
        update { it.copy(phase = CloudPhase.SCANNING, listed = 0, problem = null) }
        var shownAt = 0L
        val order = HashMap<Pair<String?, Long>, Int>()
        val all = p.listFiles(fresh) { n, soFar ->
            update { it.copy(listed = n) }
            // A small account is done before there is anything to read.
            if (n >= SHOW_FROM && System.currentTimeMillis() - shownAt >= SHOW_EVERY_MS) {
                showSoFar(p, order, soFar)
                shownAt = System.currentTimeMillis()
            }
        }
        val (projects, matches, screenshots) = withContext(Dispatchers.Default) {
            val inProjects = CloudMatcher.projectFiles(all)
            Triple(inProjects, CloudMatcher.duplicates(all, inProjects), CloudMatcher.screenshots(all, inProjects))
        }
        val large = CloudMatcher.large(all)
        files = all.associateBy { it.file.path }
        val synced = all.filter { it.synced }.mapTo(HashSet()) { it.file.path }
        val groups = matches.map { it.group }
        val freeable = CloudState(groups = groups, synced = synced, projects = projects).freeable
        prefs.setReclaimable(p.info.id, freeable)
        val shared = all.filter { it.shared }.mapTo(HashSet()) { it.file.path }
        // Nothing read from a cloud account goes into analytics, not even counts or sizes: the privacy policy says so.
        Telemetry.event(
            "cloud_scan_complete",
            "provider" to p.info.id, "duration_ms" to (System.currentTimeMillis() - startedAt)
        )
        update {
            it.withMatches(matches).copy(
                cards = cards(),
                phase = CloudPhase.READY,
                shared = shared,
                synced = synced,
                projects = projects,
                large = large,
                screenshots = screenshots
            ).run { copy(largeSelected = junkIn(CleanType.LARGE, large), screenshotsSelected = junkIn(CleanType.SCREENSHOTS, screenshots)) }
        }
    }

    /** Copies found so far, to look through while the scan goes on. New groups go to the end: nothing on screen moves. */
    private suspend fun showSoFar(p: CloudProvider, order: HashMap<Pair<String?, Long>, Int>, soFar: () -> List<CloudFile>) {
        val (projects, matches, shared) = withContext(Dispatchers.Default) {
            val files = soFar()
            val inProjects = CloudMatcher.projectFiles(files)
            val found = CloudMatcher.duplicates(files, inProjects)
            found.forEach { m -> order.getOrPut(m.hash to m.group.size) { order.size } }
            Triple(
                inProjects,
                found.sortedBy { m -> order.getValue(m.hash to m.group.size) },
                files.filter { it.shared }.mapTo(HashSet()) { it.file.path }
            )
        }
        if (matches.isEmpty()) return
        update { if (it.open?.id == p.info.id && it.phase == CloudPhase.SCANNING) it.withMatches(matches).copy(shared = shared, projects = projects) else it }
    }

    /** Looks for phone files whose exact content is in the cloud too. [list] lists the phone's files. */
    fun checkPhone(list: suspend () -> List<MediaFile>) {
        val p = open ?: return
        if (state().phoneCheck == PhoneCheck.RUNNING) return
        update { it.copy(phoneCheck = PhoneCheck.RUNNING, phoneProgress = 0f, phoneFiles = emptyList(), phoneSelected = emptySet()) }
        phoneJob?.cancel()
        phoneJob = scope.launch {
            try {
                val byHash = files.values.filter { it.hash != null }.groupBy { it.hash!! to it.file.size }
                val matches = withContext(Dispatchers.IO) {
                    val candidates = CloudMatcher.phoneCandidates(list(), files.values.toList())
                    val total = candidates.sumOf { it.size }.coerceAtLeast(1)
                    val read = AtomicLong()
                    val gate = Semaphore(3)
                    coroutineScope {
                        candidates.map { f ->
                            async {
                                gate.withPermit {
                                    val hash = runCatching { p.localHash(File(f.path)) }.getOrNull()
                                    val done = read.addAndGet(f.size).toFloat() / total
                                    update { if (done > it.phoneProgress) it.copy(phoneProgress = done) else it }
                                    val twins = hash?.let { h -> byHash[h to f.size] }
                                    twins?.let { t -> PhoneMatch(f, hash, t.map { c -> c.id }) }
                                }
                            }
                        }.awaitAll().filterNotNull()
                    }
                }
                phoneMatches = matches
                Telemetry.event("cloud_phone_complete", "provider" to p.info.id)
                update { it.copy(
                    phoneCheck = PhoneCheck.DONE, phoneFiles = matches.map { m -> m.file },
                    // The copy in the cloud stays, so these can all go. Of an unknown type: an app may need it here.
                    phoneSelected = matches.filter { m -> m.file.kind != FileKind.OTHER }.mapTo(HashSet()) { m -> m.file.path }
                ) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                logProblem("cloud_phone", e)
                update { it.copy(phoneCheck = PhoneCheck.NOT_YET) }
            }
        }
    }

    // ---- Choosing ----

    fun setSection(section: CloudSection) = update { it.copy(section = section) }

    fun toggleSynced() = update { it.copy(showSynced = !it.showSynced) }

    fun toggle(file: MediaFile) = update { s ->
        if (s.section == CloudSection.DUPLICATES) s.copy(selected = s.selected.flip(file.path), touched = s.touched + file.path)
        else s.withListSelected(s.listSelected.flip(file.path))
    }

    private fun Set<String>.flip(path: String) = if (path in this) this - path else this + path

    /** Ticks [paths] in the open list, or unticks them when they all are. */
    fun togglePicks(paths: Set<String>) = update { s ->
        s.withListSelected(if (s.listSelected.containsAll(paths)) s.listSelected - paths else s.listSelected + paths)
    }

    fun toggleAll() = update { s ->
        if (s.section == CloudSection.DUPLICATES) return@update s.copy(selected = allOrNone(s.selected, s.picks()))
        val paths = s.list.mapTo(HashSet()) { it.path }
        s.withListSelected(if (s.listSelected.containsAll(paths)) emptySet() else paths)
    }

    /** One tap on a group: keep every copy, or go back to keeping one. */
    fun keepAllOrOne(paths: List<String>) = update { before ->
        val s = before.copy(touched = before.touched + paths)
        if (paths.any { it in s.selected }) s.copy(selected = s.selected - paths.toSet())
        else s.copy(selected = s.selected + paths.filter { it in s.suggested }.ifEmpty { paths.filter { !s.needed(it) }.drop(1) })
    }

    // ---- Cleaning (called by the view model) ----

    /**
     * The files among [picked] that may go now. A lot can change between scan and tap, also from other
     * devices: before anything is cleaned as "a copy", the provider is asked whether the copy that stays is
     * really still there with the same content. Files the user picked from a list, and groups they chose to
     * remove completely, are theirs to decide.
     */
    suspend fun stillSafe(picked: List<MediaFile>): List<MediaFile> {
        val p = open ?: return emptyList()
        val s = state()
        when (s.section) {
            CloudSection.LARGE, CloudSection.SCREENSHOTS -> return picked
            CloudSection.SIMILAR -> return stillSimilar(p, picked)
            CloudSection.PHONE -> {
                val byPath = phoneMatches.associateBy { it.file.path }
                val live = p.liveHashes(picked.flatMapTo(HashSet()) { byPath[it.path]?.cloudIds.orEmpty() })
                return picked.filter { f -> byPath[f.path]?.let { m -> m.cloudIds.any { live[it] == m.hash } } == true }
            }
            CloudSection.DUPLICATES -> {
                val paths = picked.mapTo(HashSet()) { it.path }
                val groups = s.groups.filter { g -> g.files.any { it.path in paths } }
                val kept = groups.associateWith { g -> g.files.filter { it.path !in paths }.mapNotNull { files[it.path] } }
                val live = p.liveHashes(kept.values.flatten().mapTo(HashSet()) { it.id })
                val safe = groups.filter { g ->
                    val stay = kept.getValue(g)
                    stay.isEmpty() || stay.any { it.hash != null && live[it.id] == it.hash }
                }.flatMapTo(HashSet()) { g -> g.files.map { it.path } }
                return picked.filter { it.path in safe }
            }
        }
    }

    /** Photos picked because a similar one stays: only while one that stays is still there. */
    private suspend fun stillSimilar(p: CloudProvider, picked: List<MediaFile>): List<MediaFile> {
        val paths = picked.mapTo(HashSet()) { it.path }
        val groups = similarGroups().filter { g -> g.any { it.path in paths } }
        val stay = groups.associateWith { g -> g.filter { it.path !in paths }.mapNotNull { it.remote?.id } }
        val live = p.liveHashes(stay.values.flatten().toSet()).keys
        val safe = groups.filter { g -> stay.getValue(g).let { ids -> ids.isEmpty() || ids.any { it in live } } }
            .flatMapTo(HashSet()) { g -> g.map { it.path } }
        return picked.filter { it.path in safe }
    }

    /** Moves the files to the provider's trash; returns the paths that went. */
    suspend fun trash(picked: List<MediaFile>): Pair<Set<String>, Int> {
        val p = open ?: return emptySet<String>() to picked.size
        val r = p.trash(picked.map { it.remote!!.id })
        return picked.filter { it.remote!!.id in r.done }.mapTo(HashSet()) { it.path } to r.failed
    }

    suspend fun restore(providerId: String, ids: List<String>): CloudResult =
        provider(providerId)?.restore(ids) ?: CloudResult(emptySet(), ids.size)

    /** After [gone] left the cloud: phone files whose last cloud copy went aren't "in the cloud too" any more. */
    fun phoneFilesLeft(s: CloudState, gone: Set<String>): List<MediaFile> {
        val goneIds = gone.mapNotNullTo(HashSet()) { files[it]?.id }
        val lost = phoneMatches.filter { m -> m.cloudIds.all { it in goneIds } }.mapTo(HashSet()) { it.file.path }
        return s.phoneFiles.filter { it.path !in lost }
    }

    /** After [gone] left the phone because the cloud has them too: those cloud copies are the only ones now, so they are no longer ticked. */
    fun sparingTwins(s: CloudState, gone: Set<String>): CloudState {
        val ids = phoneMatches.filter { it.file.path in gone }.flatMapTo(HashSet()) { it.cloudIds }
        if (ids.isEmpty()) return s
        val twins = files.filterValues { it.id in ids }.keys
        return s.copy(largeSelected = s.largeSelected - twins, screenshotsSelected = s.screenshotsSelected - twins)
    }

    /**
     * New numbers for Home and the trash note after a clean or an undo that put [trashed] bytes into the provider's
     * trash (negative: took them out). Counted here, not asked for: the provider's own figure lags behind, so right
     * after an undo it still has the files in the trash. The next scan brings the provider's figure.
     */
    fun afterChange(providerId: String, trashed: Long) {
        accountsAt[providerId] = System.currentTimeMillis()
        prefs.account(providerId)?.let { prefs.save(providerId, it.copy(trashed = (it.trashed + trashed).coerceAtLeast(0))) }
        if (open?.info?.id == providerId) prefs.setReclaimable(providerId, state().freeable)
        update { it.copy(cards = cards()) }
    }

    // ---- Similar photos ----

    /**
     * Photos to compare, newest first. Exact copies count once, as on the device. Left out: photos without a picture,
     * and those a synced computer or a code project counts on.
     */
    fun photosToCompare(): List<MediaFile> {
        val s = state()
        val extra = s.groups.flatMapTo(HashSet()) { g -> g.files.drop(1).map { it.path } }
        return files.values.filter { f ->
            f.file.kind == FileKind.IMAGE && f.file.remote?.thumbUrl != null && f.file.size >= SimilarPhotoScanner.MIN_BYTES &&
                f.file.path !in extra && !s.needed(f.file.path)
        }.map { it.file }.sortedByDescending { it.dateModified }
    }

    /** What a photo looks like, from the provider's small picture. The photo itself is never downloaded. */
    suspend fun signature(file: MediaFile): PhotoSignature? {
        val r = file.remote ?: return null
        val p = provider(r.provider) ?: return null
        val url = newPictures[file.path] ?: r.thumbUrl ?: return null
        val bytes = p.smallPicture(p.sizedImage(url, COMPARE_PX)) ?: try {
            // Picture addresses stop working after some hours.
            p.freshPicture(r.id)?.let { link ->
                newPictures[file.path] = link
                p.smallPicture(p.sizedImage(link, COMPARE_PX))
            }
        } catch (e: CloudException.Refused) {
            null
        } ?: return null
        return withContext(Dispatchers.Default) {
            val bmp = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@withContext null
            val f = files[file.path]
            // The provider gives the size as the camera saved it; the small picture is upright.
            val (w, h) = (f?.width ?: 0) to (f?.height ?: 0)
            val turned = w > 0 && h > 0 && (w > h) != (bmp.width > bmp.height)
            if (w <= 0 || h <= 0) SimilarPhotoScanner.signatureOf(bmp, 1, bmp.width, bmp.height)
            else SimilarPhotoScanner.signatureOf(bmp, 1, if (turned) h else w, if (turned) w else h)
        }
    }

    fun imageHeaders(url: String): Map<String, String> =
        providers.firstNotNullOfOrNull { p -> p.imageHeaders(url).ifEmpty { null } } ?: emptyMap()

    /** Address of a cloud file's picture at about [px] pixels; null when it has none. */
    fun picture(file: MediaFile, px: Int): String? {
        val r = file.remote ?: return null
        val url = (newPictures[file.path] ?: r.thumbUrl)?.let { provider(r.provider)?.sizedImage(it, px) } ?: return null
        // What follows # stays on the phone: it tells [renewPicture] which file this was.
        return "$url#${r.provider}:$px:${r.id}"
    }

    /** For an address from [picture] that no longer works: a new one, or null. Waits for the provider. */
    fun renewPicture(url: String): String? {
        val (id, px, file) = url.substringAfterLast('#', "").split(':', limit = 3).takeIf { it.size == 3 } ?: return null
        val p = provider(id) ?: return null
        return try {
            val link = runBlocking { p.freshPicture(file) } ?: return null
            newPictures["cloud:$id:$file"] = link
            p.sizedImage(link, px.toInt())
        } catch (e: Exception) {
            null // No picture then; the row still has its icon and name.
        }
    }

    fun nameOf(file: MediaFile): String? = file.remote?.let { provider(it.provider)?.info?.name }

    fun logProblem(where: String, e: Exception) {
        // Being offline or signed out isn't a bug; the rest is worth knowing about.
        val expected = e is CloudException.Offline || e is CloudException.NeedsSignIn
        val code = (e as? CloudException.Refused)?.let { "${it.code}_${it.reason}" } ?: (e as? CloudException.Busy)?.code?.toString()
        Telemetry.event("cloud_problem", "where" to where, "type" to e.javaClass.simpleName, "code" to code)
        if (!expected) Telemetry.error(where, e)
    }

    companion object {
        private const val ACCOUNT_AGAIN_MS = 10 * 60_000L
        /** Copies are shown early from this many files on, and at most this often. */
        const val SHOW_FROM = 2_000
        /** Longest side of the pictures photos are compared by: enough to judge sharpness, a few KB each. */
        private const val COMPARE_PX = 320
        private const val SHOW_EVERY_MS = 3_000L

        fun explain(info: CloudInfo, e: Exception): String = when (e) {
            is CloudException.Offline -> "You seem to be offline. Check your connection and try again."
            is CloudException.NeedsSignIn -> "Access to ${info.name} has ended. Try again to reconnect."
            is CloudException.Busy -> "${info.name} is busy right now. Try again in a minute."
            is CloudException.Refused -> "${info.name} didn't allow this (${e.code} ${e.reason})."
            else -> "Something went wrong. Please try again."
        }
    }
}
