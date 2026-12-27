package com.dpjha.cloneout.cloud.drive

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.dpjha.cloneout.cloud.CloudAccount
import com.dpjha.cloneout.cloud.CloudException
import com.dpjha.cloneout.cloud.CloudFile
import com.dpjha.cloneout.cloud.CloudInfo
import com.dpjha.cloneout.cloud.CloudProvider
import com.dpjha.cloneout.cloud.binWord
import com.dpjha.cloneout.cloud.CloudResult
import com.dpjha.cloneout.cloud.ConnectStep
import com.dpjha.cloneout.cloud.ScanProgress
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.ClearTokenRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.auth.api.identity.RevokeAccessRequest
import com.google.android.gms.common.api.ApiException
import com.google.android.gms.common.api.CommonStatusCodes
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.io.File
import java.security.MessageDigest
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** Google Drive, through the Google account on the phone. */
class DriveProvider(context: Context) : CloudProvider {

    override val info = CloudInfo(ID, "Google Drive", trashDays = 30, trashUrl = "https://drive.google.com/drive/trash",
        bin = binWord(), app = "com.google.android.apps.docs"
    )

    private val auth = DriveAuth(context)
    private val api = DriveApi(OkHttpClient(), auth)
    /** The last list, private to the app and never part of a backup. */
    private val saved = File(context.noBackupFilesDir, "$ID.list")

    override suspend fun connect(email: String?) = auth.authorize(email)
    override suspend fun finishConnect(data: Intent?) = auth.finish(data)
    override suspend fun disconnect(email: String) {
        saved.delete()
        auth.revoke(email)
    }

    override suspend fun account(): CloudAccount = api.account().also { auth.email = it.email }
    override suspend fun listFiles(fresh: Boolean, onProgress: ScanProgress): List<CloudFile> =
        api.listFiles(saved, auth.email.orEmpty(), fresh, onProgress)
    override suspend fun trash(ids: Collection<String>): CloudResult = api.setTrashed(ids, true)
    override suspend fun restore(ids: Collection<String>): CloudResult = api.setTrashed(ids, false)
    override suspend fun liveHashes(ids: Collection<String>) = api.liveHashes(ids)

    override fun localHash(file: File): String {
        val md = MessageDigest.getInstance("MD5")
        file.inputStream().use { input ->
            val buf = ByteArray(1 shl 16)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    override suspend fun smallPicture(url: String): ByteArray? {
        auth.token() // so that the headers have one that still works
        return api.picture(url, imageHeaders(url))
    }

    /** The access token only ever goes to Google's own picture servers. */
    override fun imageHeaders(url: String): Map<String, String> {
        val u = url.toHttpUrlOrNull() ?: return emptyMap()
        val google = u.isHttps && (u.host.endsWith(".googleusercontent.com") || u.host == "drive.google.com")
        val token = auth.current
        return if (google && token != null) mapOf("Authorization" to "Bearer $token") else emptyMap()
    }

    /** Drive's thumbnail addresses end in "=s220"; the number is the longest side. */
    override fun sizedImage(url: String, px: Int): String = url.replace(SIZE, "=s$px")

    override suspend fun freshPicture(id: String): String? = api.thumbnail(id)

    companion object {
        const val ID = "gdrive"
        /** See and trash the user's files. Google has to verify the app before everyone may be asked for it. */
        const val SCOPE = "https://www.googleapis.com/auth/drive"
        private val SIZE = Regex("=s\\d+$")
    }
}

/** Access to the user's Drive through Google Play services. Tokens stay in memory and last under an hour. */
private class DriveAuth(context: Context) : TokenSource {
    private val client = Identity.getAuthorizationClient(context)
    private val scopes = listOf(Scope(DriveProvider.SCOPE))
    private val lock = Mutex()

    @Volatile var email: String? = null
    @Volatile var current: String? = null
        private set
    private var fetchedAt = 0L

    suspend fun authorize(account: String?): ConnectStep {
        email = account
        return try {
            accept(request())
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.NETWORK_ERROR) throw CloudException.Offline(e)
            throw CloudException.Refused(e.statusCode, "play_services")
        }
    }

    fun finish(data: Intent?): ConnectStep = if (data == null) ConnectStep.Refused else try {
        accept(client.getAuthorizationResultFromIntent(data))
    } catch (e: ApiException) {
        when (e.statusCode) {
            CommonStatusCodes.CANCELED, CommonStatusCodes.SIGN_IN_REQUIRED -> ConnectStep.Refused
            CommonStatusCodes.NETWORK_ERROR -> throw CloudException.Offline(e)
            else -> throw CloudException.Refused(e.statusCode, "play_services")
        }
    }

    private suspend fun request(): AuthorizationResult {
        val b = AuthorizationRequest.builder().setRequestedScopes(scopes)
        email?.takeIf { it.isNotEmpty() }?.let { b.setAccount(Account(it, "com.google")) }
        return client.authorize(b.build()).await()
    }

    private fun accept(r: AuthorizationResult): ConnectStep {
        val screen = r.pendingIntent
        if (r.hasResolution() && screen != null) return ConnectStep.AskUser(screen)
        val token = r.accessToken
        // On Google's page the user can agree to sign in but leave the Drive box empty.
        if (token == null || DriveProvider.SCOPE !in r.grantedScopes) return ConnectStep.Refused
        current = token
        fetchedAt = System.currentTimeMillis()
        return ConnectStep.Connected
    }

    override suspend fun token(): String = lock.withLock {
        current?.takeIf { System.currentTimeMillis() - fetchedAt in 0 until TOKEN_MS }?.let { return it }
        try {
            if (accept(request()) != ConnectStep.Connected) throw CloudException.NeedsSignIn()
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.NETWORK_ERROR) throw CloudException.Offline(e)
            throw CloudException.NeedsSignIn(e)
        }
        current ?: throw CloudException.NeedsSignIn()
    }

    override suspend fun reject(token: String): Unit = lock.withLock {
        // Several requests can be turned down at once; only the first one throws the token away.
        if (current != token) return
        current = null
        try {
            client.clearToken(ClearTokenRequest.builder().setToken(token).build()).await()
        } catch (e: ApiException) {
            // The next request gets whatever Play services has.
        }
    }

    suspend fun revoke(account: String) {
        current = null
        email = null
        try {
            client.revokeAccess(
                RevokeAccessRequest.builder().setAccount(Account(account, "com.google")).setScopes(scopes).build()
            ).await()
        } catch (e: ApiException) {
            if (e.statusCode == CommonStatusCodes.NETWORK_ERROR) throw CloudException.Offline(e)
            throw CloudException.Refused(e.statusCode, "play_services")
        }
    }

    private companion object {
        /** Tokens last an hour; get a new one a little before. */
        const val TOKEN_MS = 50L * 60 * 1000
    }
}

private suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnCompleteListener { t ->
        if (!cont.isActive) return@addOnCompleteListener
        val e = t.exception
        when {
            e != null -> cont.resumeWithException(e)
            t.isCanceled -> cont.cancel()
            else -> @Suppress("UNCHECKED_CAST") cont.resume(t.result as T)
        }
    }
}
