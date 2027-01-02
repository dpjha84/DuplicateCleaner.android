@file:OptIn(ExperimentalLayoutApi::class)

package com.dpjha.cloneout.ui

import androidx.compose.material.icons.rounded.Cloud
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DeleteForever
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.PrivacyTip
import androidx.compose.material.icons.rounded.RestoreFromTrash
import androidx.compose.material.icons.rounded.Storage
import androidx.compose.material.icons.rounded.Verified
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import com.dpjha.cloneout.ui.theme.cardBorder
import com.dpjha.cloneout.ui.theme.cardColors
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.dpjha.cloneout.BuildConfig
import com.dpjha.cloneout.CleanType
import com.dpjha.cloneout.MainViewModel
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.data.CleanMode
import com.dpjha.cloneout.data.FileKind
import com.dpjha.cloneout.data.ThemeMode
import com.dpjha.cloneout.formatSize

@Composable
fun SettingsScreen(state: UiState, vm: MainViewModel, pro: ProActions) {
    val context = LocalContext.current
    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .wrapContentWidth()
            .widthIn(max = READING_WIDTH)
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        Text("Settings", style = MaterialTheme.typography.headlineSmall)

        PlanCard(state, pro)

        if (state.lifetimeFreedBytes > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                StatCard(formatSize(state.lifetimeFreedBytes), "Freed", Icons.Rounded.Storage, Modifier.weight(1f))
                StatCard("${state.lifetimeFiles}", "Files cleaned", Icons.Rounded.CleaningServices, Modifier.weight(1f))
            }
        }

        Section("Duplicate scan") {
            Text("File types", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                FileKind.entries.forEach { kind ->
                    val on = kind in state.scanKinds
                    FilterChip(
                        selected = on,
                        onClick = { vm.toggleKind(kind) },
                        label = { Text(kind.label) },
                        leadingIcon = { Icon(if (on) Icons.Rounded.Check else kind.icon, null, Modifier.size(18.dp)) }
                    )
                }
            }
            Text("File size", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            val options = listOf(1024L to "Any", 100L * 1024 to "100 KB+", 1024L * 1024 to "1 MB+", 10L * 1024 * 1024 to "10 MB+")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                options.forEach { (bytes, label) ->
                    FilterChip(
                        selected = state.minSizeBytes == bytes,
                        onClick = { vm.setMinSize(bytes) },
                        label = { Text(label) }
                    )
                }
            }
        }

        Section("Ticked for you") {
            TickChoice(CleanType.SCREENSHOTS, state.tickRules, vm::setTickRules)
            TickChoice(CleanType.LARGE, state.tickRules, vm::setTickRules)
            if (state.cloud.cards.isNotEmpty()) Text(
                "Videos in cloud storage are never ticked for their age.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }

        Section("When cleaning") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = state.cleanMode == CleanMode.TRASH,
                    onClick = { vm.setCleanMode(CleanMode.TRASH) },
                    label = { Text("Move to Trash") },
                    leadingIcon = { Icon(Icons.Rounded.RestoreFromTrash, null, Modifier.size(18.dp)) }
                )
                FilterChip(
                    selected = state.cleanMode == CleanMode.DELETE,
                    onClick = { vm.setCleanMode(CleanMode.DELETE) },
                    label = { Text("Delete now") },
                    leadingIcon = { Icon(Icons.Rounded.DeleteForever, null, Modifier.size(18.dp)) }
                )
            }
        }

        Section("Reminders") {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Weekly check")
                    Text(
                        "A notification when new duplicates or WhatsApp media pile up",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = state.weeklyCheck, onCheckedChange = vm::setWeeklyCheck)
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Low storage alert")
                    Text(
                        "A notification when your device is almost full",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = state.lowStorageAlert, onCheckedChange = vm::setLowStorageAlert)
            }
        }

        val connected = state.cloud.cards.filter { it.account != null }
        if (connected.isNotEmpty()) {
            Section("Cloud storage") {
                connected.forEach { c ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        StorageIcon(listOfNotNull(c.info.app), Icons.Rounded.Cloud, 32.dp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(c.info.name)
                            Text(
                                c.account?.email.orEmpty(),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        TextButton(onClick = { vm.disconnectCloud(c.info.id) }) { Text("Disconnect") }
                    }
                }
            }
        }

        Section("Appearance") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(ThemeMode.SYSTEM to "System", ThemeMode.LIGHT to "Light", ThemeMode.DARK to "Dark").forEach { (m, l) ->
                    FilterChip(selected = state.themeMode == m, onClick = { vm.setThemeMode(m) }, label = { Text(l) })
                }
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("Match wallpaper colors", Modifier.weight(1f))
                    Switch(checked = state.dynamicColor, onCheckedChange = vm::setDynamicColor)
                }
            }
        }

        Section("About") {
            if (BuildConfig.PRIVACY_URL.isNotEmpty()) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable {
                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(BuildConfig.PRIVACY_URL)))
                        }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.PrivacyTip, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("Privacy policy", Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            }
            val activity = context as? android.app.Activity
            if (activity != null && !state.isPro && com.dpjha.cloneout.ads.ConsentManager.privacyOptionsRequired(activity)) {
                Row(
                    Modifier
                        .fillMaxWidth()
                        .clickable { com.dpjha.cloneout.ads.ConsentManager.showPrivacyOptions(activity) }
                        .padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(Icons.Rounded.PrivacyTip, null, tint = MaterialTheme.colorScheme.primary)
                    Spacer(Modifier.width(12.dp))
                    Text("Ad privacy choices", Modifier.weight(1f))
                    Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null)
                }
            }
            Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text("Share anonymous usage data")
                    Text(
                        "Helps fix bugs and improve Cloneout. Never includes your files or their names.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(Modifier.width(12.dp))
                Switch(checked = state.shareUsage, onCheckedChange = vm::setShareUsage)
            }
            // Seven quick taps switch the testing aid on or off (shows the Free plan; never grants Pro).
            var taps by remember { mutableStateOf(0) }
            Text(
                "Version ${BuildConfig.VERSION_NAME} · No account needed · Your files are never uploaded" +
                    if (state.testFree) " · TEST MODE: showing Free" else "",
                style = MaterialTheme.typography.bodySmall,
                color = if (state.testFree) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.clickable {
                    taps += 1
                    if (taps >= 7) { taps = 0; vm.toggleTestFree() }
                }
            )
            if (state.testFree) {
                val info = remember(state.freeTotal, state.freeRemaining, state.adsLeftToday) { vm.allowanceDiagnostics() }
                Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun Section(title: String, content: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionTitle(title)
        content()
    }
}

