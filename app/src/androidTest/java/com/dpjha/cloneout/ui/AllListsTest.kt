package com.dpjha.cloneout.ui

import android.app.Application
import android.content.Context
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.swipe
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Phase
import com.dpjha.cloneout.type
import com.dpjha.cloneout.ResultsTab
import com.dpjha.cloneout.Tab
import com.dpjha.cloneout.billing.Entitlements
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.MediaIndex
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.SimilarPhoto
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.data.Trash
import com.dpjha.cloneout.ui.theme.AppTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/** Large files, WhatsApp, Screenshots, similar photos and Trash behave like every other list, with few files and with many. */
@RunWith(AndroidJUnit4::class)
class AllListsTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val restored = File(Environment.getExternalStorageDirectory(), "Download/CloneoutLists")
    private val trashed = File(Trash.dir, "Download/CloneoutLists")
    private lateinit var vm: MainViewModel

    /** What the phone's index answers for the tools. */
    private var listed: List<MediaFile> = emptyList()
    private val index = object : MediaIndex {
        override suspend fun scanFiles(minBytes: Long, kinds: Set<FileKind>) = emptyList<MediaFile>()
        override suspend fun toolFiles(tool: Tool) = listed
        override suspend fun isEmpty() = false
    }

    private fun forget() {
        listOf("entitlements", "pro_cache").forEach { app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        restored.deleteRecursively()
        trashed.deleteRecursively()
    }

    @Before
    fun setUp() {
        instr.uiAutomation.executeShellCommand("appops set --uid ${app.packageName} MANAGE_EXTERNAL_STORAGE allow").close()
        val end = System.currentTimeMillis() + 5_000
        while (!Environment.isExternalStorageManager() && System.currentTimeMillis() < end) Thread.sleep(50)
        forget()
    }

    @After
    fun tearDown() = forget()

    private fun start(pro: Boolean = false, access: StorageAccess = StorageAccess.MEDIA) {
        if (pro) Entitlements(app).isProCached = true
        rule.runOnUiThread {
            vm = MainViewModel(app, FakeStore(), index)
            vm.setAccess(access)
        }
        val actions = ProActions({}, {}, {}, {}, {}, {})
        rule.setContent {
            val state by vm.state.collectAsState()
            AppTheme(state.themeMode, state.dynamicColor) {
                Box(Modifier.fillMaxSize()) {
                    Surface(color = MaterialTheme.colorScheme.background) { MainScreen(state, vm, onScan = {}, pro = actions) }
                }
            }
        }
    }

    private fun list() = rule.onAllNodes(hasScrollToNodeAction()).onFirst()
    private fun scrollTo(what: SemanticsMatcher) { rule.waitForIdle(); list().performScrollToNode(what) }
    private fun scrollTo(text: String) = scrollTo(hasText(text))
    private fun tap(text: String) { scrollTo(text); rule.onNodeWithText(text).performClick(); rule.waitForIdle() }
    private fun shows(what: SemanticsMatcher) = rule.onAllNodes(what).fetchSemanticsNodes().isNotEmpty()

    private fun dragToEnd(last: SemanticsMatcher) {
        // The handle goes when the list has been still for a moment, and waiting for a busy page takes longer than that.
        rule.mainClock.autoAdvance = false
        list().performScrollToIndex(12)
        rule.mainClock.advanceTimeBy(100)
        rule.onNodeWithContentDescription("Scroll quickly").performTouchInput {
            swipe(center, center.copy(y = center.y + 10_000f), 500)
        }
        rule.mainClock.autoAdvance = true
        rule.waitForIdle()
        assertTrue("the last one is on screen", shows(last))
    }

    /**
     * One of many is ticked. The filter shows it alone, also after unticking; off, everything is back.
     * [first] is at the top of the whole list.
     */
    private fun filterAndBack(first: SemanticsMatcher, picked: SemanticsMatcher, count: String, untick: () -> Unit) {
        scrollTo(count)
        rule.onNodeWithContentDescription("Show only selected").performClick()
        rule.waitForIdle()
        rule.onAllNodes(first).assertCountEquals(0)
        scrollTo(picked)
        rule.runOnIdle(untick)
        rule.waitForIdle()
        assertTrue("doesn't jump away when unticked", shows(picked))
        scrollTo(hasContentDescription("Show all files"))
        rule.onNodeWithContentDescription("Show all files").performClick()
        scrollTo(first)
    }

    // ---- Large files, WhatsApp, Screenshots ----

    private fun files(tool: Tool, n: Int): List<MediaFile> {
        val folder = when (tool) {
            Tool.LARGE -> "/none/Movies"
            Tool.WHATSAPP -> "/none/WhatsApp/Media/WhatsApp Images"
            Tool.SCREENSHOTS -> "/none/Pictures/Screenshots"
        }
        // All of a different size: nothing to compare. Over the 100 MB that Large files starts with.
        return (1..n).map {
            MediaFile("$folder/pic$it.jpg", "pic$it.jpg", (200L shl 20) + it, FileKind.IMAGE, if (tool == Tool.WHATSAPP) 1_600_000_000_000L else System.currentTimeMillis(), folder)
        }
    }

    private fun open(tool: Tool, n: Int): List<MediaFile> {
        start()
        listed = files(tool, n)
        rule.runOnIdle { vm.openTool(tool) }
        // WhatsApp opens on its cards; the list is one of them.
        rule.waitUntil(20_000) { vm.state.value.run { !toolRunning && phase != Phase.SCANNING } }
        rule.runOnIdle { vm.showType(tool.type) }
        rule.waitForIdle()
        return listed
    }

    private fun toolWithMany(tool: Tool) {
        val all = open(tool, 1_500)
        // Old chat photos and all screenshots start ticked, other new pictures don't.
        if (tool != Tool.LARGE) { scrollTo("1,500 of 1,500 selected"); tap("Clear") }
        scrollTo("0 of 1,500 selected")
        tap("Select all")
        rule.runOnIdle { assertEquals(1_500, vm.state.value.toolSelected.size) }
        tap("Clear")
        rule.runOnIdle { assertTrue(vm.state.value.toolSelected.isEmpty()) }
        dragToEnd(hasContentDescription("pic1500.jpg"))
        val one = all[1_000]
        rule.runOnIdle { vm.toggleTool(one) }
        filterAndBack(hasContentDescription("pic1.jpg"), hasContentDescription(one.name), "1 of 1,500 selected") { vm.toggleTool(one) }
    }

    private fun toolWithFew(tool: Tool) {
        val all = open(tool, 3)
        rule.runOnIdle { vm.toggleTool(all[0]) }
        // Old chat photos and all screenshots start ticked: the tap unticks one.
        scrollTo(if (tool != Tool.LARGE) "2 of 3 selected" else "1 of 3 selected")
        rule.onNodeWithContentDescription("Show only selected").assertDoesNotExist()
        rule.onNodeWithContentDescription("Scroll quickly").assertDoesNotExist()
    }

    @Test fun largeFiles_many() = toolWithMany(Tool.LARGE)
    @Test fun largeFiles_few() = toolWithFew(Tool.LARGE)
    @Test fun whatsApp_many() = toolWithMany(Tool.WHATSAPP)
    @Test fun whatsApp_few() = toolWithFew(Tool.WHATSAPP)
    @Test fun screenshots_many() = toolWithMany(Tool.SCREENSHOTS)
    @Test fun screenshots_few() = toolWithFew(Tool.SCREENSHOTS)

    // ---- Similar photos ----

    private fun showSimilar(n: Int): List<SimilarGroup> {
        val groups = (1..n).map { g ->
            SimilarGroup((1..3).map { p ->
                val name = "g${g}p$p.jpg"
                SimilarPhoto(MediaFile("/none/DCIM/$name", name, 1_000_000L + g, FileKind.IMAGE, 1_700_000_000_000L, "/none/DCIM"), 4000, 3000)
            }, "Taken together")
        }
        rule.runOnIdle { vm.showResultsForTest(emptyList(), groups); vm.setResultsTab(ResultsTab.SIMILAR) }
        rule.waitForIdle()
        return groups
    }

    @Test
    fun similarPhotos_many() {
        start(pro = true)
        val groups = showSimilar(400)
        val best = groups.map { it.bestPath }.toSet()
        scrollTo("800 of 800 selected")
        tap("Clear")
        rule.runOnIdle { assertTrue(vm.state.value.similarSelected.isEmpty()) }
        tap("Select all")
        rule.runOnIdle {
            val on = vm.state.value.similarSelected
            assertEquals(800, on.size)
            assertTrue("the best of each stays", on.none { it in best })
        }
        dragToEnd(hasContentDescription("g400p1.jpg"))
        tap("Clear")
        val one = groups[300].photos[1].file
        rule.runOnIdle { vm.toggleSimilar(one) }
        filterAndBack(hasContentDescription("g1p1.jpg"), hasContentDescription(groups[300].best.file.name), "1 of 800 selected") {
            vm.toggleSimilar(one)
        }
    }

    @Test
    fun similarPhotos_few_andWithoutPro() {
        start()
        showSimilar(2)
        rule.onNodeWithContentDescription("Scroll quickly").assertDoesNotExist()
        rule.onNodeWithText("of 4 selected", substring = true).assertDoesNotExist()
        // Pro cleans these: no choice for all of them that then can't be used.
        showSimilar(40)
        list().performScrollToIndex(12)
        rule.onNodeWithContentDescription("Scroll quickly").assertExists()
        list().performScrollToIndex(0)
        rule.onAllNodes(hasText("Select all")).assertCountEquals(0)
        rule.onAllNodes(hasText("Clear")).assertCountEquals(0)
    }

    // ---- Trash ----

    /** Real files; the biggest is listed first. Returns how many there are in all. */
    private fun openTrash(n: Int): Int {
        trashed.mkdirs()
        (1..n).forEach { File(trashed, "old$it.txt").writeText("x".repeat(5_000 - it)) }
        start(access = StorageAccess.FULL)
        rule.runOnIdle { vm.setTab(Tab.TRASH) }
        rule.waitUntil(20_000) { vm.state.value.trashItems.count { it.name.startsWith("old") } == n }
        rule.waitForIdle()
        return vm.state.value.trashItems.size
    }

    @Test
    fun trash_many() {
        val total = openTrash(80)
        scrollTo("0 of $total selected")
        tap("Select all")
        rule.runOnIdle { assertEquals(total, vm.state.value.trashSelected.size) }
        tap("Clear")
        rule.runOnIdle { assertTrue(vm.state.value.trashSelected.isEmpty()) }
        dragToEnd(hasText(vm.state.value.trashItems.last().name))
        val one = vm.state.value.trashItems.first { it.name == "old60.txt" }
        rule.runOnIdle { vm.toggleTrashSelect(one.path) }
        filterAndBack(hasText("old1.txt"), hasText("old60.txt"), "1 of $total selected") { vm.toggleTrashSelect(one.path) }

        // Restoring what the filter shows brings the whole list back, not an empty one.
        rule.runOnIdle { vm.toggleTrashSelect(one.path) }
        scrollTo("1 of $total selected")
        rule.onNodeWithContentDescription("Show only selected").performClick()
        rule.runOnIdle { vm.restore(listOf(one.path)) }
        rule.waitUntil(20_000) { vm.state.value.trashItems.size == total - 1 }
        assertTrue(File(restored, "old60.txt").exists())
        scrollTo("old1.txt")
    }

    @Test
    fun trash_few() {
        val total = openTrash(3)
        rule.runOnIdle { vm.toggleTrashSelect(vm.state.value.trashItems.first().path) }
        scrollTo("1 of $total selected")
        rule.onNodeWithContentDescription("Show only selected").assertDoesNotExist()
        rule.onNodeWithContentDescription("Scroll quickly").assertDoesNotExist()
    }
}
