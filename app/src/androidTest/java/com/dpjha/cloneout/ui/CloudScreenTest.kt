package com.dpjha.cloneout.ui

import com.dpjha.cloneout.CleanType
import android.app.Application
import android.content.Context
import android.media.MediaScannerConnection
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.billing.Entitlements
import com.dpjha.cloneout.ui.FakeCloud.Companion.scene
import com.dpjha.cloneout.cloud.CloudInfo
import com.dpjha.cloneout.cloud.ConnectStep
import com.dpjha.cloneout.data.AndroidMediaIndex
import com.dpjha.cloneout.data.CleanMode
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.SimilarPhotoScanner
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.ui.theme.AppTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.rules.TestName
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.random.Random

/** Cloud storage from the Home card to Undo, with a stand-in provider. Above all: a last copy never goes unasked. */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class CloudScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    @get:Rule val test = TestName()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val root = Environment.getExternalStorageDirectory()
    private val dir = File(root, "Download/CloneoutCloud")
    private val drive = FakeCloud()
    private val other = FakeCloud(CloudInfo("fake2", "Other Box", 60, "https://example.com"))
    private lateinit var vm: MainViewModel

    private fun reset() {
        listOf("entitlements", "pro_cache", "cloud").forEach {
            app.getSharedPreferences(it, Context.MODE_PRIVATE).edit().clear().commit()
        }
        File(root, ".cloneout_state").delete()
        SimilarPhotoScanner(app).forget("cloud:")
    }

    @Before
    fun setUp() {
        instr.uiAutomation.executeShellCommand("appops set --uid ${app.packageName} MANAGE_EXTERNAL_STORAGE allow").close()
        val end = System.currentTimeMillis() + 5_000
        while (!Environment.isExternalStorageManager() && System.currentTimeMillis() < end) Thread.sleep(50)
        // No permission prompt over the screen after the first clean.
        app.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().putBoolean("notif_asked", true).commit()
        reset()
        Entitlements(app).isProCached = "asPro" in test.methodName
        rule.runOnUiThread {
            vm = MainViewModel(app, FakeStore(), AndroidMediaIndex(app), listOf(drive, other))
            vm.setAccess(StorageAccess.FULL)
            vm.setCleanMode(CleanMode.TRASH)
        }
        val pro = ProActions(
            openPaywall = { vm.openPaywall() }, closePaywall = { vm.closePaywall() }, buy = {}, watchAd = {},
            cleanFree = { vm.cleanFreePortion() }, restore = {}
        )
        rule.setContent {
            val state by vm.state.collectAsState()
            AppTheme(state.themeMode, state.dynamicColor) {
                Box(Modifier.fillMaxSize()) {
                    Surface(color = MaterialTheme.colorScheme.background) {
                        MainScreen(state, vm, onScan = {}, pro = pro, onCheckPhone = { vm.checkPhoneAgainstCloud() })
                    }
                }
            }
        }
    }

    @After
    fun tearDown() {
        dir.deleteRecursively()
        File(root, "Cloneout Trash/Download/CloneoutCloud").deleteRecursively()
        reset()
    }

    private fun waitText(text: String, ms: Long = 10_000) = rule.waitUntilAtLeastOneExists(hasText(text, substring = true), ms)

    private fun open(name: String = "Test Drive") = rule.onNodeWithText(name).performScrollTo().performClick()

    /** The list only has what is on screen, which isn't much on a small one. */
    private fun scrollTo(text: String) {
        rule.waitForIdle()
        rule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(text, substring = true))
    }

    private fun clean(into: String = "Move to trash") {
        rule.onNodeWithText("Clean up").performClick()
        rule.onNodeWithText(into).performClick()
    }

    private fun openCopies() { open(); rule.openCard(CleanType.DUPLICATES) }

    private fun twoPlans() {
        drive.add("orig", "plan.pdf", 10, "h1", "My Drive/Work")
        drive.add("copy", "Copy of plan.pdf", 10, "h1")
    }

    @Test
    fun extraCopyGoes_originalStays_undoBringsItBack() {
        twoPlans()
        openCopies()
        waitText("2 copies")
        rule.onNodeWithText("Keeps the original name").assertExists()
        val before = vm.state.value.freeRemaining
        clean()
        waitText("to Test Drive's trash")
        assertEquals(setOf("copy"), drive.trashed)
        assertEquals("counts against the free cleanup", 10L shl 20, before - vm.state.value.freeRemaining)
        rule.onNodeWithText("Undo").performClick()
        waitText("Restored 1 file")
        assertTrue(drive.trashed.isEmpty())
        rule.onNodeWithText("2 copies", substring = true).assertExists()
    }

    /** The provider's own figure lags, so it still counts files Undo has already taken out of the trash. */
    @Test
    fun trashNoteFollowsTheCleanAndTheUndo() {
        twoPlans()
        drive.reportedTrash = 3L shl 20
        openCopies()
        waitText("3.0 MB in Test Drive's trash")
        clean()
        waitText("to Test Drive's trash")
        // By now the provider has counted the clean, but it won't have counted the Undo.
        drive.reportedTrash = 13L shl 20
        rule.onNodeWithText("Undo").performClick()
        waitText("Restored 1 file")
        Thread.sleep(1_000)
        rule.waitForIdle()
        assertEquals("only what was there before", 3L shl 20, vm.state.value.cloud.account!!.trashed)
        rule.onNodeWithText("3.0 MB in Test Drive's trash", substring = true).assertExists()
    }

    @Test
    fun trashNoteCountsAFreshCleanAtOnce() {
        twoPlans()
        drive.add("big", "holiday.mp4", 200, "h9", kind = FileKind.VIDEO)
        openCopies()
        waitText("2 copies")
        clean()
        waitText("to Test Drive's trash")
        Thread.sleep(1_000)
        rule.runOnIdle { vm.back() }
        rule.waitOnPage("10.0 MB in Test Drive's trash still takes up space", part = true)
        rule.onNodeWithText("Undo").performClick()
        waitText("Restored 1 file")
        rule.waitForIdle()
        rule.onNodeWithText("still takes up space", substring = true).assertDoesNotExist()
    }

    @Test
    fun copiesShowWhileScanning_choicesStay_cleaningWaits() {
        twoPlans()
        drive.add("p1", "tax.pdf", 5, "h2", "My Drive/Work")
        drive.add("p2", "Copy of tax.pdf", 5, "h2")
        drive.rest = CompletableDeferred()
        open()
        waitText("30,000 files checked")
        rule.waitOnPage("in 2 extra copies so far. One of each always stays.")
        rule.openCard(CleanType.DUPLICATES)
        rule.onNodeWithText("2 files selected").assertExists()
        rule.onNodeWithText("Scanning…").assertIsNotEnabled()
        // Also not by another way than the button.
        rule.runOnIdle { vm.cleanSelected(); vm.cleanFreePortion() }
        rule.waitForIdle()
        assertTrue("nothing goes before the scan is done", drive.trashed.isEmpty())
        // Keep both plans; then the rest of the scan finds a third one, and another copy of the tax file.
        rule.runOnIdle { vm.cloud.keepAllOrOne(listOf("cloud:fake:orig", "cloud:fake:copy")) }
        drive.add("copy2", "plan (1).pdf", 10, "h1")
        drive.add("p3", "tax (1).pdf", 5, "h2")
        drive.rest!!.complete(Unit)
        rule.waitUntil(10_000) { vm.state.value.cloud.canClean }
        rule.runOnIdle { assertFalse("stays on the page they were on", vm.state.value.overview) }
        rule.onNodeWithText("2 files selected").assertExists()
        assertEquals("kept as chosen, the other group is complete", setOf("cloud:fake:p2", "cloud:fake:p3"), vm.state.value.cloud.selected)
        clean()
        waitText("to Test Drive's trash")
        assertEquals(setOf("p2", "p3"), drive.trashed)
    }

    @Test
    fun copyIsNotCleanedWhenTheOneThatStaysIsGone() {
        twoPlans()
        openCopies()
        waitText("2 copies")
        drive.goneElsewhere += "orig"
        clean()
        waitText("Nothing was cleaned")
        assertTrue("the last copy is still there", drive.trashed.isEmpty())
    }

    @Test
    fun offlineCheckCleansNothing_andScanCanBeRetried() {
        twoPlans()
        drive.offline = true
        open()
        waitText("You seem to be offline")
        drive.offline = false
        rule.onNodeWithText("Try again").performClick()
        rule.openCard(CleanType.DUPLICATES)
        waitText("2 copies")
        drive.offline = true
        clean()
        waitText("Nothing was cleaned")
        assertTrue(drive.trashed.isEmpty())
    }

    @Test
    fun overTheAllowance_theProScreenOffersWhatFitsFree() {
        drive.add("a1", "a.zip", 400, "a"); drive.add("a2", "a.zip", 400, "a")
        drive.add("b1", "b.zip", 300, "b"); drive.add("b2", "b.zip", 300, "b")
        openCopies()
        waitText("2 copies")
        rule.onNodeWithText("Clean up").performClick()
        waitText("Unlimited cleanup, device and cloud")
        assertTrue("nothing yet", drive.trashed.isEmpty())
        rule.onNodeWithText("Clean 400.0 MB free", substring = true).performScrollTo().performClick()
        waitText("to Test Drive's trash")
        assertEquals(setOf("a2"), drive.trashed)
        assertEquals(100L shl 20, vm.state.value.freeRemaining)
    }

    @Test
    fun largeFilesOfUnclearUseStartUnselectedAndWarn() {
        drive.add("big", "film.mp4", 120, "x")
        open()
        rule.waitOnPage("in 1 file over 50 MB.")
        rule.openCard(CleanType.LARGE)
        rule.onNodeWithText("0 of 1 selected").assertExists()
        rule.onNodeWithText("Select all").performClick()
        rule.onNodeWithText("Clean up").performClick()
        waitText("there may be no other copy")
        rule.onNodeWithText("Cancel").performClick()
        assertTrue(drive.trashed.isEmpty())
    }

    @Test
    fun largeFilesThatAreLikelyJunkStartTicked() {
        drive.add("old", "film.mp4", 120, "x", "My Drive/Downloads", FileKind.VIDEO)
        drive.add("mine", "wedding.mp4", 130, "y", "My Drive/Family", FileKind.VIDEO)
        drive.add("theirs", "show.mp4", 140, "z", "My Drive/Downloads", FileKind.VIDEO, shared = true)
        drive.add("pc", "pc.mp4", 150, "w", "Computers/Downloads", FileKind.VIDEO, synced = true)
        open()
        rule.waitOnPage("in 4 files over 50 MB, 1 ticked.")
        rule.openCard(CleanType.LARGE)
        rule.waitOnPage("1 of 4 selected")
        rule.runOnIdle { assertEquals(setOf("cloud:fake:old"), vm.state.value.cloud.largeSelected) }
    }

    private fun phoneFile(name: String): ByteArray {
        val bytes = Random(name.hashCode()).nextBytes(200_000)
        val f = File(dir, name).apply { parentFile!!.mkdirs(); writeBytes(bytes) }
        val done = CountDownLatch(1)
        MediaScannerConnection.scanFile(app, arrayOf(f.path), null) { _, _ -> done.countDown() }
        done.await(20, TimeUnit.SECONDS)
        return bytes
    }

    private fun comparePhone(): File {
        val bytes = phoneFile("both.pdf")
        phoneFile("only_here.bin") // same size, other content
        drive.add("c", "both.pdf", 0, FakeCloud.md5(bytes), bytes = bytes.size.toLong())
        open()
        rule.waitOnPage("Nothing to clean in: Duplicate files", part = true)
        rule.openCard(CleanType.ON_DEVICE)
        rule.onNodeWithText("Check this device").performClick()
        waitText("both.pdf", 30_000)
        rule.onNodeWithText("only_here.bin").assertDoesNotExist()
        // The copy in the cloud stays, so there is nothing to think about.
        rule.waitOnPage("1 of 1 selected")
        return File(dir, "both.pdf")
    }

    @Test
    fun phoneFileThatIsInTheCloudTooCanGo_theCloudCopyStays() {
        val file = comparePhone()
        clean("Move to Trash")
        waitText("to Trash")
        assertFalse(file.exists())
        assertTrue(drive.trashed.isEmpty())
        rule.onNodeWithText("Undo").performClick()
        waitText("Restored 1 file")
        assertTrue(file.exists())
    }

    @Test
    fun phoneFileStaysWhenItsCloudCopyIsGone() {
        val file = comparePhone()
        drive.goneElsewhere += "c"
        clean("Move to Trash")
        waitText("Nothing was cleaned")
        assertTrue(file.exists())
    }

    @Test
    fun sayingNoLeadsBackHome_anotherProviderWorksTheSame() {
        drive.next = ConnectStep.Refused
        open()
        waitText("needs your OK")
        rule.onNodeWithText("Also clean").performScrollTo().assertIsDisplayed()
        other.add("1", "x.zip", 5, "x"); other.add("2", "x.zip", 5, "x")
        // On a small screen the message covers the second card, and the tap would land on it.
        rule.waitUntilDoesNotExist(hasText("needs your OK", substring = true), 15_000)
        open("Other Box")
        rule.openCard(CleanType.DUPLICATES)
        waitText("2 copies")
        clean()
        waitText("to Other Box's trash")
        assertEquals(setOf("2"), other.trashed)
    }

    @Test
    fun filesSyncedFromAComputerAreNeverPicked_andWarnWhenPickedByHand() {
        drive.add("s1", "lib.dll", 20, "s", "Google Drive/My Laptop/a", synced = true)
        drive.add("s2", "lib.dll", 20, "s", "Google Drive/My Laptop/b", synced = true)
        open()
        rule.waitOnPage("1 file more than once, but only where a computer or a project may need them.")
        rule.openCard(CleanType.DUPLICATES)
        waitText("1 group synced from a computer")
        rule.onNodeWithText("lib.dll").assertDoesNotExist()
        scrollTo("Show")
        rule.onNodeWithText("Show").performClick()
        scrollTo("2 copies")
        assertTrue("nothing is ticked", vm.state.value.cloud.selected.isEmpty())
        assertEquals("nothing is promised on Home", 0L, vm.state.value.cloud.cards.first().reclaimable)
        rule.onNodeWithText("Keep one").assertDoesNotExist()
        rule.runOnIdle { vm.cloud.toggle(drive.files.getValue("s2").file) }
        rule.onNodeWithText("Clean up").performClick()
        waitText("cleaning can remove it from that computer too.")
        rule.onNodeWithText("1 file synced from a computer", substring = true).assertExists()
        rule.onNodeWithText("Cancel").performClick()
        scrollTo("Hide")
        rule.onNodeWithText("Hide").performClick()
        rule.waitUntilDoesNotExist(hasText("2 copies", substring = true), 5_000)
        assertTrue(drive.trashed.isEmpty())
    }

    @Test
    fun codeProjectFilesAreNotPicked_butCanBeChosenByHand() {
        twoPlans()
        drive.add("sln", "App.sln", 1, "sln", "My Drive/App")
        drive.add("d1", "lib.dll", 20, "s", "My Drive/App/a")
        drive.add("d2", "lib.dll", 20, "s", "My Drive/App/b")
        openCopies()
        waitText("2 copies")
        assertEquals("only the spare plan is ticked", setOf("cloud:fake:copy"), vm.state.value.cloud.selected)
        assertEquals("nothing is promised for the project", 10L shl 20, vm.state.value.cloud.cards.first().reclaimable)
        scrollTo("1 group in code projects")
        rule.onNodeWithText("lib.dll").assertDoesNotExist()
        rule.onNodeWithText("Show").performClick()
        scrollTo("nothing is picked for you")
        rule.runOnIdle { vm.cloud.toggle(drive.files.getValue("d2").file) }
        assertTrue("cloud:fake:d2" in vm.state.value.cloud.selected)
    }

    @Test
    fun openingAgainBuildsOnTheLastScan_scanAgainStartsOver() {
        twoPlans()
        openCopies()
        waitText("2 copies")
        rule.runOnIdle { vm.leaveResults() }
        openCopies()
        waitText("2 copies")
        assertEquals(listOf(false, false), drive.scans)
        rule.runOnIdle { vm.back() }
        rule.onNodeWithContentDescription("Scan again").performClick()
        rule.waitUntil(10_000) { drive.scans.size == 3 }
        rule.waitOnPage("in 1 extra copy. One of each always stays.")
        assertTrue("the user asked for a new scan", drive.scans.last())
    }

    @Test
    fun oldScreenshotsAreTicked() {
        drive.add("s1", "Screenshot_2023.png", 2, "a", kind = FileKind.IMAGE)
        drive.add("s2", "IMG_1.png", 3, "b", "My Drive/Screenshots", kind = FileKind.IMAGE)
        drive.add("p", "Goa.jpg", 4, "c", kind = FileKind.IMAGE)
        open()
        rule.waitOnPage("Nothing to clean in: Duplicate files", part = true)
        rule.openCard(CleanType.SCREENSHOTS)
        rule.waitOnPage("2 of 2 selected")
        rule.onNodeWithContentDescription("Goa.jpg").assertDoesNotExist()
        rule.onNodeWithText("Clean up").performClick()
        waitText("These are not duplicates")
        rule.onNodeWithText("Move to trash").performClick()
        waitText("to Test Drive's trash")
        assertEquals(setOf("s1", "s2"), drive.trashed)
        rule.onNodeWithText("Undo").performClick()
        waitText("Restored 2 files")
        // As it was before the clean, ticks included.
        rule.waitOnPage("2 of 2 selected")
    }

    /** Two shots of one scene and one of another, which only have small pictures. */
    private fun shots(sharedCopy: Boolean = false) {
        drive.addPhoto("big", "IMG_1.jpg", 6, scene(1), 4000, 3000)
        drive.addPhoto("small", "IMG_1_small.jpg", 1, scene(1), 1600, 1200, shared = sharedCopy)
        drive.addPhoto("else", "IMG_2.jpg", 5, scene(2), 4000, 3000)
    }

    private fun openSimilar() {
        open()
        rule.waitOnPage("Nothing to clean in: Duplicate files", part = true)
        assertEquals("nothing is fetched before it is opened", 0, drive.pictures.get())
        rule.openCard(CleanType.SIMILAR)
        rule.waitUntil(20_000) { vm.state.value.run { similarScanned && !similarRunning } }
        rule.waitForIdle()
    }

    @Test
    fun similarPhotos_asPro_theSmallerGoes_undoBringsItBack() {
        shots()
        openSimilar()
        assertEquals(listOf(listOf("cloud:fake:big", "cloud:fake:small")), vm.state.value.similarGroups.map { g -> g.files.map { it.path } })
        waitText("2 similar photos")
        rule.onNodeWithText("Clean up").performClick()
        waitText("to Test Drive's trash")
        assertEquals(setOf("small"), drive.trashed)
        rule.onNodeWithText("Undo").performClick()
        waitText("Restored 1 file")
        assertTrue(drive.trashed.isEmpty())
        assertEquals(1, vm.state.value.similarGroups.size)
        // Seen once, not fetched again.
        val fetched = drive.pictures.get()
        rule.runOnIdle { vm.leaveResults() }
        // On a small screen the message covers the card, and the tap would land on it.
        rule.waitUntilDoesNotExist(hasText("Restored 1 file", substring = true), 15_000)
        openAgainAndCompare()
        assertEquals(fetched, drive.pictures.get())
    }

    private fun openAgainAndCompare() {
        open()
        rule.waitOnPage("Nothing to clean in: Duplicate files", part = true)
        rule.openCard(CleanType.SIMILAR)
        rule.waitUntil(20_000) { vm.state.value.run { similarScanned && !similarRunning } }
    }

    @Test
    fun similarPhotos_asPro_keptOneGoneElsewhere_nothingIsCleaned() {
        shots()
        openSimilar()
        drive.goneElsewhere += "big"
        rule.onNodeWithText("Clean up").performClick()
        waitText("Nothing was cleaned")
        assertTrue(drive.trashed.isEmpty())
    }

    @Test
    fun similarPhotos_sharedOnesAreNotPicked_andCleaningIsPro() {
        shots(sharedCopy = true)
        openSimilar()
        assertEquals(1, vm.state.value.similarGroups.size)
        assertTrue(vm.state.value.similarSelected.isEmpty())
        rule.runOnIdle { vm.toggleSimilar(drive.files.getValue("small").file) }
        rule.onNodeWithText("Unlock").performClick()
        rule.waitForIdle()
        rule.runOnIdle { vm.cleanFreePortion() }
        rule.waitForIdle()
        assertTrue(drive.trashed.isEmpty())
    }

    @Test
    fun similarPhotos_offline_saysSo_andItCanBeTriedAgain() {
        shots()
        open()
        rule.waitOnPage("Nothing to clean in: Duplicate files", part = true)
        drive.offline = true
        rule.openCard(CleanType.SIMILAR)
        waitText("connection")
        assertTrue(vm.state.value.run { !similarRunning && !similarScanned })
    }

    @Test
    fun disconnectingInSettingsForgetsTheAccount() {
        open()
        waitText("Tap to find files that take up space")
        rule.runOnIdle { vm.leaveResults() }
        rule.onNodeWithText("Settings").performClick()
        rule.onNodeWithText("someone@example.com").performScrollTo().assertIsDisplayed()
        rule.onNodeWithText("Disconnect").performScrollTo().performClick()
        waitText("Disconnected from Test Drive")
        assertTrue(drive.disconnected)
        rule.onNodeWithText("someone@example.com").assertDoesNotExist()
    }
}
