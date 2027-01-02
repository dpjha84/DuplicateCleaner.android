package com.dpjha.cloneout.ui

import com.dpjha.cloneout.cloud.CloudInfo
import com.dpjha.cloneout.cloud.CloudAccount
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.material.icons.rounded.Share
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.Chat
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.Composable
import com.dpjha.cloneout.ui.theme.cardBorder
import com.dpjha.cloneout.ui.theme.cardColors
import androidx.compose.material3.TextButton
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.clip
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.Tab
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.USUAL_KINDS
import com.dpjha.cloneout.data.StorageAccess
import com.dpjha.cloneout.data.Tool
import com.dpjha.cloneout.formatSize
import com.dpjha.cloneout.ui.theme.BrandIndigo

@Composable
fun HomeScreen(state: UiState, vm: MainViewModel, onScan: (Tool?) -> Unit, onUpgradeAccess: () -> Unit = {}) {
    val context = LocalContext.current
    val counts = state.homeCounts
    // Sizes appear once counted; a small spinner only while the first count runs.
    val counting = state.access != StorageAccess.NONE && counts == null
    val scan = @Composable {
        // Hero: free space, and the main scan.
        GradientCard {
            Column {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    AppMark(44.dp)
                    Spacer(Modifier.width(14.dp))
                    Column {
                        Text(
                            "Device storage",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                        Text(
                            state.storage?.let { "${formatSize(it.free)} free" } ?: "Free up space",
                            style = MaterialTheme.typography.headlineMedium,
                            color = Color.White
                        )
                    }
                }
                state.storage?.let { st ->
                    Spacer(Modifier.height(14.dp))
                    StorageBar(st.usedFraction)
                    Spacer(Modifier.height(6.dp))
                    Text(
                        (if (st.isLow) "Almost full · " else "") + "${formatSize(st.used)} of ${formatSize(st.total)} used",
                        style = MaterialTheme.typography.bodySmall,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
                Spacer(Modifier.height(20.dp))
                Button(
                    onClick = { onScan(null) },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.White,
                        contentColor = BrandIndigo,
                        disabledContainerColor = Color.White.copy(alpha = 0.4f),
                        disabledContentColor = BrandIndigo.copy(alpha = 0.5f)
                    ),
                    modifier = Modifier.fillMaxWidth().height(52.dp)
                ) {
                    Icon(Icons.Rounded.Search, null)
                    Spacer(Modifier.width(8.dp))
                    Text("Find duplicates", fontWeight = FontWeight.SemiBold)
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    promptHint(state.access)
                    // Narrowed down in Settings: say so, or missing results look like a fault.
                    ?: if (state.scanKinds.containsAll(USUAL_KINDS)) "One copy of every file always stays."
                    else "Scans ${state.scanKinds.size} of ${FileKind.entries.size} file types. Change in Settings.",
                    style = MaterialTheme.typography.bodySmall,
                    color = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.fillMaxWidth(),
                    textAlign = TextAlign.Center
                )
                Spacer(Modifier.height(16.dp))
                // Straight to a list, without the scan.
                HeroShortcuts(
                    Shortcut(CleanType.SCREENSHOTS.icon, "Screenshots", counts?.shotsBytes) { onScan(Tool.SCREENSHOTS) },
                    Shortcut(CleanType.LARGE.icon, "Large files", counts?.largeBytes) { onScan(Tool.LARGE) }
                )
                // Below everything about the device: the buttons above don't touch the clouds.
                val clouds = state.cloud.cards.filter { it.account != null }
                if (clouds.isNotEmpty()) {
                    HorizontalDivider(Modifier.padding(top = 16.dp), color = Color.White.copy(alpha = 0.25f))
                    clouds.forEach { c -> c.account?.let { CloudSpace(c.info, it) { vm.openCloud(c.info.id) } } }
                }
            }
        }

        if (state.access == StorageAccess.MEDIA) LimitedAccessBanner(state.onlyChosen, onUpgradeAccess)
    }
    val cleanups = @Composable {
        // The other storages. WhatsApp's files are on the device too: never add them up.
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionTitle("Also clean")
            ToolCard(
                Icons.Rounded.Chat, "WhatsApp", apps = WHATSAPP_APPS,
                // All it stores, and said so: a bare number would read as what a clean frees.
                subtitle = listOfNotNull(
                    counts?.waBytes?.takeIf { it > 0 }?.let { "Uses ${formatSize(it)}" }, "duplicate forwards, similar photos, old and sent files"
                ).joinToString(" · ").replaceFirstChar { it.uppercase() },
                counting = counting,
                onClick = { onScan(Tool.WHATSAPP) }
            )
            // One card per cloud provider, connected or not.
            state.cloud.cards.forEach { c ->
                val account = c.account
                ToolCard(
                    Icons.Rounded.Cloud, c.info.name, apps = listOfNotNull(c.info.app),
                    subtitle = "Duplicates, similar photos, screenshots, large files",
                    // What a clean can free, once a scan has counted it.
                    size = c.reclaimable.takeIf { account != null },
                    action = "Connect".takeIf { account == null },
                    onClick = { vm.openCloud(c.info.id) }
                )
            }
        }
    }
    val soFar = @Composable {
        // Impact so far, with a card to share it.
        if (state.lifetimeFreedBytes > 0) {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    StatCard(formatSize(state.lifetimeFreedBytes), "Freed so far", Icons.Rounded.Storage, Modifier.weight(1f))
                    StatCard("${state.lifetimeFiles}", "Files cleaned", Icons.Rounded.CleaningServices, Modifier.weight(1f))
                }
                TextButton(
                    onClick = { shareFreed(context, state.lifetimeFreedBytes) },
                    modifier = Modifier.align(Alignment.End)
                ) {
                    Icon(Icons.Rounded.Share, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Share")
                }
            }
        }

        // Trash teaser
        if (state.trashItems.isNotEmpty()) {
            Card(
                Modifier.fillMaxWidth().clickable { vm.setTab(Tab.TRASH) },
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)
            ) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconCircle(
                        Icons.Rounded.RestoreFromTrash,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        background = MaterialTheme.colorScheme.secondary.copy(alpha = 0.18f)
                    )
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text("${formatSize(state.trashBytes)} in Trash", style = MaterialTheme.typography.titleSmall)
                        Text(
                            "Empty it to free the space",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSecondaryContainer
                        )
                    }
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            }
        }
    }

    // Beside each other when there is more width than height; an upright tablet has the height for one column.
    val room = LocalRoom.current
    val two = room.width > room.height && columnsIn(room.width - 40.dp) > 1
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        if (two) {
            Row(Modifier.widthIn(max = 1100.dp), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) { scan(); soFar() }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(20.dp)) { cleanups() }
            }
        } else {
            Column(Modifier.widthIn(max = READING_WIDTH), verticalArrangement = Arrangement.spacedBy(20.dp)) {
                scan(); cleanups(); soFar()
            }
        }

        // Trust line
        Row(
            Modifier.fillMaxWidth().padding(bottom = 8.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                Icons.Rounded.Shield, null,
                Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.width(6.dp))
            Text(
                "Scanned on your device. Nothing is uploaded.",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/** How full a connected cloud account is, below the device's own space. */
@Composable
private fun CloudSpace(info: CloudInfo, account: CloudAccount, onClick: () -> Unit) {
    val total = account.total
    Row(
        Modifier.padding(top = 10.dp).fillMaxWidth().clip(MaterialTheme.shapes.medium).clickable(onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StorageIcon(listOfNotNull(info.app), Icons.Rounded.Cloud, 28.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(info.name + (total?.let { " · ${formatSize((it - account.used).coerceAtLeast(0))} free" } ?: ""), style = MaterialTheme.typography.labelLarge, color = Color.White)
            account.usedFraction?.let { StorageBar(it, 5.dp) }
            Text(
                if (total != null) "${formatSize(account.used)} of ${formatSize(total)} used" else "${formatSize(account.used)} used",
                style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f)
            )
        }
    }
}

private class Shortcut(val icon: androidx.compose.ui.graphics.vector.ImageVector, val title: String, val size: Long?, val onClick: () -> Unit)

/** Beside each other when the names fit, without the pictures if that is what it takes, else below each other. */
@Composable
private fun HeroShortcuts(vararg all: Shortcut) {
    val measurer = rememberTextMeasurer()
    val style = MaterialTheme.typography.labelLarge
    BoxWithConstraints {
        val widest = with(LocalDensity.current) { all.maxOf { measurer.measure(it.title, style).size.width }.toDp() } + 1.dp
        val room = (maxWidth - 10.dp) / 2 - 24.dp
        val beside = widest <= room
        val pictures = !beside || widest + 30.dp <= room
        if (beside) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { all.forEach { HeroShortcut(it, pictures, Modifier.weight(1f)) } }
        else Column(verticalArrangement = Arrangement.spacedBy(10.dp)) { all.forEach { HeroShortcut(it, pictures, Modifier.fillMaxWidth()) } }
    }
}

@Composable
private fun HeroShortcut(shortcut: Shortcut, picture: Boolean, modifier: Modifier) {
    val size = shortcut.size
    Row(
        modifier.clip(MaterialTheme.shapes.medium).background(Color.White.copy(alpha = 0.18f))
            .clickable(onClick = shortcut.onClick).heightIn(min = 52.dp).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        if (picture) {
            Icon(shortcut.icon, null, Modifier.size(20.dp), tint = Color.White)
            Spacer(Modifier.width(10.dp))
        }
        Column {
            Text(shortcut.title, style = MaterialTheme.typography.labelLarge, color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (size != null && size > 0) {
                Text(formatSize(size), style = MaterialTheme.typography.bodySmall, color = Color.White.copy(alpha = 0.85f))
            }
        }
    }
}

@Composable
internal fun ToolCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    /** What a clean can free. */
    size: Long? = null,
    counting: Boolean = false,
    /** A word instead of a size, e.g. "Connect". */
    action: String? = null,
    /** Apps whose icon stands for it, when installed. */
    apps: List<String> = emptyList(),
    onClick: () -> Unit
) {
    Card(
        Modifier.fillMaxWidth().clickable(onClick = onClick),
        colors = cardColors(),
        border = cardBorder()
    ) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            StorageIcon(apps, icon)
            Spacer(Modifier.width(14.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(
                    subtitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            when {
                action != null -> {
                    Spacer(Modifier.width(8.dp))
                    Text(action, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
                }
                size != null && size > 0 -> {
                    Spacer(Modifier.width(8.dp))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(formatSize(size), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                        Text("to clean", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                counting -> {
                    Spacer(Modifier.width(8.dp))
                    CircularProgressIndicator(Modifier.size(16.dp), strokeWidth = 2.dp)
                }
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
        }
    }
}

@Composable
fun ScanningScreen(state: UiState, vm: MainViewModel) {
    val p = state.progress
    val fraction = if (p.total > 0) (p.done.toFloat() / p.total).coerceIn(0f, 1f) else 0f

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(32.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(contentAlignment = Alignment.Center) {
            if (p.total > 0) {
                CircularProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.size(160.dp),
                    strokeWidth = 10.dp,
                    trackColor = MaterialTheme.colorScheme.primaryContainer
                )
                Text("${(fraction * 100).toInt()}%", style = MaterialTheme.typography.displaySmall)
            } else {
                CircularProgressIndicator(
                    modifier = Modifier.size(160.dp),
                    strokeWidth = 10.dp,
                    trackColor = MaterialTheme.colorScheme.primaryContainer
                )
                Icon(
                    Icons.Rounded.Search, null,
                    Modifier.size(48.dp),
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        Spacer(Modifier.height(28.dp))
        Text(p.message, style = MaterialTheme.typography.titleMedium)
        if (p.total > 0) {
            Spacer(Modifier.height(4.dp))
            Text(
                if (p.isBytes) "${formatSize(p.done)} of ${formatSize(p.total)}" else "${p.done} of ${p.total} files",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(28.dp))
        OutlinedButton(onClick = vm::cancelScan) {
            Icon(Icons.Rounded.Close, null, Modifier.size(18.dp))
            Spacer(Modifier.width(6.dp))
            Text("Cancel")
        }
    }
}
