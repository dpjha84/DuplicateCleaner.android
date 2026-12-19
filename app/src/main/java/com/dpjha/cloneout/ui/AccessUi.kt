package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp

/**
 * Shown before sending the user to the system's "All files access" page, which otherwise appears
 * with no explanation. On Android 11+ it also offers a photos-and-videos-only mode, so users who
 * don't want to give full access still get something.
 */
@Composable
fun AccessExplainerDialog(
    mediaAvailable: Boolean,
    onFull: () -> Unit,
    onMedia: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.FolderOpen, null) },
        title = { Text("Let Cloneout look through your files") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Bullet(Icons.Rounded.Search, "Finds copies of any file: photos, videos, documents, downloads and APKs.")
                Bullet(Icons.Rounded.Lock, "Everything is checked on your phone. Nothing is uploaded.")
                Bullet(Icons.Rounded.RestoreFromTrash, "Cleaned files go to Trash first, so you can undo.")
                Text(
                    "On the next screen, turn on \"Allow access to manage all files\" for Cloneout, then come back.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        },
        confirmButton = { Button(onClick = onFull) { Text("Allow full access") } },
        dismissButton = {
            if (mediaAvailable) {
                TextButton(onClick = onMedia) { Text("Photos & videos only") }
            } else {
                TextButton(onClick = onDismiss) { Text("Not now") }
            }
        }
    )
}

@Composable
private fun Bullet(icon: ImageVector, text: String) {
    Row(verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.primary)
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}

/** Home banner in photos-and-videos-only mode: says what's missing and offers full access. */
@Composable
fun LimitedAccessBanner(onUpgrade: () -> Unit) {
    Card(
        Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PhotoLibrary, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    "Photos, videos & audio only",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    "Allow full access to also find duplicate documents, downloads and APKs.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onUpgrade) { Text("Allow") }
        }
    }
}

/** Asked once, after the first clean: the weekly heads-up needs notification permission on Android 13+. */
@Composable
fun NotifPromptDialog(onAnswer: (Boolean) -> Unit) {
    AlertDialog(
        onDismissRequest = { onAnswer(false) },
        icon = { Icon(Icons.Rounded.NotificationsActive, null) },
        title = { Text("Get a weekly heads-up?") },
        text = {
            Text(
                "Once a week Cloneout checks for new duplicates and WhatsApp clutter, and tells you only " +
                    "when there's something worth cleaning. No other notifications."
            )
        },
        confirmButton = { Button(onClick = { onAnswer(true) }) { Text("Turn on") } },
        dismissButton = { TextButton(onClick = { onAnswer(false) }) { Text("Not now") } }
    )
}
