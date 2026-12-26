package com.dpjha.cloneout.cloud

import com.dpjha.cloneout.cloud.drive.DriveApi
import com.dpjha.cloneout.cloud.drive.TokenSource
import com.dpjha.cloneout.data.FileKind
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.concurrent.CopyOnWriteArrayList

/** The Drive calls against a local server that answers as Google documents it. */
class DriveApiTest {
    private val server = MockWebServer()
    private val seen = CopyOnWriteArrayList<RecordedRequest>()
    private val rejected = CopyOnWriteArrayList<String>()
    private val tokens = object : TokenSource {
        override suspend fun token() = "t${rejected.size}"
        override suspend fun reject(token: String) { rejected += token }
    }

    private fun api(answer: (RecordedRequest) -> MockResponse): DriveApi {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse { seen += request; return answer(request) }
        }
        server.start()
        return DriveApi(OkHttpClient(), tokens, server.url("/drive/v3/"), backoffMs = 1)
    }

    @After fun stop() = server.shutdown()

    private fun json(s: String) = MockResponse().setBody(s)
    private fun error(code: Int, reason: String) =
        MockResponse().setResponseCode(code).setBody("""{"error":{"code":$code,"errors":[{"reason":"$reason"}]}}""")

    private fun file(id: String, extra: String = "") =
        """{"id":"$id","name":"$id.jpg","mimeType":"image/jpeg","size":"2048","quotaBytesUsed":"2048","md5Checksum":"m",
           "createdTime":"2024-01-02T03:04:05.000Z","modifiedTime":"2024-01-02T03:04:05.000Z","parents":["root0"]$extra}"""

    private fun noChanges(r: RecordedRequest): MockResponse? = when {
        r.requestUrl!!.encodedPath.endsWith("/startPageToken") -> json("""{"startPageToken":"c1"}""")
        r.requestUrl!!.encodedPath.endsWith("/changes") -> json("""{"newStartPageToken":"c1","changes":[]}""")
        else -> null
    }

    @Test fun listsAllPagesAndNamesFolders() = runBlocking {
        val api = api { r ->
            when {
                noChanges(r) != null -> noChanges(r)!!
                r.requestUrl!!.encodedPath.endsWith("/files/root") -> json("""{"id":"root0"}""")
                " mimeType = " in r.requestUrl!!.queryParameter("q")!! -> if (r.requestUrl!!.queryParameter("pageToken") == null) json(
                    """{"nextPageToken":"f2","files":[{"id":"d2","name":"Goa","mimeType":"application/vnd.google-apps.folder","parents":["d1"]}]}"""
                ) else json("""{"files":[{"id":"d1","name":"Trips","mimeType":"application/vnd.google-apps.folder","parents":["root0"]}]}""")
                r.requestUrl!!.queryParameter("pageToken") == null -> json("""{"nextPageToken":"p2","files":[${file("a", ",\"imageMediaMetadata\":{\"width\":4000,\"height\":3000}")}]}""")
                else -> json(
                    """{"files":[${file("b").replace("\"root0\"", "\"d2\"")}, ${file("c").replace("\"root0\"", "\"elsewhere\"")}]}"""
                )
            }
        }
        val files = api.listFiles { _, _ -> }.associateBy { it.id }
        assertEquals(setOf("a", "b", "c"), files.keys)
        assertEquals("My Drive", files["a"]!!.file.folder)
        assertEquals("My Drive/Trips/Goa", files["b"]!!.file.folder)
        assertEquals("Shared folder", files["c"]!!.file.folder)
        assertEquals("m", files["a"]!!.hash)
        assertEquals(4000 to 3000, files["a"]!!.width to files["a"]!!.height)
        assertEquals(0, files["b"]!!.width)
        assertEquals(FileKind.IMAGE, files["a"]!!.file.kind)
        assertEquals(1704164645000L, files["a"]!!.created)
        val q = seen.first { it.requestUrl!!.queryParameter("q") != null }.requestUrl!!
        assertTrue("only the user's own", q.queryParameter("q")!!.startsWith("'me' in owners and trashed = false"))
        assertEquals("Bearer t0", seen.first().getHeader("Authorization"))
    }

    @Test fun leavesOutWhatFreesNothingOrCantGo() = runBlocking {
        val api = api { r ->
            noChanges(r) ?: if (r.requestUrl!!.encodedPath.endsWith("/files/root")) json("""{"id":"root0"}""")
            else if (" mimeType = " in r.requestUrl!!.queryParameter("q")!!) json("""{"files":[]}""")
            else json(
                """{"files":[${file("ok")},${file("free").replace("\"quotaBytesUsed\":\"2048\"", "\"quotaBytesUsed\":\"0\"")},
                   ${file("locked", ""","capabilities":{"canTrash":false}""")},{"id":"s","name":"link","mimeType":"application/vnd.google-apps.shortcut"}]}"""
            )
        }
        assertEquals(listOf("ok"), api.listFiles { _, _ -> }.map { it.id })
    }

    @Test fun trashesOneByOneAndReportsWhatFailed() = runBlocking {
        val api = api { r -> if (r.path!!.contains("/files/bad")) error(403, "insufficientFilePermissions") else json("""{"id":"x","trashed":true}""") }
        val r = api.setTrashed(listOf("a", "bad", "b"), true)
        assertEquals(setOf("a", "b"), r.done)
        assertEquals(1, r.failed)
        assertTrue(seen.all { it.method == "PATCH" && it.body.clone().readUtf8() == """{"trashed":true}""" })
    }

    @Test fun smallPicture_waitsWhenDriveIsLimiting_nullWhenTheAddressIsOld() = runBlocking {
        var busy = 2
        val api = api { r ->
            if (r.path!!.startsWith("/old")) MockResponse().setResponseCode(403)
            else if (busy-- > 0) MockResponse().setResponseCode(429) else MockResponse().setBody("pic")
        }
        assertEquals("pic", String(api.picture(server.url("/p").toString(), mapOf("Authorization" to "Bearer x"))!!))
        assertEquals(3, seen.size)
        assertEquals("Bearer x", seen.last().getHeader("Authorization"))
        assertEquals(null, api.picture(server.url("/old").toString(), emptyMap()))
    }

    @Test fun waitsWhenDriveIsLimiting() = runBlocking {
        val api = api { if (seen.size < 3) error(403, "userRateLimitExceeded") else json("""{"id":"a"}""") }
        assertEquals(setOf("a"), api.setTrashed(listOf("a"), true).done)
        assertEquals(3, seen.size)
    }

    @Test fun oldTokenIsReplacedOnce() = runBlocking {
        val api = api { if (it.getHeader("Authorization") == "Bearer t0") error(401, "authError") else json("""{"storageQuota":{"usage":"5"},"user":{"emailAddress":"a@b.c"}}""") }
        val a = api.account()
        assertEquals("a@b.c", a.email)
        assertEquals(5L, a.used)
        assertNull("no limit", a.total)
        assertEquals(listOf("t0"), rejected)
    }

    @Test fun accessThatEndedAsksToSignInAgain() = runBlocking {
        val api = api { error(401, "authError") }
        try { api.account(); fail() } catch (e: CloudException.NeedsSignIn) { }
        assertEquals("one retry, no loop", 2, seen.size)
    }

    @Test fun trashedDeletedAndChangedFilesArentLive() = runBlocking {
        val api = api { r ->
            when {
                r.path!!.contains("/files/there") -> json("""{"id":"there","trashed":false,"md5Checksum":"m"}""")
                r.path!!.contains("/files/trashed") -> json("""{"id":"trashed","trashed":true,"md5Checksum":"m"}""")
                else -> error(404, "notFound")
            }
        }
        assertEquals(mapOf<String, String?>("there" to "m"), api.liveHashes(listOf("there", "trashed", "gone")))
    }

    @Test fun aFileThatCantBeCheckedStopsTheClean() = runBlocking {
        val api = api { error(500, "backendError") }
        try { api.liveHashes(listOf("a")); fail() } catch (e: CloudException.Busy) { }
    }
}
