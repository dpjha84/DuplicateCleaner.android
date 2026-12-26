package com.dpjha.cloneout.ui

import android.app.Application
import android.os.SystemClock
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Phase
import com.dpjha.cloneout.RELIST_TRIES
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.MediaIndex
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.Tool
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * Photos & videos mode, when Android's index lists nothing at first (seen once on Android 13, right after access
 * was given): the scan asks again before it says "Nothing to clean", and lists that are rightly empty don't wait.
 */
@RunWith(AndroidJUnit4::class)
class EmptyIndexTest {
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val app: Application = ApplicationProvider.getApplicationContext()
    private val dir = File(app.cacheDir, "empty-index")
    private lateinit var vm: MainViewModel
    private lateinit var photos: List<MediaFile>

    /** Lists nothing for the first [emptyAnswers] listings, then [then]. */
    private inner class Index(val emptyAnswers: Int, val then: List<MediaFile>, val hasOtherPhotos: Boolean = false) : MediaIndex {
        @Volatile var listings = 0
        /** Listings up to the last one for a duplicate scan. After it, the lists are counted. */
        @Volatile var scans = 0
        @Volatile var phaseAtLast: Phase? = null
        private fun answer(): List<MediaFile> {
            if (scans == 0 || listings < emptyAnswers) phaseAtLast = vm.state.value.phase
            return if (listings++ < emptyAnswers) emptyList() else then
        }
        override suspend fun scanFiles(minBytes: Long, kinds: Set<FileKind>) = answer().also { scans = listings }
        override suspend fun toolFiles(tool: Tool) = answer()
        override suspend fun isEmpty() = !hasOtherPhotos && listings < emptyAnswers
    }

    @Before
    fun setUp() {
        photos = listOf("a", "b").map { d ->
            val f = File(dir, "$d/same.png").apply { parentFile!!.mkdirs(); writeText("the same bytes") }
            MediaFile(f.absolutePath, f.name, f.length(), FileKind.IMAGE, 1_700_000_000_000L, d)
        }
    }

    @After
    fun tearDown() {
        instr.runOnMainSync { vm.cancelScan() }
        dir.deleteRecursively()
    }

    private fun start(index: MediaIndex) = instr.runOnMainSync {
        vm = MainViewModel(app, FakeStore(), index)
        vm.setAccess(StorageAccess.MEDIA)
    }

    /** Runs [action] and returns how long it took until [done]. */
    private fun time(action: () -> Unit, done: () -> Boolean): Long {
        val from = SystemClock.elapsedRealtime()
        instr.runOnMainSync(action)
        while (!done()) {
            check(SystemClock.elapsedRealtime() - from < 20_000) { "didn't finish: ${vm.state.value.phase}" }
            Thread.sleep(20)
        }
        return SystemClock.elapsedRealtime() - from
    }

    private fun scan() = time({ vm.startScan() }) { vm.state.value.phase == Phase.RESULTS }
    private fun open(tool: Tool) = time({ vm.openTool(tool) }) { vm.state.value.run { !toolRunning && phase != Phase.SCANNING } }

    @Test
    fun scan_asksAgainWhenNothingIsListedAtFirst() {
        val index = Index(emptyAnswers = 2, then = photos)
        start(index)
        scan()
        assertEquals("the duplicates are found", 1, vm.state.value.groups.size)
        assertEquals("still the scanning screen while asking again", Phase.SCANNING, index.phaseAtLast)
        assertEquals(3, index.scans)
    }

    @Test
    fun scan_acceptsAnEmptyPhoneAfterAShortWait() {
        val index = Index(emptyAnswers = Int.MAX_VALUE, then = photos)
        start(index)
        val took = scan()
        assertEquals(0, vm.state.value.groups.size)
        assertEquals(1 + RELIST_TRIES, index.scans)
        assertTrue("took $took ms", took < 8_000)
    }

    @Test
    fun list_asksAgainWhenTheIndexShowsNothingAtAll() {
        start(Index(emptyAnswers = 2, then = photos))
        open(Tool.SCREENSHOTS)
        assertEquals(photos, vm.state.value.toolFiles)
    }

    @Test
    fun list_thatIsRightlyEmpty_doesNotWait() {
        val index = Index(emptyAnswers = Int.MAX_VALUE, then = photos, hasOtherPhotos = true)
        start(index)
        open(Tool.WHATSAPP)
        assertEquals("one more look, no waiting", 2, index.listings)
        open(Tool.WHATSAPP)
        assertEquals("then a single look per open", 3, index.listings)
    }

    @Test
    fun lists_onAPhoneWithoutPhotos_waitOnlyOnce() {
        val index = Index(emptyAnswers = Int.MAX_VALUE, then = photos)
        start(index)
        open(Tool.LARGE)
        val first = index.listings
        open(Tool.LARGE)
        assertEquals(first + 1, index.listings)
    }
}
