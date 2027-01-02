package com.dpjha.cloneout.cloud

import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.TickRules
import com.dpjha.cloneout.SelectionSummary
import com.dpjha.cloneout.junk
import com.dpjha.cloneout.tickedAfter
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.MediaFile

/** A provider on Home and in Settings. */
data class CloudCard(
    val info: CloudInfo,
    /** Null until connected. */
    val account: CloudAccount? = null,
    /** Extra copies found by the last scan; null = not scanned yet. */
    val reclaimable: Long? = null
)

enum class CloudPhase { CONNECTING, SCANNING, READY, FAILED }

/** The tabs of a provider, in order. [type] is the clean type every storage shares. */
enum class CloudSection(val type: CleanType) {
    /** The same file more than once in the cloud. */
    DUPLICATES(CleanType.DUPLICATES),
    /** Compared by the provider's small pictures, when opened; the groups are in UiState, as for the device. */
    SIMILAR(CleanType.SIMILAR),
    SCREENSHOTS(CleanType.SCREENSHOTS),
    LARGE(CleanType.LARGE),
    /** Files on the phone that are in the cloud too. */
    PHONE(CleanType.ON_DEVICE);

    /** One of each group stays, so a clean can't take the only one unless picked by hand. */
    val keepsOne: Boolean get() = this == DUPLICATES || this == SIMILAR
}

enum class PhoneCheck { NOT_YET, RUNNING, DONE }