@Composable
private fun PlanCard(state: UiState, pro: ProActions) {
    if (state.isPro) {
        GradientCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Rounded.Verified, null, tint = Color.White, modifier = Modifier.size(32.dp))
                Spacer(Modifier.width(14.dp))
                Column {
                    Text("Pro", style = MaterialTheme.typography.titleLarge, color = Color.White)
                    Text(
                        "Unlimited cleanup, no ads. Thank you!",
                        style = MaterialTheme.typography.bodyMedium,
                        color = Color.White.copy(alpha = 0.85f)
                    )
                }
            }
        }
        return
    }
    val used = (state.freeTotal - state.freeRemaining).coerceAtLeast(0)
    val fraction = if (state.freeTotal > 0) (used.toFloat() / state.freeTotal).coerceIn(0f, 1f) else 0f
    Card(
        Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        colors = cardColors(),
        border = cardBorder()
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconCircle(Icons.Rounded.WorkspacePremium)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Free plan", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "${formatSize(state.freeRemaining)} of ${formatSize(state.freeTotal)} free cleanup left. One-time, not monthly.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            LinearProgressIndicator(progress = { fraction }, modifier = Modifier.fillMaxWidth().height(8.dp))
            Button(onClick = pro.openPaywall, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Rounded.Lock, null, Modifier.size(18.dp))
                Spacer(Modifier.width(8.dp))
                Text(state.proPrice?.let { "Unlock Pro · $it" } ?: "Unlock Pro")
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = pro.watchAd,
                    enabled = state.rewardReady && state.adsLeftToday > 0,
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Rounded.PlayCircle, null, Modifier.size(18.dp))
                    Spacer(Modifier.width(4.dp))
                    Text(
                        if (state.adsLeftToday > 0) "+${com.dpjha.cloneout.billing.Entitlements.REWARD_BYTES shr 20} MB"
                        else "Back tomorrow",
                        maxLines = 1,
                        softWrap = false,
                        style = MaterialTheme.typography.labelLarge
                    )
                }
                TextButton(onClick = pro.restore, modifier = Modifier.weight(1f)) {
                    Text("Restore purchase", maxLines = 1)
                }
            }
            Text(
                "Free top-ups from ads: ${state.adsLeftToday} of ${com.dpjha.cloneout.billing.Entitlements.MAX_ADS_PER_DAY} left today",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
