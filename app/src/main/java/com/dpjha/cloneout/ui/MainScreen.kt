package com.dpjha.cloneout.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Phase
import com.dpjha.cloneout.SnackAction
import com.dpjha.cloneout.Tab
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.data.Tool

@Composable
fun MainScreen(
    state: UiState,
    vm: MainViewModel,
    onScan: (Tool?) -> Unit,
    pro: ProActions,
    onUpgradeAccess: () -> Unit = {}
) {
    val snackbar = remember { SnackbarHostState() }
    val imageLoader = rememberImageLoader()
    val inFlow = state.tab == Tab.HOME && state.phase != Phase.IDLE

    BackHandler(enabled = state.tab != Tab.HOME || state.phase == Phase.RESULTS || state.phase == Phase.TOOL) {
        if (state.tab != Tab.HOME) vm.setTab(Tab.HOME) else vm.leaveResults()
    }

    LaunchedEffect(state.message) {
        val text = state.message ?: return@LaunchedEffect
        val action = state.messageAction
        val result = snackbar.showSnackbar(
            text,
            actionLabel = when (action) {
                SnackAction.VIEW_TRASH -> "View"
                SnackAction.UNDO -> "Undo"
                null -> null
            },
            duration = if (action == SnackAction.UNDO) SnackbarDuration.Long else SnackbarDuration.Short
        )
        if (result == SnackbarResult.ActionPerformed) {
            when (action) {
                SnackAction.VIEW_TRASH -> {
                    vm.leaveResults()
                    vm.setTab(Tab.TRASH)
                }
                SnackAction.UNDO -> vm.undoLastClean()
                null -> Unit
            }
        }
        vm.messageShown()
    }

    OverlayRoot {
    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        bottomBar = {
            if (!inFlow) {
                NavigationBar {
                    NavigationBarItem(
                        selected = state.tab == Tab.HOME, onClick = { vm.setTab(Tab.HOME) },
                        icon = { Icon(Icons.Rounded.Home, null) }, label = { Text("Home") }
                    )
                    NavigationBarItem(
                        selected = state.tab == Tab.TRASH, onClick = { vm.setTab(Tab.TRASH) },
                        icon = {
                            BadgedBox(badge = { if (state.trashCount > 0) Badge { Text("${state.trashCount}") } }) {
                                Icon(Icons.Rounded.RestoreFromTrash, null)
                            }
                        },
                        label = { Text("Trash") }
                    )
                    NavigationBarItem(
                        selected = state.tab == Tab.SETTINGS, onClick = { vm.setTab(Tab.SETTINGS) },
                        icon = { Icon(Icons.Rounded.Settings, null) }, label = { Text("Settings") }
                    )
                }
            }
        }
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            when (state.tab) {
                Tab.HOME -> when (state.phase) {
                    Phase.IDLE -> HomeScreen(state, vm, onScan, onUpgradeAccess)
                    Phase.SCANNING -> ScanningScreen(state, vm)
                    Phase.RESULTS -> ResultsScreen(state, vm, imageLoader, pro, onUpgradeAccess)
                    Phase.TOOL -> ToolScreen(state, vm, imageLoader, pro, onUpgradeAccess)
                }
                Tab.TRASH -> TrashScreen(state, vm, imageLoader)
                Tab.SETTINGS -> SettingsScreen(state, vm, pro)
            }
        }
    }
    }

    if (state.confirmFreeClean) {
        CleanConfirmDialog(
            state, remember(state.selected, state.toolSelected, state.freeRemaining) { state.freeSummary() },
            onConfirm = { vm.answerFreeClean(true) },
            onDismiss = { vm.answerFreeClean(false) }
        )
    }

    if (state.showPaywall) {
        val selected = remember(state.tab, state.groups, state.selected, state.similarSelected, state.toolFiles, state.toolSelected) {
            if (state.tab == Tab.SETTINGS) null else state.activeSummary()
        }
        PaywallDialog(state, selected, pro)
    }
}