/** Everything about cloud storage on screen. One provider is open at a time. */
data class CloudState(
    val cards: List<CloudCard> = emptyList(),
    /** What the user wants ticked in the lists (the same as on the device). */
    val rules: TickRules = TickRules(),
    val open: CloudInfo? = null,
    val phase: CloudPhase = CloudPhase.CONNECTING,
    val listed: Int = 0,
    /** Why it stopped (phase FAILED). */
    val problem: String? = null,
    val section: CloudSection = CloudSection.DUPLICATES,
    val groups: List<DuplicateGroup> = emptyList(),
    /** Why the kept copy stays, by the path of the file it is about. */
    val reasons: Map<String, String> = emptyMap(),
    /** What was picked at first, for "Keep one". */
    val suggested: Set<String> = emptySet(),
    val shared: Set<String> = emptySet(),
    /** Files a computer keeps in step with the cloud (see [CloudFile.synced]). Never picked for the user. */
    val synced: Set<String> = emptySet(),
    /** Files in code projects (see [CloudMatcher.projectFiles]). Never picked for the user either. */
    val projects: Set<String> = emptySet(),
    /** The groups that are only there because of synced or project files are folded into one row until opened. */
    val showSynced: Boolean = false,
    val large: List<MediaFile> = emptyList(),
    /** Ticked files of Duplicates and Large files, by path. Each section only cleans what it shows. */
    val selected: Set<String> = emptySet(),
    /** Files the user ticked or unticked themself. While scanning, their groups stay as they left them. */
    val touched: Set<String> = emptySet(),
    val largeSelected: Set<String> = emptySet(),
    val screenshots: List<MediaFile> = emptyList(),
    val screenshotsSelected: Set<String> = emptySet(),
    val phoneCheck: PhoneCheck = PhoneCheck.NOT_YET,
    /** 0..1 while the phone is being compared. */
    val phoneProgress: Float = 0f,
    val phoneFiles: List<MediaFile> = emptyList(),
    val phoneSelected: Set<String> = emptySet()
) {
    val account: CloudAccount? get() = cards.firstOrNull { it.info.id == open?.id }?.account

    /** Copies found so far are on screen, but the scan isn't done. */
    val previewing: Boolean get() = phase == CloudPhase.SCANNING && groups.isNotEmpty()

    /** Only a finished scan knows which copy is best to keep. */
    val canClean: Boolean get() = phase == CloudPhase.READY

    /** The groups as the scan sees them now. What the user already decided stays. */
    fun withMatches(matches: List<CloudMatcher.Match>): CloudState {
        val before = HashMap<String, DuplicateGroup>()
        groups.forEach { g -> if (g.files.any { it.path in touched }) g.files.forEach { before[it.path] = g } }
        val picked = HashSet<String>()
        for (m in matches) {
            val paths = m.group.files.map { it.path }
            val old = paths.firstNotNullOfOrNull { before[it] }
            val mine = paths.filter { it in selected }
            // What was to stay has gone from the cloud meanwhile: never turn that into cleaning every copy.
            val lostKeeper = old != null && mine.size == paths.size && old.files.any { it.path !in selected }
            picked += if (old == null || lostKeeper) m.preselected else mine
        }
        return copy(
            groups = matches.map { it.group },
            reasons = matches.associate { it.keeper to it.reason },
            suggested = matches.flatMapTo(HashSet()) { it.preselected },
            selected = picked
        )
    }

    /** The plain list of the open section; empty for Duplicates. */
    val list: List<MediaFile>
        get() = when (section) {
            CloudSection.DUPLICATES, CloudSection.SIMILAR -> emptyList()
            CloudSection.SCREENSHOTS -> screenshots
            CloudSection.LARGE -> large
            CloudSection.PHONE -> phoneFiles
        }
    val listSelected: Set<String>
        get() = when (section) {
            CloudSection.DUPLICATES, CloudSection.SIMILAR -> emptySet()
            CloudSection.SCREENSHOTS -> screenshotsSelected
            CloudSection.LARGE -> largeSelected
            CloudSection.PHONE -> phoneSelected
        }

    fun withListSelected(paths: Set<String>): CloudState = when (section) {
        CloudSection.DUPLICATES, CloudSection.SIMILAR -> this
        CloudSection.SCREENSHOTS -> copy(screenshotsSelected = paths)
        CloudSection.LARGE -> copy(largeSelected = paths)
        CloudSection.PHONE -> copy(phoneSelected = paths)
    }

    /** What Clean up acts on in the open section (similar photos are in UiState). */
    fun summary(): SelectionSummary {
        if (section != CloudSection.DUPLICATES) {
            val files = list.filter { it.path in listSelected }
            return SelectionSummary(files, files.sumOf { it.size }, 0)
        }
        val files = groups.flatMap { g -> g.files.filter { it.path in selected } }
        return SelectionSummary(files, files.sumOf { it.size }, emptied(selected))
    }

    /** What the extra copies take up, without files synced from a computer or in code projects. */
    val freeable: Long get() = groups.filter { !it.unknownType }.sumOf { it.size * extras(it) }

    /** Copies in [g] beyond the first, without the synced ones and those in code projects. */
    fun extras(g: DuplicateGroup): Int = (g.files.count { !needed(it.path) } - 1).coerceAtLeast(0)

    /** Something else counts on this copy: a synced computer or a code project. */
    fun needed(path: String): Boolean = path in synced || path in projects

    /** What the scan picked and is still there. */
    fun picks(): Set<String> = groups.flatMapTo(HashSet()) { g -> g.files.filter { it.path in suggested }.map { it.path } }

    /** Groups with extra copies of the user's own, and the ones that only repeat because of a synced computer or a code project. */
    fun splitGroups(): Pair<List<DuplicateGroup>, List<DuplicateGroup>> = groups.partition { extras(it) > 0 }

    /** What is likely junk in a plain list. Never what others, a computer or a project count on. */
    fun junkIn(type: CleanType, files: List<MediaFile>): Set<String> = type.junk(files, rules, groups, selected, shared + synced + projects)

    fun withRules(rules: TickRules): CloudState {
        val next = copy(rules = rules)
        fun again(type: CleanType, files: List<MediaFile>, ticked: Set<String>): Set<String> {
            val before = junkIn(type, files)
            val after = next.junkIn(type, files)
            return ticked - (before - after) + (after - before)
        }
        return next.copy(
            largeSelected = again(CleanType.LARGE, large, largeSelected),
            screenshotsSelected = again(CleanType.SCREENSHOTS, screenshots, screenshotsSelected)
        )
    }

    /** A few words about a file that make a difference when choosing. */
    fun noteOn(file: MediaFile): String? = when (file.path) {
        in synced -> "Synced from a computer"
        in projects -> "In a code project"
        in shared -> "Shared with others"
        else -> null
    }

    /** Groups that would lose every copy. */
    fun emptied(paths: Set<String>): Int = groups.count { g -> g.files.all { it.path in paths } }

    /** The lists after [gone] were cleaned. */
    fun without(gone: Set<String>): CloudState = copy(
        groups = groups.map { g -> g.copy(files = g.files.filter { it.path !in gone }) }.filter { it.files.size > 1 },
        selected = selected - gone,
        large = large.filter { it.path !in gone },
        largeSelected = CleanType.LARGE.tickedAfter(gone, largeSelected, groups),
        screenshots = screenshots.filter { it.path !in gone },
        screenshotsSelected = CleanType.SCREENSHOTS.tickedAfter(gone, screenshotsSelected, groups),
        phoneFiles = phoneFiles.filter { it.path !in gone },
        phoneSelected = phoneSelected - gone
    )

    /** Closed again; only the cards stay. */
    fun closed(): CloudState = CloudState(cards = cards, rules = rules)
}
