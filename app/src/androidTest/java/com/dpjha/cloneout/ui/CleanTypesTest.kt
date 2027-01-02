package com.dpjha.cloneout.ui

import androidx.compose.ui.test.onNodeWithContentDescription
import android.app.Application
import android.content.Context
import android.graphics.BitmapFactory
import android.os.Environment
import androidx.activity.ComponentActivity
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.waitUntilAtLeastOneExists
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Phase
import com.dpjha.cloneout.Place
import com.dpjha.cloneout.billing.Entitlements
import com.dpjha.cloneout.data.CleanMode
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.MediaIndex
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.data.Trash
import com.dpjha.cloneout.ui.theme.AppTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.unit.Density
import java.io.File

/** One storage, one card per clean type: the scan ends with the cards, each opens its own page, and Back returns to them. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CleanTypesTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val root = Environment.getExternalStorageDirectory()
    private val dir = File(root, "Download/CloneoutTypes")
    private lateinit var vm: MainViewModel
    private var scanned: List<MediaFile> = emptyList()
    private var shots: List<MediaFile> = emptyList()
    private var whatsApp: List<MediaFile> = emptyList()
    private var large: List<MediaFile> = emptyList()

    private val index = object : MediaIndex {
        override suspend fun scanFiles(minBytes: Long, kinds: Set<FileKind>) = scanned
        override suspend fun toolFiles(tool: Tool) = when (tool) {
            Tool.SCREENSHOTS -> shots
            Tool.WHATSAPP -> whatsApp
            Tool.LARGE -> large
        }
        override suspend fun isEmpty() = false
    }

    private fun reset() {
        listOf("entitlements", "pro_cache").forEach { app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit() }
        dir.deleteRecursively()
        File(Trash.dir, "Download/CloneoutTypes").deleteRecursively()
    }

    @Before
    fun setUp() {
        InstrumentationRegistry.getInstrumentation().uiAutomation
            .executeShellCommand("appops set --uid ${app.packageName} MANAGE_EXTERNAL_STORAGE allow").close()
        val end = System.currentTimeMillis() + 5_000
        while (!Environment.isExternalStorageManager() && System.currentTimeMillis() < end) Thread.sleep(50)
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("notif_asked", true).remove("kinds").remove("kinds_2")
            .remove("tick_screenshot_days").remove("tick_video_days").commit()
        reset()
    }

    @After
    fun tearDown() = reset()

    /** The lists come from [index] in photos & videos mode; with full access files can be moved to the app's Trash. */
    private fun start(pro: Boolean = false, fontScale: Float = 1f) {
        Entitlements(app).isProCached = pro
        rule.runOnUiThread {
            vm = MainViewModel(app, FakeStore(), index)
            vm.setAccess(StorageAccess.MEDIA)
            vm.setCleanMode(CleanMode.TRASH)
        }
        val actions = ProActions({}, {}, {}, {}, {}, {})
        rule.setContent {
            val state by vm.state.collectAsState()
            CompositionLocalProvider(LocalDensity provides Density(LocalDensity.current.density, fontScale)) {
                AppTheme(state.themeMode, state.dynamicColor) {
                    Box(Modifier.fillMaxSize()) {
                        Surface(color = MaterialTheme.colorScheme.background) { MainScreen(state, vm, onScan = {}, pro = actions) }
                    }
                }
            }
        }
    }

    private fun file(name: String, bytes: ByteArray, folder: String = "Photos", modified: Long = 1_600_000_000_000L): MediaFile {
        val f = File(dir, "$folder/$name").apply { parentFile!!.mkdirs(); writeBytes(bytes); setLastModified(modified) }
        return MediaFile(f.path, name, f.length(), FileKind.IMAGE, modified, "Download/CloneoutTypes/$folder")
    }

    /** One scene as saved twice: a photo and a smaller version of it. */
    private fun twoAlike(n: Int): List<MediaFile> {
        val png = FakeCloud.scene(n)
        val bmp = BitmapFactory.decodeByteArray(png, 0, png.size)
        val jpg = java.io.ByteArrayOutputStream().also { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 95, it) }.toByteArray()
        // Tiny pictures aren't compared: the bytes after the end make these as big as photos.
        return listOf(file("scene$n.png", png + ByteArray(40_000)), file("scene${n}_sent.jpg", jpg + ByteArray(30_000)))
    }

    private fun scan() {
        rule.runOnIdle { vm.startScan() }
        rule.waitUntil(20_000) { vm.state.value.phase == Phase.RESULTS }
        rule.waitForIdle()
    }

    private fun back() { rule.runOnIdle { vm.back() }; rule.waitForIdle() }
    private fun list() = rule.onAllNodes(hasScrollToNodeAction()).onFirst()

    private fun waitOnPage(text: String, part: Boolean = false) = rule.waitOnPage(text, part)

    @Test
    fun scanEndsWithOneCardPerType_similarIsCheckedWhenItIsOpened() {
        scanned = twoAlike(1) + twoAlike(2)
        shots = listOf(file("Screenshot_1.png", FakeCloud.scene(9), "Screenshots"))
        start()
        scan()
        rule.runOnIdle {
            val s = vm.state.value
            assertTrue("the page with the cards", s.overview)
            assertFalse("nothing goes on in the background", s.similarRunning || s.similarScanned)
        }
        waitOnPage("in 1 screenshot, ticked.")
        waitOnPage("Tap to compare 4 photos", part = true)
        waitOnPage("Nothing to clean in: Duplicate files, Large files")
        rule.onNodeWithText("Clean up").assertDoesNotExist()
        rule.openCard(CleanType.SIMILAR)
        rule.waitUntil(20_000) { vm.state.value.run { similarScanned && !similarRunning } }
        rule.runOnIdle { assertEquals(setOf(1, 2), vm.state.value.similarGroups.mapTo(HashSet()) { g -> if ("scene1" in g.bestPath) 1 else 2 }) }
        // The one to keep has a name, the other a tick.
        rule.waitUntilAtLeastOneExists(hasText("Best"), 5_000)
        back()
        waitOnPage("of 2 groups of photos that look alike", part = true)
        rule.runOnIdle { assertEquals("Back is the cards first, then Home", Phase.RESULTS, vm.state.value.phase) }
        back()
        rule.runOnIdle { assertEquals(Phase.IDLE, vm.state.value.phase) }
    }

    @Test
    fun aCardSaysWhatItsPageHas() {
        shots = (1..7).map { file("Screenshot_$it.png", FakeCloud.scene(9) + ByteArray(it), "Screenshots") }
        val same = FakeCloud.scene(3)
        scanned = listOf(file("a.png", same), file("b.png", same, "Copies"), file("c.png", same, "More"))
        start()
        scan()
        rule.waitUntil(10_000) { vm.state.value.toolLists.size == 2 }
        rule.runOnIdle {
            val cards = summariesOf(vm.state.value, vm.state.value.similarPhotos).associateBy { it.type }
            assertEquals(same.size * 2L, cards.getValue(CleanType.DUPLICATES).bytes)
            assertEquals("in 2 extra copies. One of each always stays.", cards.getValue(CleanType.DUPLICATES).text)
            assertEquals(shots.sumOf { it.size }, cards.getValue(CleanType.SCREENSHOTS).bytes)
            assertEquals(7, cards.getValue(CleanType.SCREENSHOTS).count)
            assertTrue(cards.getValue(CleanType.LARGE).nothing)
            assertTrue("one photo is left to compare", cards.getValue(CleanType.SIMILAR).nothing)
        }
        rule.openCard(CleanType.DUPLICATES)
        rule.runOnIdle { assertEquals("the page ticks what the card promised", same.size * 2L, vm.state.value.activeSummary().bytes) }
    }

    @Test
    fun straightFromHome_backGoesHome_andTicksStayWithinAStorage() {
        shots = listOf(file("Screenshot_1.png", FakeCloud.scene(9), "Screenshots"), file("Screenshot_2.png", FakeCloud.scene(8), "Screenshots"))
        val same = FakeCloud.scene(3)
        scanned = listOf(file("a.png", same), file("b.png", same, "Copies"))
        start()
        rule.runOnIdle { vm.openTool(Tool.SCREENSHOTS) }
        // From 2020: nobody should have to tick those.
        waitOnPage("2 of 2 selected")
        back()
        rule.runOnIdle { assertEquals(Phase.IDLE, vm.state.value.phase) }
        scan()
        rule.openCard(CleanType.SCREENSHOTS)
        waitOnPage("2 of 2 selected")
        rule.runOnIdle { vm.toggleTool(shots[0]) }
        waitOnPage("1 of 2 selected")
        back()
        rule.openCard(CleanType.DUPLICATES)
        rule.waitUntilAtLeastOneExists(hasText("1 file selected"), 5_000)
        back()
        rule.openCard(CleanType.SCREENSHOTS)
        waitOnPage("1 of 2 selected")
    }

    @Test
    fun screenshotsOfTodayStartTickedToo() {
        shots = (1..3).map { file("Screenshot_$it.png", FakeCloud.scene(9) + ByteArray(it), "Screenshots", System.currentTimeMillis()) }
        start()
        rule.runOnIdle { vm.openTool(Tool.SCREENSHOTS) }
        waitOnPage("3 of 3 selected")
        waitOnPage("Ticked for you: all screenshots.", part = true)
    }

    @Test
    fun whatIsTickedCanBeChanged_onThePageAndInSettings_andIsRemembered() {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        shots = listOf(1L, 40).map { file("Screenshot_$it.png", FakeCloud.scene(9) + ByteArray(it.toInt()), "Screenshots", now - it * day) }
        start()
        rule.runOnIdle { vm.openTool(Tool.SCREENSHOTS) }
        waitOnPage("2 of 2 selected")
        rule.onNodeWithText("Change").performScrollTo().performClick()
        rule.onNodeWithText("None").performClick()
        rule.onNodeWithText("Done").performClick()
        waitOnPage("0 of 2 selected")
        waitOnPage("Nothing is ticked for you.")
        // There is a way back from the same place.
        rule.onNodeWithText("Change").performScrollTo().performClick()
        rule.onNodeWithText("Older than 30 days").performClick()
        rule.onNodeWithText("Done").performClick()
        waitOnPage("1 of 2 selected")
        waitOnPage("Ticked for you: screenshots older than 30 days.", part = true)
        rule.runOnIdle { vm.setTab(com.dpjha.cloneout.Tab.SETTINGS) }
        rule.onNodeWithText("Older than 6 months").performScrollTo().performClick()
        rule.onNodeWithText("All").performScrollTo().performClick()
        rule.runOnIdle { vm.setTab(com.dpjha.cloneout.Tab.HOME) }
        waitOnPage("2 of 2 selected")
        rule.runOnIdle { assertEquals("for the next start", com.dpjha.cloneout.TickRules(0, 180), com.dpjha.cloneout.data.Prefs(app).tickRules) }
    }

    @Test
    fun screenshotsOldestFirst_withoutASecondWayToPickOldOnes() {
        val now = System.currentTimeMillis()
        val day = 86_400_000L
        shots = listOf(1L, 40, 400).map { file("Screenshot_$it.png", FakeCloud.scene(9) + ByteArray(it.toInt()), "Screenshots", now - it * day) }
        start()
        rule.runOnIdle { vm.openTool(Tool.SCREENSHOTS) }
        waitOnPage("Newest first")
        rule.onNodeWithText("Newest first").performClick()
        rule.onNodeWithText("Biggest first").assertExists()
        InstrumentationRegistry.getInstrumentation().uiAutomation.executeShellCommand("input keyevent 4").close()
        rule.waitUntil(5_000) { rule.onAllNodes(hasText("Biggest first")).fetchSemanticsNodes().isEmpty() }
        rule.runOnIdle { assertEquals("Back only closes the menu", Tool.SCREENSHOTS, vm.state.value.tool) }
        rule.onNodeWithText("Newest first").performClick()
        rule.onNodeWithText("Oldest first").performClick()
        rule.runOnIdle {
            assertEquals(listOf("400", "40", "1"), vm.state.value.run { ordered(toolShown, emptySet()) }.map { it.name.filter(Char::isDigit) })
            assertEquals("all ticked already", 3, vm.state.value.toolSummary().count)
        }
        rule.onNodeWithText("Quick select").assertDoesNotExist()
    }

    @Test
    fun theUsualScanLeavesUnknownTypesOut_butFindsDocumentsWithoutAnEnding() {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("kinds").remove("kinds_2").commit()
        start()
        rule.runOnIdle { assertFalse(FileKind.OTHER in vm.state.value.scanKinds) }
        val data = ByteArray(9_000) { (it * 7).toByte() }
        file("a.dat", data); file("b.dat", data)
        val doc = ByteArray(8_000) { (it * 5).toByte() }
        file("DOC-1-WA0000.", doc); file("bill.pdf", doc)
        rule.runOnUiThread { vm.setAccess(StorageAccess.FULL) }
        scan()
        rule.runOnIdle {
            val mine = vm.state.value.groups.map { g -> g.files.map { it.name }.toSet() }.filter { g -> g.any { it == "a.dat" || it == "bill.pdf" } }
            assertEquals(listOf(setOf("DOC-1-WA0000.", "bill.pdf")), mine)
        }
    }

    @Test
    fun unknownFileTypesAreShownButNotTicked_oneCanStillBeChosen() {
        val data = ByteArray(5_000) { it.toByte() }
        val same = FakeCloud.scene(3)
        scanned = listOf("One", "Two").map { file("level.dat", data, it).copy(kind = FileKind.OTHER) } +
            listOf(file("a.png", same), file("b.png", same, "Copies"))
        start()
        rule.runOnIdle { vm.toggleKind(FileKind.OTHER) }
        scan()
        rule.runOnIdle {
            val s = vm.state.value
            assertEquals("unknown types last", listOf(FileKind.IMAGE, FileKind.OTHER), s.groups.map { it.kind })
            assertEquals("only the photo's copy", listOf(FileKind.IMAGE), s.selectionSummary().files.map { it.kind })
            assertTrue("nothing to look at", s.reviewGroups.none { it.unknownType })
            vm.toggleAllPicks(); vm.toggleAllPicks()
            assertEquals("select all leaves them out too", 1, vm.state.value.selected.size)
        }
        rule.openCard(CleanType.DUPLICATES)
        list().performScrollToNode(hasText("Unknown file type: nothing is picked for you"))
        rule.runOnIdle { vm.resetGroup(vm.state.value.groups.first { it.unknownType }) }
        rule.runOnIdle { assertEquals(2, vm.state.value.selected.size) }
    }

    @Test
    fun scanSettingsAreInSettings_homeSaysWhenTheScanIsNarrowed() {
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().remove("kinds").remove("kinds_2").commit()
        start()
        rule.onNodeWithText("One copy of every file always stays.").assertExists()
        rule.runOnIdle { vm.setTab(com.dpjha.cloneout.Tab.SETTINGS) }
        (FileKind.entries.drop(1) - FileKind.OTHER).forEach { rule.onNodeWithText(it.label).performScrollTo().performClick() }
        rule.onNodeWithText("Photos").performScrollTo().performClick()
        rule.runOnIdle {
            assertEquals("the last one stays", setOf(FileKind.IMAGE), vm.state.value.scanKinds)
            vm.setTab(com.dpjha.cloneout.Tab.HOME)
        }
        rule.onNodeWithText("Scans 1 of 7 file types. Change in Settings.").performScrollTo().assertExists()
        rule.onNodeWithText("Duplicate scan settings").assertDoesNotExist()
        rule.runOnIdle { (FileKind.entries.drop(1) - FileKind.OTHER).forEach { vm.toggleKind(it) } }
    }

    @Test
    fun undoWorksFromAnotherPage() {
        shots = listOf(file("Screenshot_1.png", FakeCloud.scene(9), "Screenshots"), file("Screenshot_2.png", FakeCloud.scene(8), "Screenshots"))
        val same = FakeCloud.scene(3)
        scanned = listOf(file("a.png", same), file("b.png", same, "Copies"))
        start(pro = true)
        scan()
        rule.waitUntil(10_000) { vm.state.value.toolList(CleanType.SCREENSHOTS)?.files?.size == 2 }
        rule.openCard(CleanType.SCREENSHOTS)
        rule.runOnIdle {
            vm.toggleTool(shots[1])
            vm.setAccess(StorageAccess.FULL)
            vm.cleanSelected()
        }
        rule.waitUntil(10_000) { vm.state.value.toolFiles.size == 1 }
        assertFalse(File(shots[0].path).exists())
        rule.runOnIdle { vm.back(); vm.showType(CleanType.DUPLICATES) }
        rule.waitUntilAtLeastOneExists(hasText("Undo"), 5_000)
        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(10_000) { vm.state.value.toolList(CleanType.SCREENSHOTS)?.files?.size == 2 }
        assertTrue(File(shots[0].path).exists())
        rule.runOnIdle { assertEquals("still where they were", CleanType.DUPLICATES, vm.state.value.cleanType) }
    }

    @Test
    fun cameraVideosOlderThanAYearStartTicked() {
        val day = 86_400_000L
        large = listOf(30L, 400, 500).map {
            MediaFile("/none/DCIM/Camera/VID$it.mp4", "VID$it.mp4", (400L shl 20) + it, FileKind.VIDEO, System.currentTimeMillis() - it * day, "DCIM/Camera")
        }
        start()
        rule.runOnIdle { vm.openTool(Tool.LARGE) }
        waitOnPage("2 of 3 selected")
        waitOnPage("Ticked for you: videos older than 1 year", part = true)
        rule.runOnIdle { assertEquals(setOf("VID400.mp4", "VID500.mp4"), vm.state.value.toolSummary().files.mapTo(HashSet()) { it.name }) }
    }

    @Test
    fun tickedLargeFilesComeFirst_andStayThereWhenUnticked() {
        val day = 86_400_000L
        large = listOf(30L, 400, 10, 500).map {
            MediaFile("/none/DCIM/Camera/VID$it.mp4", "VID$it.mp4", (900L shl 20) - it, FileKind.VIDEO, System.currentTimeMillis() - it * day, "DCIM/Camera")
        }
        start()
        rule.runOnIdle { vm.openTool(Tool.LARGE) }
        waitOnPage("2 of 4 selected")
        fun onScreen(): List<String> {
            list().performScrollToNode(hasContentDescription("VID10.mp4"))
            return large.map { it.name }.sortedWith(compareBy(
                { rule.onNodeWithContentDescription(it).fetchSemanticsNode().positionInRoot.y }, { rule.onNodeWithContentDescription(it).fetchSemanticsNode().positionInRoot.x }
            ))
        }
        val order = listOf("VID500.mp4", "VID400.mp4", "VID30.mp4", "VID10.mp4")
        assertEquals(order, onScreen())
        rule.runOnIdle { vm.toggleTool(large[3]) }
        rule.waitForIdle()
        assertEquals("nothing jumps away", order, onScreen())
    }

    @Test
    fun aVideoTileShowsTheWholeSize_withABigFontToo() {
        val clip = File(dir, "Videos/clip.mp4")
        TestVideo.write(clip)
        large = listOf(MediaFile(clip.path, clip.name, 579L shl 20, FileKind.VIDEO, System.currentTimeMillis() - 400 * 86_400_000L, "Videos"))
        start(fontScale = 1.5f)
        rule.runOnIdle { vm.openTool(Tool.LARGE) }
        waitOnPage("0:0", part = true)
        fun cut(text: String) = rule.onAllNodes(hasText(text, substring = true), useUnmergedTree = true).fetchSemanticsNodes().also { assertTrue(text, it.isNotEmpty()) }.filter { node ->
            val drawn = mutableListOf<TextLayoutResult>()
            rule.runOnIdle { node.config[SemanticsActions.GetTextLayoutResult].action!!(drawn) }
            drawn.single().run { isLineEllipsized(lineCount - 1) }
        }.size
        assertEquals("sizes cut off", 0, cut("579.0 MB"))
        assertEquals("dates cut off", 0, cut(java.text.SimpleDateFormat("MMM yyyy", java.util.Locale.US).format(large[0].dateModified)))
    }

    @Test
    fun anExtraCopyIsTickedAmongLargeFilesToo_untilItIsTheLastOne() {
        val same = FakeCloud.scene(3)
        scanned = listOf(file("a.png", same), file("b.png", same, "Copies"))
        large = scanned
        start(pro = true)
        scan()
        rule.waitUntil(10_000) { vm.state.value.toolList(CleanType.LARGE)?.files?.size == 2 }
        rule.openCard(CleanType.DUPLICATES)
        val extra = vm.state.value.selected
        rule.runOnIdle {
            assertEquals(1, extra.size)
            assertEquals("the same one", extra, vm.state.value.toolList(CleanType.LARGE)!!.selected)
            // The user wants to keep the other one.
            scanned.forEach { vm.toggle(it) }
            vm.setAccess(StorageAccess.FULL)
            vm.cleanSelected()
        }
        rule.waitUntil(10_000) { vm.state.value.toolList(CleanType.LARGE)?.files?.size == 1 }
        rule.runOnIdle {
            val left = vm.state.value.toolList(CleanType.LARGE)!!
            assertEquals(extra, left.files.mapTo(HashSet()) { it.path })
            assertTrue("the last copy is never ticked", left.selected.isEmpty())
        }
    }

    @Test
    fun whatsAppHasTheSameCards() {
        val same = FakeCloud.scene(3)
        val now = System.currentTimeMillis()
        whatsApp = listOf(
            file("IMG-WA1.png", same, "WhatsApp Images", now), file("IMG-WA2.png", same, "WhatsApp Images", now - 1_000),
            file("IMG-WA3.png", FakeCloud.scene(4), "WhatsApp Images"),
            file("IMG-WA4.png", FakeCloud.scene(5), "WhatsApp Images/Sent", now)
        ) + MediaFile("/none/VID-WA5.mp4", "VID-WA5.mp4", 8L shl 20, FileKind.VIDEO, now, "WhatsApp Video") + twoAlike(6).map { it.copy(dateModified = now) }
        start()
        rule.runOnIdle { vm.openTool(Tool.WHATSAPP) }
        rule.openCard(CleanType.DUPLICATES)
        rule.runOnIdle { assertEquals(Place.WHATSAPP, vm.state.value.place) }
        rule.onNodeWithText("1 file selected").assertExists()
        back()
        rule.openCard(CleanType.LARGE)
        waitOnPage("0 of 1 selected")
        rule.onNodeWithContentDescription("VID-WA5.mp4").assertExists()
        back()
        rule.openCard(CleanType.OLD_SENT)
        // The old one is ticked, the one sent just now is not.
        waitOnPage("1 of 2 selected")
        back()
        rule.openCard(CleanType.SIMILAR)
        rule.waitUntil(20_000) { vm.state.value.run { similarScanned && !similarRunning } }
        rule.runOnIdle { assertEquals(1, vm.state.value.similarGroups.size) }
        back()
        rule.onNodeWithText("Screenshots", substring = true).assertDoesNotExist()
    }
}
