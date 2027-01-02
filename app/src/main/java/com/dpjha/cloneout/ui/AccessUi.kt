package com.dpjha.cloneout.ui

import android.os.Build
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
import com.dpjha.cloneout.data.StorageAccess

/** Android 14+ also offers "limited" access, which shows the app only a few hand-picked photos. */
private val offersLimited get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE

/** What to tap in Android's prompt, said next to the button that opens it. Null when no such prompt is coming. */
fun promptHint(access: StorageAccess): String? =
    if (offersLimited && access == StorageAccess.NONE) "When Android asks, tap \"Allow all\" to find every copy." else null

const val CHOSEN_EMPTY_TITLE = "Nothing to clean in the photos you chose"
const val CHOSEN_EMPTY_TEXT = "Cloneout can only see those. Allow all photos to check your whole device."
const val CHOSEN_EMPTY_ACTION = "Allow all photos"

/** Only hand-picked photos are visible, maybe none: never says the device is tidy, because the rest wasn't looked at. */
@Composable
fun NothingInChosen(onAllowAll: () -> Unit) = NothingHere(CHOSEN_EMPTY_TITLE, CHOSEN_EMPTY_TEXT, CHOSEN_EMPTY_ACTION, onAllowAll)

/**
 * Shown when the user turned down Android's photos & videos prompt earlier and taps a scan again: says why
 * access is needed, and offers both kinds. (The first tap goes straight to Android's own prompt.)
 */
@Composable
fun AccessExplainerDialog(
    onMedia: () -> Unit,
    onFull: () -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = { Icon(Icons.Rounded.PhotoLibrary, null) },
        title = { Text("Cloneout needs to see your files") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Bullet(Icons.Rounded.Search, "It compares them to find copies. \"Photos & videos\" is enough to start." + if (offersLimited) " Then tap \"Allow all\"." else "")
                Bullet(Icons.Rounded.Lock, "Everything is checked on your device. Nothing is uploaded.")
                Bullet(Icons.Rounded.RestoreFromTrash, "Nothing is cleaned until you say so.")
                Bullet(Icons.Rounded.FolderOpen, "\"All files\" also covers documents, downloads and APKs. You turn it on in Android's settings.")
            }
        },
        confirmButton = { Button(onClick = onMedia) { Text("Photos & videos") } },
        dismissButton = { TextButton(onClick = onFull) { Text("All files") } }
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

/** Photos & videos only, or only the ones they chose: says what is left out and offers more. The only place that asks again. */
@Composable
fun LimitedAccessBanner(
    onlyChosen: Boolean,
    onUpgrade: () -> Unit,
    modifier: Modifier = Modifier,
    text: String = "Allow full access to also find duplicate documents, downloads and APKs."
) {
    Card(
        modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer)
    ) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.PhotoLibrary, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (onlyChosen) "Only the photos you chose" else "Photos & videos only",
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
                Text(
                    if (onlyChosen) "Cloneout works with just those. Allow all of them to find every copy." else text,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer
                )
            }
            Spacer(Modifier.width(8.dp))
            TextButton(onClick = onUpgrade) { Text(if (onlyChosen) "Allow all" else "Allow") }
        }
    }
}

