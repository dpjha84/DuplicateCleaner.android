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
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.type
import com.dpjha.cloneout.Phase
import com.dpjha.cloneout.ResultsTab
import com.dpjha.cloneout.billing.StorePurchase
import com.dpjha.cloneout.data.CleanMode
import com.dpjha.cloneout.data.DuplicateGroup
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.MediaFile
import com.dpjha.cloneout.data.MediaIndex
import com.dpjha.cloneout.data.SimilarGroup
import com.dpjha.cloneout.data.SimilarPhoto
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.ui.theme.AppTheme
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File

/**
 * The Pro screen over real results, with a stand-in for Google Play: buying when the store is slow or
 * down, messages the user can see, and the two choices when a selection is over the free allowance.
 * Files are real (and tiny) but claim to be big, so the 500 MB allowance is easy to go over.
 */
@OptIn(ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
class ProScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val instr = InstrumentationRegistry.getInstrumentation()
    private val root = Environment.getExternalStorageDirectory()
    private val dir = File(root, "Download/CloneoutPro")
    private val store = FakeStore()
    private lateinit var vm: MainViewModel
    /** What the lists (large files, WhatsApp, screenshots) show. */
    private var listFiles: List<MediaFile> = emptyList()
    private val index = object : MediaIndex {
        override suspend fun scanFiles(minBytes: Long, kinds: Set<FileKind>) = emptyList<MediaFile>()
        override suspend fun toolFiles(tool: Tool) = listFiles
        override suspend fun isEmpty() = false
    }

    private fun resetAllowance() {
        app.getSharedPreferences("entitlements", Context.MODE_PRIVATE).edit().clear().commit()
        app.getSharedPreferences("pro_cache", Context.MODE_PRIVATE).edit().clear().commit()
        File(root, ".cloneout_state").delete()
    }

    @Before
    fun setUp() {
        instr.uiAutomation.executeShellCommand("appops set --uid ${app.packageName} MANAGE_EXTERNAL_STORAGE allow").close()
        val end = System.currentTimeMillis() + 5_000
        while (!Environment.isExternalStorageManager() && System.currentTimeMillis() < end) Thread.sleep(50)
        resetAllowance()
        dir.deleteRecursively()
        rule.runOnUiThread {
            vm = MainViewModel(app, store, index)
            vm.setAccess(StorageAccess.FULL)
        }
        val pro = ProActions(
            openPaywall = { vm.openPaywall() }, closePaywall = { vm.closePaywall() },
            buy = { vm.buyPro(rule.activity) }, watchAd = {},
            cleanFree = { vm.cleanFreePortion() }, restore = { vm.restorePurchase() }
        )
        rule.setContent {
            val state by vm.state.collectAsState()
            AppTheme(state.themeMode, state.dynamicColor) {
                Box(Modifier.fillMaxSize()) {
                    Surface(color = MaterialTheme.colorScheme.background) { MainScreen(state, vm, onScan = {}, pro = pro) }
                }
            }
        }
    }

    @After
    fun tearDown() {
        rule.runOnUiThread { vm.setCleanMode(CleanMode.TRASH) }
        dir.deleteRecursively()
        File(root, "Cloneout Trash/Download/CloneoutPro").deleteRecursively()
        resetAllowance()
    }

    private fun group(name: String, mb: Long): DuplicateGroup {
        val files = listOf("a", "b").mapIndexed { i, d ->
            val f = File(dir, "$d/$name.zip").apply { parentFile!!.mkdirs(); writeText(name) }
            MediaFile(f.absolutePath, f.name, mb shl 20, FileKind.ARCHIVE, 1_700_000_000_000L + i * 1000, "Download/CloneoutPro/$d")
        }
        return DuplicateGroup(mb shl 20, files)
    }

    /** Results with one extra copy of each size selected. */
    private fun showResults(vararg mb: Long): List<DuplicateGroup> {
        val groups = mb.mapIndexed { i, size -> group("file$i", size) }
        rule.runOnIdle { vm.showResultsForTest(groups) }
        rule.waitForIdle()
        return groups
    }

    private fun onDisk() = dir.walkTopDown().count { it.isFile }
    private fun inDialog(text: String) = hasText(text, substring = true) and hasAnyAncestor(isDialog())
    private fun connectStore() = rule.runOnIdle { store.answer() }

    // ---- Buying ----

    @Test
    fun retryThatConnects_goesOnToCheckout() {
        rule.runOnIdle { store.answer(BillingResponseCode.SERVICE_UNAVAILABLE) }
        showResults(600)
        rule.runOnIdle { vm.openPaywall(); if (store.connecting) store.answer(BillingResponseCode.SERVICE_UNAVAILABLE) }
        rule.onNodeWithText("Store unavailable · Retry").performClick()
        connectStore()
        rule.runOnIdle { assertEquals("checkout opened", 1, store.launches) }
    }

    @Test
    fun closingTheProScreen_callsOffAWaitingPurchase() {
        rule.runOnIdle { store.answer(BillingResponseCode.SERVICE_UNAVAILABLE) }
        showResults(600)
        rule.runOnIdle { vm.openPaywall(); if (store.connecting) store.answer(BillingResponseCode.SERVICE_UNAVAILABLE) }
        rule.onNodeWithText("Store unavailable · Retry").performClick()
        rule.onNodeWithText("Not now").performScrollTo().performClick()
        // Opened again before the store answers: still only the price, no checkout they didn't ask for.
        rule.runOnIdle { vm.openPaywall() }
        connectStore()
        rule.runOnIdle { assertEquals(0, store.launches) }
        rule.onNode(inDialog("₹49.00")).assertIsEnabled()
    }

    @Test
    fun tappingBuyTwice_opensOneCheckout() {
        connectStore()
        showResults(600)
        rule.runOnIdle {
            vm.openPaywall()
            vm.buyPro(rule.activity)
            vm.buyPro(rule.activity)
            assertEquals(1, store.launches)
            // After Google's sheet closed they may try again.
            store.checkoutResult(BillingResponseCode.USER_CANCELED)
            vm.buyPro(rule.activity)
            assertEquals(2, store.launches)
        }
    }

    @Test
    fun priceLoadsWhenTheProScreenOpensAfterADroppedConnection() {
        rule.runOnIdle { store.drop() }
        showResults(600)
        rule.runOnIdle { vm.openPaywall() }
        rule.runOnIdle { assertTrue("reconnects by itself", store.connecting) }
        connectStore()
        rule.onNode(inDialog("₹49.00")).assertIsDisplayed()
    }

    @Test
    fun restoreAndErrorsShowOnTheProScreen() {
        connectStore()
        showResults(600)
        rule.runOnIdle { vm.openPaywall() }
        rule.onNodeWithText("Restore purchase").performScrollTo().performClick()
        rule.waitUntilAtLeastOneExists(inDialog("No Pro purchase found"), 5_000)
        rule.runOnIdle { store.launchCode = BillingResponseCode.ERROR; vm.buyPro(rule.activity) }
        rule.waitUntilAtLeastOneExists(inDialog("Couldn't open the purchase screen"), 5_000)
    }

    @Test
    fun aPurchaseUnlocksProAndClosesTheScreen() {
        connectStore()
        showResults(600)
        rule.runOnIdle {
            vm.openPaywall()
            vm.buyPro(rule.activity)
            store.checkoutResult(BillingResponseCode.OK, listOf(StorePurchase(true, false, false, "t", "o")))
        }
        rule.waitUntilAtLeastOneExists(hasText("Thank you! Pro is unlocked."), 5_000)
        rule.runOnIdle {
            assertTrue(vm.state.value.isPro)
            assertFalse(vm.state.value.showPaywall)
        }
    }

    // ---- Over the free allowance ----

    @Test
    fun overTheAllowance_twoChoicesWithRealAmounts() {
        connectStore()
        showResults(300, 150, 100)
        rule.onNodeWithText("Unlock").assertDoesNotExist()
        rule.onNodeWithText("Clean up").performClick()
        rule.onNode(inDialog("Clean all 550.0 MB with Pro · ₹49.00")).assertIsDisplayed()
        rule.onNode(inDialog("Clean 450.0 MB free · 2 files")).assertIsDisplayed()
        rule.onNode(inDialog("one-time free cleanup")).assertExists()
        rule.onNodeWithText("Restore on any device").assertDoesNotExist()
    }

    @Test
    fun cleanWhatFitsFree_cleansInOneTapWithUndo() {
        connectStore()
        showResults(300, 150, 100)
        rule.onNodeWithText("Clean up").performClick()
        rule.onNode(inDialog(" free · 2 files")).performClick()
        rule.waitUntilAtLeastOneExists(hasText("Moved 2 files", substring = true), 10_000)
        assertEquals("two of six files left the folder", 4, onDisk())
        rule.runOnIdle { assertEquals(50L shl 20, vm.state.value.freeRemaining) }
        rule.onNodeWithText("Pro would clean the other 100.0 MB too.").assertExists()

        rule.onNodeWithText("Undo").performClick()
        rule.waitUntil(10_000) { onDisk() == 6 }
        rule.waitUntilDoesNotExist(hasText("Pro would clean", substring = true), 5_000)
    }

    @Test
    fun nothingFits_noFreeChoice() {
        connectStore()
        showResults(600)
        rule.onNodeWithText("Clean up").performClick()
        rule.onNode(inDialog("Clean all 600.0 MB with Pro")).assertIsDisplayed()
        rule.onNode(inDialog(" free · ")).assertDoesNotExist()
    }

    @Test
    fun freeChoiceStillAsksBeforeDeletingForGood() {
        connectStore()
        rule.runOnIdle { vm.setCleanMode(CleanMode.DELETE) }
        showResults(300, 250)
        rule.onNodeWithText("Clean up").performClick()
        rule.onNode(inDialog(" free · 1 file")).performClick()
        rule.onNodeWithText("Delete 1 file?").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertEquals("nothing deleted", 4, onDisk())
        rule.runOnIdle { assertEquals(500L shl 20, vm.state.value.freeRemaining) }
    }

    @Test
    fun freeChoiceStillAsksBeforeRemovingEveryCopy() {
        connectStore()
        val both = showResults(200, 600)
        rule.runOnIdle { vm.removeAll(both[0]) } // both 200 MB copies fit, the 600 MB one doesn't
        rule.onNodeWithText("Clean up").performClick()
        rule.onNode(inDialog("Clean 400.0 MB free · 2 files")).performClick()
        rule.onNodeWithText("1 group will lose every copy.").assertIsDisplayed()
        rule.onNodeWithText("Cancel").performClick()
        rule.waitForIdle()
        assertTrue(both[0].files.all { File(it.path).exists() })
    }

    /** Opens a list with a 300 MB and a 250 MB file ticked, and takes the free choice on the Pro screen. */
    private fun cleanFreeFromList(tool: Tool) {
        listFiles = listOf(group("one", 300).files[0], group("two", 250).files[0])
        rule.runOnIdle { vm.openTool(tool) }
        rule.waitUntil(10_000) { vm.state.value.phase != Phase.SCANNING }
        rule.runOnIdle { vm.showType(tool.type) }
        rule.waitUntil(10_000) { vm.state.value.run { !toolRunning && toolFiles.size == 2 } }
        rule.runOnIdle { listFiles.forEach { if (it.path !in vm.state.value.toolSelected) vm.toggleTool(it) } }
        rule.onNodeWithText("Clean up").performClick()
        rule.onNode(inDialog("Clean 300.0 MB free · 1 file")).performClick()
        rule.waitForIdle()
    }

    /** The lists aren't duplicates: the free choice asks what their own Clean up asks. */
    @Test
    fun freeChoiceFromAList_asksFirst() {
        connectStore()
        cleanFreeFromList(Tool.SCREENSHOTS)
        rule.onNodeWithText("Move 1 file to Trash?").assertIsDisplayed()
        rule.onNode(inDialog("These are not duplicates")).assertIsDisplayed()
        assertEquals("nothing moved yet", 4, onDisk())
        rule.onNodeWithText("Move to Trash").performClick()
        rule.waitUntilAtLeastOneExists(hasText("Moved 1 file", substring = true), 10_000)
        assertEquals(3, onDisk())
        rule.runOnIdle { assertEquals(200L shl 20, vm.state.value.freeRemaining) }
    }

    /** Photos & videos mode: the lists ask there too, before Android does. */
    @Test
    fun freeChoiceFromAList_asksInPhotosMode() {
        connectStore()
        rule.runOnIdle { vm.setAccess(StorageAccess.MEDIA) }
        for (tool in listOf(Tool.LARGE, Tool.WHATSAPP)) {
            cleanFreeFromList(tool)
            rule.onNodeWithText("Move 1 file to Trash?").assertIsDisplayed()
            rule.onNodeWithText("Cancel").performClick()
            rule.waitForIdle()
        }
        assertEquals("nothing moved", 4, onDisk())
    }

    /** Similar photos stay a Pro feature: no free choice, and the button says so up front. */
    @Test
    fun similarPhotosAreStillPro() {
        connectStore()
        val g = group("shot", 10)
        rule.runOnIdle {
            vm.showResultsForTest(listOf(group("x", 5)), listOf(SimilarGroup(g.files.map { SimilarPhoto(it, 64, 48) }, "Taken together")))
            vm.setResultsTab(ResultsTab.SIMILAR)
        }
        rule.onNodeWithText("Unlock").performClick()
        rule.onNode(inDialog("Cleaning similar photos is a Pro feature")).assertIsDisplayed()
        rule.onNode(inDialog(" free · ")).assertDoesNotExist()
        rule.runOnIdle { vm.cleanFreePortion() }
        rule.waitForIdle()
        assertEquals(4, onDisk())
    }
}
