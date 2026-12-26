package com.dpjha.cloneout.cloud

import com.dpjha.cloneout.cloud.drive.DriveApi
import com.dpjha.cloneout.cloud.drive.TokenSource
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** A second scan only asks for what changed, and an interrupted one goes on. Against a small stand-in for Drive. */
class DriveListingTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = MockWebServer()
    private val lists = CopyOnWriteArrayList<String>() // page tokens of files.list calls
    private val saved by lazy { File(tmp.root, "list") }

    /** files.list answers by page token; "" is the first page. */
    private val pages = HashMap<String, String>()
    private var changes = ""
    private var brokenPage: String? = null
    private var expired = false
    /** Folders or files answer later than the other: they are asked for side by side. */
    private var foldersTake = 0L
    private var filesTake = 0L

    private val api by lazy {
        DriveApi(OkHttpClient(), object : TokenSource {
            override suspend fun token() = "t"
            override suspend fun reject(token: String) = Unit
        }, server.url("/drive/v3/"), backoffMs = 1)
    }

    @Before fun start() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val u = request.requestUrl!!
                val token = u.queryParameter("pageToken").orEmpty()
                val body = when (u.encodedPath.substringAfter("/v3/")) {
                    "files/root" -> """{"id":"root0"}"""
                    "changes/startPageToken" -> """{"startPageToken":"c1"}"""
                    "changes" -> {
                        if (expired) { expired = false; return error(410) }
                        """{"newStartPageToken":"c2","changes":[$changes]}"""
                    }
                    "files" -> if (" mimeType = " in u.queryParameter("q")!!) only(folders = true, pages.values) else {
                        assertEquals("biggest first", "quotaBytesUsed desc", u.queryParameter("orderBy"))
                        lists += token
                        if (token == brokenPage) return error(500)
                        only(folders = false, listOf(pages.getValue(token)))
                    }
                    else -> return error(404)
                }
                val wait = u.queryParameter("q")?.let { if (" mimeType = " in it) foldersTake else filesTake } ?: 0L
                return MockResponse().setBody(body).setHeadersDelay(wait, TimeUnit.MILLISECONDS)
            }
        }
        server.start()
        pages[""] = """{"nextPageToken":"p2","files":[${folder("d1", "Trips")},${file("a")},${file("b", "d1")}]}"""
        pages["p2"] = """{"files":[${file("c", "d1")}]}"""
    }

    /** Drive's answer when asked for only the folders in [from], or for everything else. */
    private fun only(folders: Boolean, from: Collection<String>): String {
        val out = JSONObject().put("files", JSONArray())
        from.map { JSONObject(it) }.forEach { page ->
            if (!folders && page.has("nextPageToken")) out.put("nextPageToken", page.getString("nextPageToken"))
            val files = page.getJSONArray("files")
            for (i in 0 until files.length()) files.getJSONObject(i).let { f ->
                if (f.getString("mimeType").endsWith(".folder") == folders) out.getJSONArray("files").put(f)
            }
        }
        return out.toString()
    }

    @After fun stop() = server.shutdown()

    private fun error(code: Int) = MockResponse().setResponseCode(code).setBody("""{"error":{"errors":[{"reason":"x"}]}}""")
    private fun file(id: String, parent: String = "root0", extra: String = "") =
        """{"id":"$id","name":"$id é.jpg","mimeType":"image/jpeg","size":"2048","quotaBytesUsed":"2048","md5Checksum":"m",
           "createdTime":"2024-01-02T03:04:05.000Z","modifiedTime":"2024-01-02T03:04:05.000Z","parents":["$parent"],
           "thumbnailLink":"https://x/t=s220"$extra}"""
    private fun folder(id: String, name: String, created: String = "2024-01-01T00:00:00.000Z", extra: String = "") =
        """{"id":"$id","name":"$name","mimeType":"application/vnd.google-apps.folder","parents":["root0"],"createdTime":"$created"$extra}"""
    private fun change(id: String, file: String) = """{"changeType":"file","removed":false,"fileId":"$id","file":$file}"""

    private fun scan(account: String = "me", fresh: Boolean = false) = runBlocking { api.listFiles(saved, account, fresh) { _, soFar -> early += soFar().ids() } }
    /** What could be shown after each page. */
    private val early = ArrayList<Set<String>>()
    private fun List<CloudFile>.ids() = map { it.id }.toSet()

    @Test fun nothingChanged_sameResultWithoutListingAgain() {
        val first = scan()
        assertEquals(setOf("a", "b", "c"), first.ids())
        lists.clear()
        assertEquals(first, scan())
        assertTrue("no file list was asked for: $lists", lists.isEmpty())
    }

    @Test fun whileListing_ownFilesAreShownAtOnce_syncedOnesNever() {
        pages[""] = """{"nextPageToken":"p2","files":[${file("a")},${file("b", "d1")},${file("c", "sub")}]}"""
        pages["p2"] = """{"nextPageToken":"p3","files":[${folder("d1", "Trips")},${folder("sub", "code").replace("root0", "pc")}]}"""
        pages["p3"] = """{"files":[{"id":"pc","name":"My Laptop","mimeType":"application/vnd.google-apps.folder"}]}"""
        filesTake = 400
        val all = scan().associateBy { it.id }
        assertEquals("whatever page its folder would be on", listOf(setOf("a", "b"), setOf("a", "b"), emptySet()), early)
        assertTrue(all.getValue("c").synced)
    }

    @Test fun foldersThatTakeLonger_nothingIsShownUntilTheyAreKnown_theResultIsTheSame() {
        foldersTake = 600
        val files = scan().associateBy { it.id }
        assertTrue("$early", early.all { it.isEmpty() })
        assertEquals("My Drive/Trips", files.getValue("b").file.folder)
        assertEquals(files.values.toList(), scan())
    }

    @Test fun bringingAFinishedListUpToDate_showsNothingEarly() {
        scan(); early.clear()
        scan()
        assertTrue("could be out of date: $early", early.all { it.isEmpty() })
    }

    @Test fun changesAreApplied() {
        scan(); lists.clear()
        changes = listOf(
            change("a", file("a", extra = ""","trashed":true""")),
            """{"changeType":"file","removed":true,"fileId":"b"}""",
            change("c", file("c", "root0")),
            change("n", file("n", "d1")),
            change("theirs", file("theirs", extra = ""","ownedByMe":false"""))
        ).joinToString(",")
        val now = scan().associateBy { it.id }
        assertEquals(setOf("c", "n"), now.keys)
        assertEquals("moved", "My Drive", now["c"]!!.file.folder)
        assertEquals("My Drive/Trips", now["n"]!!.file.folder)
        assertTrue(lists.isEmpty())
    }

    @Test fun aFolderWithoutAParentIsAComputer_alsoAfterSaving() {
        pages["p2"] = """{"files":[${file("c", "sub")},${folder("sub", "code").replace("root0", "pc")},${file("x", "unknown")},
            {"id":"pc","name":"My Laptop","mimeType":"application/vnd.google-apps.folder"}]}"""
        repeat(2) {
            val files = scan().associateBy { it.id }
            assertEquals(setOf("c"), files.values.filter { it.synced }.map { it.id }.toSet())
            assertEquals("Google Drive/My Laptop/code", files["c"]!!.file.folder)
        }
    }

    @Test fun filesInATrashedFolderGoWithIt() {
        scan(); lists.clear()
        changes = change("d1", folder("d1", "Trips", extra = ""","trashed":true"""))
        assertEquals(setOf("a"), scan().ids())
        assertTrue(lists.isEmpty())
    }

    @Test fun aFolderBackFromTheTrashMeansListingAgain_aNewOneDoesnt() {
        scan(); lists.clear()
        changes = change("new", folder("new", "New", created = "2999-01-01T00:00:00.000Z"))
        scan()
        assertTrue(lists.isEmpty())
        changes = change("old", folder("old", "Old"))
        assertEquals(setOf("a", "b", "c"), scan().ids())
        assertEquals(listOf("", "p2"), lists)
    }

    @Test fun anInterruptedScanGoesOnWhereItStopped() {
        brokenPage = "p2"
        try { scan(); fail() } catch (e: CloudException.Busy) { }
        brokenPage = null
        lists.clear()
        val files = scan()
        assertEquals(setOf("a", "b", "c"), files.ids())
        assertEquals("only the page that was missing", listOf("p2"), lists)
        assertEquals("My Drive/Trips", files.first { it.id == "c" }.file.folder)
    }

    @Test fun startsOverWhenAsked_forAnotherAccount_whenExpired_andWhenDamaged() {
        val all = listOf("", "p2")
        scan(); lists.clear()
        scan(fresh = true); assertEquals(all, lists); lists.clear()
        scan("someone else"); assertEquals(all, lists); lists.clear()
        expired = true
        scan("someone else"); assertEquals(all, lists); lists.clear()
        saved.writeBytes(saved.readBytes().copyOf(60))
        assertEquals(setOf("a", "b", "c"), scan("someone else").ids()); assertEquals(all, lists)
    }
}
