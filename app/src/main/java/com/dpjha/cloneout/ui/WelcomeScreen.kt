package com.dpjha.cloneout.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PhotoLibrary
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.dpjha.cloneout.cloud.CloudCard
import com.dpjha.cloneout.data.StorageInfo
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.ui.theme.BrandIndigo
import com.dpjha.cloneout.ui.theme.brandGradient

/**
 * The first thing a new user sees: their own phone's storage, what the app does about it, and one button that
 * goes straight to the first scan. Shown once. Only true numbers here, no invented savings.
 */
@Composable
fun WelcomeScreen(
    storage: StorageInfo?,
    clouds: List<CloudCard>,
    onScan: () -> Unit,
    onCloud: (String) -> Unit,
    onSkip: () -> Unit
) {
    Column(Modifier.fillMaxSize().background(brandGradient()).safeDrawingPadding()) {
        TextButton(
            onClick = onSkip,
            colors = ButtonDefaults.textButtonColors(contentColor = Color.White),
            modifier = Modifier.align(Alignment.End).padding(horizontal = 8.dp)
        ) { Text("Skip") }

        // Scrolls on small screens and big fonts; the buttons below always stay in reach.
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(8.dp))
            AppMark(76.dp)
            Spacer(Modifier.height(20.dp))
            Text("Make room again", style = MaterialTheme.typography.headlineLarge, color = Color.White, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(
                "Cloneout finds the copies and clutter filling your storage.",
                style = MaterialTheme.typography.bodyLarge,
                color = Color.White.copy(alpha = 0.85f),
                textAlign = TextAlign.Center
            )
            if (storage != null) {
                Spacer(Modifier.height(28.dp))
                StorageBar(storage.usedFraction, height = 14.dp)
                Spacer(Modifier.height(10.dp))
                Text(
                    "${formatSize(storage.used)} of ${formatSize(storage.total)} used",
                    style = MaterialTheme.typography.titleMedium,
                    color = Color.White
                )
            }
            Spacer(Modifier.height(28.dp))
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Promise(Icons.Rounded.PhotoLibrary, "Duplicate photos, WhatsApp clutter, old screenshots and large files")
                if (clouds.isNotEmpty()) Promise(Icons.Rounded.Cloud, "Extra copies in ${clouds.joinToString(" and ") { it.info.name }} too")
                Promise(Icons.Rounded.RestoreFromTrash, "You pick what goes, and can restore it")
                Promise(Icons.Rounded.Lock, "Your files are never uploaded")
            }
            Spacer(Modifier.height(20.dp))
        }

        Column(Modifier.padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = onScan,
                colors = ButtonDefaults.buttonColors(containerColor = Color.White, contentColor = BrandIndigo),
                modifier = Modifier.fillMaxWidth().heightIn(min = 56.dp)
            ) {
                Icon(Icons.Rounded.Search, null)
                Spacer(Modifier.width(8.dp))
                Text("Scan my phone", fontWeight = FontWeight.SemiBold)
            }
            clouds.take(2).forEach { c ->
                OutlinedButton(
                    onClick = { onCloud(c.info.id) },
                    colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.White),
                    border = androidx.compose.foundation.BorderStroke(1.dp, Color.White.copy(alpha = 0.6f)),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 52.dp)
                ) {
                    Icon(Icons.Rounded.Cloud, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Scan ${c.info.name}", fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

@Composable
private fun Promise(icon: ImageVector, text: String) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp), contentAlignment = Alignment.Center) { Icon(icon, null, tint = Color.White) }
        Spacer(Modifier.width(14.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium, color = Color.White)
    }
}
