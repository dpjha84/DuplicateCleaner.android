package com.dpjha.cloneout.cloud

import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.MediaFile

/** A phone file whose exact content is also in the cloud, with the cloud files that hold it. */
class PhoneMatch(val file: MediaFile, val hash: String, val cloudIds: List<String>)

/** Finds what can be cleaned in a list of cloud files. Pure logic, the same for every provider. */
object CloudMatcher {
    const val LARGE_FLOOR = 50L shl 20
    const val MAX_LARGE = 500
    /** Smaller phone files aren't worth reading to compare. */
    const val PHONE_FLOOR = 100L * 1024

    /** One set of identical files: which one stays and why, and which are picked for cleaning. */
    class Match(val group: DuplicateGroup, val keeper: String, val reason: String, val preselected: Set<String>, val hash: String? = null)

    /** Identical files (same checksum and size). */
    fun duplicates(files: List<CloudFile>): List<Match> =
        files.filter { it.hash != null && it.file.size > 0 }
            .groupBy { it.hash to it.file.size }
            .values
            .filter { it.size > 1 }
            .map { match(it) }
            // What can go comes first; groups with nothing picked follow.
            .sortedWith(compareBy<Match> { it.preselected.isEmpty() }.thenByDescending { it.group.reclaimable })

    private fun match(same: List<CloudFile>): Match {
        // Best first: not synced (such a copy goes when the computer drops it), then shared with others, then the original name, then filed in a folder, then the oldest.
        val ranked = same.sortedWith(
            compareBy<CloudFile> { it.synced }
                .thenByDescending { it.shared }
                .thenBy { looksCopied(it.file.name) }
                .thenBy { atTop(it.file.folder) }
                .thenBy { it.created }
                .thenBy { it.id }
        )
        val keep = ranked.first()
        val rest = ranked.drop(1)
        // Programs and projects need the same file in several places, and the computer would lose it too.
        // Other people may be using a shared file. The user decides about both.
        val picked = rest.filter { !it.shared && !it.synced }.mapTo(HashSet()) { it.file.path }
        val reason = when {
            picked.isEmpty() && rest.any { it.synced } -> "Synced from a computer: nothing is picked for you"
            keep.shared && rest.any { !it.shared } -> "Keeps the one you share"
            !looksCopied(keep.file.name) && rest.all { looksCopied(it.file.name) } -> "Keeps the original name"
            !atTop(keep.file.folder) && rest.all { atTop(it.file.folder) } -> "Keeps the one in a folder"
            else -> "Keeps the oldest"
        }
        return Match(
            DuplicateGroup(keep.file.size, ranked.map { it.file }).withSharedKind(),
            keep.file.path,
            reason,
            picked,
            keep.hash
        )
    }

    private fun atTop(folder: String) = '/' !in folder

    private val COPY_NAME = Regex("""^copy( \d+)? of |[ _-]+copy( ?\(?\d+\)?)?(\.[^.]+)?$|\(\d+\)(\.[^.]+)?$""", RegexOption.IGNORE_CASE)

    /** "Copy of plan.pdf", "plan - Copy.pdf", "plan (1).pdf". */
    fun looksCopied(name: String): Boolean = COPY_NAME.containsMatchIn(name)

    /** The biggest files, biggest first. */
    fun large(files: List<CloudFile>): List<MediaFile> =
        files.filter { it.file.size >= LARGE_FLOOR }.sortedByDescending { it.file.size }.take(MAX_LARGE).map { it.file }

    /** Phone files that could be in the cloud too: some cloud file has exactly the same size. */
    fun phoneCandidates(phone: List<MediaFile>, cloud: List<CloudFile>): List<MediaFile> {
        val sizes = cloud.filter { it.hash != null }.mapTo(HashSet()) { it.file.size }
        return phone.filter { it.size >= PHONE_FLOOR && it.size in sizes }.sortedByDescending { it.size }
    }
}
