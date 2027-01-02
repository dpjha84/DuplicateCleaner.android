package com.dpjha.cloneout.ui

import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.PlayCircle
import androidx.compose.material.icons.rounded.WorkspacePremium
import androidx.compose.material3.Button
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import com.dpjha.cloneout.BuildConfig
import com.dpjha.cloneout.SelectionSummary
import com.dpjha.cloneout.UiState
import com.dpjha.cloneout.billing.Entitlements
import com.dpjha.cloneout.formatSize
import com.google.android.gms.ads.AdRequest
import com.google.android.gms.ads.AdSize
import com.google.android.gms.ads.AdView

/** Everything the UI can do about Pro, bundled so screens don't need six separate callbacks. */
data class ProActions(
    val openPaywall: () -> Unit,
    val closePaywall: () -> Unit,
    val buy: () -> Unit,
    val watchAd: () -> Unit,
    val cleanFree: () -> Unit,
    val restore: () -> Unit
)

/** The height of [AdSize.BANNER] (320 x 50). */
val BANNER_HEIGHT = 50.dp
val BANNER_WIDTH = 320.dp

@Composable
fun BannerAd(modifier: Modifier = Modifier) {
    AndroidView(
        modifier = modifier,
        factory = { ctx ->
            AdView(ctx).apply {
                setAdSize(AdSize.BANNER)
                adUnitId = BuildConfig.ADMOB_BANNER_ID
                loadAd(AdRequest.Builder().build())
            }
        },
        onRelease = { it.destroy() }
    )
}

/**
 * The Pro screen. Over the free allowance it offers two choices: clean what fits free, or clean all of it
 * with Pro. Opened from elsewhere (Settings, the "free cleanup left" chip) it just offers Pro.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PaywallDialog(state: UiState, selected: SelectionSummary?, actions: ProActions) {
    val bytes = selected?.bytes ?: 0L
    val over = bytes > 0 && !state.fits(bytes)
    val free = remember(selected, state.freeRemaining) { if (over) state.freeSummary() else null }
    Dialog(onDismissRequest = actions.closePaywall) {
        androidx.compose.material3.Card(Modifier.widthIn(max = 480.dp).fillMaxWidth().padding(8.dp), shape = MaterialTheme.shapes.extraLarge) {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                GradientCard {
                    Column {
                        Icon(Icons.Rounded.WorkspacePremium, null, tint = Color.White, modifier = Modifier.size(36.dp))
                        Spacer(Modifier.height(10.dp))
                        Text(
                            if (over) "Free up ${formatSize(bytes)}" else "Go Pro",
                            style = MaterialTheme.typography.headlineSmall,
                            color = Color.White
                        )
                        Text(
                            when {
                                state.similarLocked -> "Cleaning similar photos is a Pro feature"
                                state.freeRemaining <= 0 -> "Your one-time free cleanup is used up"
                                else -> "${formatSize(state.freeRemaining)} of your one-time free cleanup left"
                            },
                            style = MaterialTheme.typography.bodyMedium,
                            color = Color.White.copy(alpha = 0.85f)
                        )
                    }
                }
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Always tappable: if the store isn't ready, the tap connects and then opens checkout.
                    Button(
                        onClick = actions.buy,
                        enabled = !state.buyWaiting,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                    ) {
                        Text(
                            when {
                                state.buyWaiting -> "Connecting to Google Play…"
                                state.proPrice != null && over -> "Clean all ${formatSize(bytes)} with Pro · ${state.proPrice}"
                                state.proPrice != null -> "Unlock Pro · ${state.proPrice}"
                                state.storeUnavailable -> "Store unavailable · Retry"
                                else -> "Loading price…"
                            },
                            textAlign = TextAlign.Center
                        )
                    }
                    if (free != null && free.count > 0) {
                        FilledTonalButton(
                            onClick = actions.cleanFree,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 50.dp)
                        ) {
                            Text(
                                "Clean ${formatSize(free.bytes)} free · " + if (free.count == 1) "1 file" else "${free.count} files",
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                    // Store and ad messages: the snackbar would be hidden behind this dialog.
                    state.paywallNotice?.let { notice ->
                        Text(
                            notice,
                            style = MaterialTheme.typography.bodyMedium,
                            textAlign = TextAlign.Center,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 4.dp)
                                .semantics { liveRegion = LiveRegionMode.Polite }
                        )
                    }
                    Spacer(Modifier.height(4.dp))
                    Perk("Clean similar photos")
                    Perk(if (state.cloud.cards.isEmpty()) "Unlimited cleanup" else "Unlimited cleanup, device and cloud")
                    Perk("No ads")
                    Perk("One payment, no subscription")
                    Perk("Works on any device with your Google account")
                    Spacer(Modifier.height(4.dp))
                    // Ads and the free allowance only apply to exact duplicates.
                    if (!state.similarLocked) OutlinedButton(
                        onClick = actions.watchAd,
                        enabled = state.rewardReady && state.adsLeftToday > 0,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(Icons.Rounded.PlayCircle, null, Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text(
                            when {
                                state.adsLeftToday <= 0 -> "Ad limit reached for today"
                                !state.rewardReady -> "Ad loading…"
                                else -> "+${formatSize(Entitlements.REWARD_BYTES)} for a short ad"
                            }
                        )
                    }
                    if (!state.similarLocked) Text(
                        "${state.adsLeftToday} of ${Entitlements.MAX_ADS_PER_DAY} ad top-ups left today",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.fillMaxWidth(),
                        textAlign = TextAlign.Center
                    )
                    // With a big font they don't fit side by side.
                    FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton(onClick = actions.restore) { Text("Restore purchase", maxLines = 1) }
                        TextButton(onClick = actions.closePaywall) { Text("Not now", maxLines = 1, softWrap = false) }
                    }
                }
            }
        }
    }
}

@Composable
private fun Perk(text: String) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(Icons.Rounded.Check, null, tint = MaterialTheme.colorScheme.secondary, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.bodyMedium)
    }
}
