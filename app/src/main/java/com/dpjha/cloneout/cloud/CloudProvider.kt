package com.dpjha.cloneout.cloud

import android.app.PendingIntent
import android.content.Intent
import com.dpjha.cloneout.data.MediaFile
import java.io.File
import java.io.IOException

/** What the app shows about a storage provider. Nothing outside the provider's own package knows more. */
data class CloudInfo(
    /** Short and stable: used in saved settings, file paths and analytics. Never change one that shipped. */
    val id: String,
    /** "Google Drive" */
    val name: String,
    /** Days the provider keeps trashed files before it deletes them. */
    val trashDays: Int,
    /** Where the user can empty the provider's trash. */
    val trashUrl: String,
    /** What the provider calls its trash where the user lives. */
    val bin: String = "trash",
    /** The provider's app: its icon is shown when it is installed. */
    val app: String? = null
)

data class CloudAccount(
    val email: String,
    val used: Long,
    /** Null when the account has no limit. */
    val total: Long?,
    /** Taken up by files in the provider's trash; they count until the trash is emptied. */
    val trashed: Long
) {
    val usedFraction: Float? get() = total?.takeIf { it > 0 }?.let { (used.toFloat() / it).coerceIn(0f, 1f) }
}

/** One of the user's own files in a cloud account. */
data class CloudFile(
    /** The file as every screen shows it; [MediaFile.remote] is set. */
    val file: MediaFile,
    /** The provider's checksum of the content; null when it has none (online documents). */
    val hash: String?,
    /** Other people can open it too: cleaning it would take it away from them. */
    val shared: Boolean = false,
    /** When it was put there (ms). */
    val created: Long = file.dateModified,
    /** A photo's own size in pixels; 0 when the provider doesn't say. */
    val width: Int = 0,
    val height: Int = 0,
    /** In a folder that a computer keeps in step with the cloud: cleaning it can remove it from that computer too. */
    val synced: Boolean = false
) {
    val id: String get() = file.remote!!.id
}

/** The outcome of asking for access. */
sealed class ConnectStep {
    object Connected : ConnectStep()
    /** The user has to agree first: show this, then hand the answer to [CloudProvider.finishConnect]. */
    class AskUser(val screen: PendingIntent) : ConnectStep()
    /** They said no, or left out the access the app needs. */
    object Refused : ConnectStep()
}

/** What happened to a batch of files. */
class CloudResult(val done: Set<String>, val failed: Int)

/** Why a provider call didn't work, in terms the app can explain. */
sealed class CloudException(message: String, cause: Throwable? = null) : IOException(message, cause) {
    /** Access ended (revoked, expired, account removed): connect again. */
    class NeedsSignIn(cause: Throwable? = null) : CloudException("needs sign-in", cause)
    class Offline(cause: Throwable? = null) : CloudException("offline", cause)
    /** The provider is limiting requests or having trouble, also after several tries. */
    class Busy(val code: Int) : CloudException("busy ($code)")
    /** The provider refused this request. [reason] is its own short code, never a file name. */
    class Refused(val code: Int, val reason: String) : CloudException("refused ($code $reason)")
}

/** Called while listing: how many files so far, and what they are. */
typealias ScanProgress = suspend (listed: Int, soFar: () -> List<CloudFile>) -> Unit

/**
 * A place in the cloud where the user keeps files. To add one: implement this in its own package and list it
 * in [CloudProviders]. Home, Settings, scanning, results, the free allowance and Undo then work for it as is.
 *
 * Everything runs between the phone and the provider; there is no server of ours in between.
 * Calls throw [CloudException] when they can't be done.
 */
interface CloudProvider {
    val info: CloudInfo

    /** Asks for access, silently when the user agreed before. [email] is the account used last time, if any. */
    suspend fun connect(email: String?): ConnectStep

    /** The answer to [ConnectStep.AskUser]. */
    suspend fun finishConnect(data: Intent?): ConnectStep

    /** Gives access back and forgets it on this phone. */
    suspend fun disconnect(email: String)

    suspend fun account(): CloudAccount

    /**
     * Every file the user owns that isn't in the trash. [onProgress] gets the number listed so far, and a way to
     * look at the files found up to then, only valid during that call. It leaves out files that can't be judged yet
     * (say, whether they are synced from a computer), and is empty when there is nothing worth showing early.
     * A provider may keep the list on the phone and only ask for what changed since, or go on with a list that was interrupted;
     * [fresh] starts over. [disconnect] removes what it kept.
     */
    suspend fun listFiles(fresh: Boolean, onProgress: ScanProgress): List<CloudFile>

    /** Moves files to the provider's trash. Files that couldn't be moved are counted, not thrown. */
    suspend fun trash(ids: Collection<String>): CloudResult

    /** Takes files back out of the trash. */
    suspend fun restore(ids: Collection<String>): CloudResult

    /**
     * Checksums of those of [ids] that still exist outside the trash. Asked right before cleaning, so a copy
     * that is meant to stay is known to be there. Throws if any of them can't be checked.
     */
    suspend fun liveHashes(ids: Collection<String>): Map<String, String?>

    /** The checksum of a file on the phone, computed the way this provider does ([CloudFile.hash]). */
    fun localHash(file: File): String

    /**
     * The small picture at [url] (see [sizedImage]), to compare photos without downloading them. Null when there is none.
     * Throws [CloudException] when the provider can't be reached.
     */
    suspend fun smallPicture(url: String): ByteArray?

    /** Extra request headers for loading a picture at [url]; empty for addresses that aren't the provider's. */
    fun imageHeaders(url: String): Map<String, String>

    /** The address of a picture at roughly [px] pixels. */
    fun sizedImage(url: String, px: Int): String

    /** A new picture address for a file whose old one stopped working; null when it has no picture. */
    suspend fun freshPicture(id: String): String?
}

/** Google's apps say "bin" in most of the world and "trash" in North America. */
internal fun binWord(country: String = java.util.Locale.getDefault().country): String =
    if (country.uppercase() in setOf("US", "CA", "PH", "")) "trash" else "bin"
