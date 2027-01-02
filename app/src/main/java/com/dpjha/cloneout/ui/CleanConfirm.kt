package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.dpjha.cloneout.Place
import com.dpjha.cloneout.SelectionSummary
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.cloud.CloudSection
import com.dpjha.cloneout.data.CleanMode
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.countOf
import com.dpjha.cloneout.formatSize

/** The one "are you sure" before a clean, the same for duplicates, the lists and the free portion. */
@Composable
fun CleanConfirmDialog(state: UiState, summary: SelectionSummary, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val cloud = state.cloud.open?.takeIf { state.cleansCloud }
    val toTrash = cloud != null || state.cleanMode == CleanMode.TRASH
    // Photos & videos only: Android moves the files, to the phone's own trash. No Undo in the app.
    val byAndroid = state.access == StorageAccess.MEDIA
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(if (toTrash) Icons.Rounded.DeleteSweep else Icons.Rounded.DeleteForever, null) },
        title = { Text(if (cloud != null) "Move ${countOf(summary.count, "file")} to ${cloud.name}'s ${cloud.bin}?" else if (toTrash) "Move ${countOf(summary.count, "file")} to Trash?" else "Delete ${countOf(summary.count, "file")}?") },
        text = {
            Column {
                Text(
                    formatSize(summary.bytes) + when {
                        cloud != null -> " · you can undo, or restore them from there for ${cloud.trashDays} days."
                        !toTrash -> " · this can't be undone."
                        byAndroid -> " · Android asks you to confirm, then keeps them in your device's trash for 30 days."
                        else -> " · you can undo, or restore them from Trash later."
                    }
                )
                if (!state.isPro) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "Uses ${formatSize(summary.bytes)} of your ${formatSize(state.freeRemaining)} free cleanup.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                val warning = when {
                    state.cloud.open != null && (state.cloud.section == CloudSection.LARGE || state.cloud.section == CloudSection.SCREENSHOTS) ->
                        "These are not duplicates: there may be no other copy. Check they're files you don't need."
                    state.tool != null && state.place == Place.WHATSAPP -> "There may be no other copy of some of these. Check they're files you don't need."
                    state.tool != null ->
                        "These are not duplicates: once they're gone there is no other copy. Check they're files you don't need."
                    summary.fullyRemovedGroups == 1 -> "1 group will lose every copy."
                    summary.fullyRemovedGroups > 1 -> "${summary.fullyRemovedGroups} groups will lose every copy."
                    else -> null
                }
                val synced = state.syncedIn(summary)
                listOfNotNull(
                    warning,
                    if (synced > 0) "${countOf(synced, "file")} synced from a computer: cleaning can remove ${if (synced == 1) "it" else "them"} from that computer too." else null
                ).forEach { text ->
                    Spacer(Modifier.height(10.dp))
                    Text(text, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = onConfirm) { Text(if (cloud != null) "Move to ${cloud.bin}" else if (toTrash) "Move to Trash" else "Delete") } },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}
