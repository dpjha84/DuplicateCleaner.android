package com.dpjha.cloneout.billing

import android.app.Activity
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.dpjha.cloneout.telemetry.Telemetry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * One-time "Pro" unlock through Google Play Billing.
 * Create an in-app product (not a subscription) with ID [PRO_PRODUCT_ID] in Play Console.
 */
class BillingManager(
    private val store: StoreClient,
    private val entitlements: Entitlements
) {

    private val _isPro = MutableStateFlow(entitlements.isProCached)
    val isPro: StateFlow<Boolean> = _isPro.asStateFlow()

    private val _price = MutableStateFlow<String?>(null)
    val price: StateFlow<String?> = _price.asStateFlow()

    /** True when Play could not give us the product (not installed from Play, product missing, no store). */
    private val _unavailable = MutableStateFlow(false)
    val storeUnavailable: StateFlow<Boolean> = _unavailable.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    /** Bumped when a purchase completes, so an older, slower ownership query can't undo it. */
    private var purchaseEpoch = 0
    /** The user tapped Restore and is waiting for an answer. */
    private var restorePending = false
    private var connecting = false

    private var product: StoreProduct? = null

    init {
        store.setPurchaseListener(::onPurchasesUpdated)
    }

    fun connect() {
        if (store.isReady) {
            loadProduct()
            refresh()
            return
        }
        if (connecting) return
        connecting = true
        store.connect(
            onResult = { code ->
                connecting = false
                if (code == BillingResponseCode.OK) {
                    loadProduct()
                    refresh()
                } else {
                    _unavailable.value = true
                    Telemetry.event("billing_setup_failed", "code" to code)
                    if (restorePending) {
                        restorePending = false
                        _events.tryEmit("Couldn't reach Google Play. Check your connection and try again.")
                    }
                }
            },
            // Reconnects on the next connect() / purchase attempt.
            onDisconnected = { connecting = false }
        )
    }

    private fun loadProduct() {
        store.queryProduct { code, found ->
            if (code == BillingResponseCode.OK) {
                product = found
                _price.value = found?.price
                _unavailable.value = found == null
                if (found == null) Telemetry.event("billing_product_missing")
            } else {
                _unavailable.value = true
                Telemetry.event("billing_product_failed", "code" to code)
            }
        }
    }

    /** Re-checks what the user owns. Also serves as "Restore purchase". */
    fun refresh(userInitiated: Boolean = false) {
        if (userInitiated) restorePending = true
        if (!store.isReady) {
            connect()
            return
        }
        val epoch = purchaseEpoch
        store.queryPurchases { code, purchases ->
            val manual = restorePending
            restorePending = false
            if (code == BillingResponseCode.OK) {
                val owned = purchases.filter { it.purchased }
                Telemetry.event(
                    "pro_status_check",
                    "owned" to owned.size,
                    "cached" to entitlements.isProCached,
                    "manual" to manual
                )
                owned.forEach(::acknowledgeIfNeeded)
                // A purchase finished while this query was running: its answer may be out of date, so it
                // may confirm Pro but must not take it away.
                if (owned.isNotEmpty() || epoch == purchaseEpoch) setPro(owned.isNotEmpty())
                if (manual) {
                    Telemetry.event("restore_purchase_result", "found" to owned.isNotEmpty())
                    _events.tryEmit(
                        if (owned.isNotEmpty()) "Pro restored. Thank you!"
                        else "No Pro purchase found for this Google account."
                    )
                }
            } else {
                Telemetry.event("pro_status_check", "code" to code, "cached" to entitlements.isProCached, "manual" to manual)
                if (manual) {
                    Telemetry.event("restore_purchase_result", "found" to false, "code" to code)
                    _events.tryEmit("Couldn't reach Google Play. Check your connection and try again.")
                }
            }
        }
    }

    fun launchPurchase(activity: Activity) {
        val p = product
        if (!store.isReady || p == null) {
            Telemetry.event("purchase_blocked", "store_unavailable" to _unavailable.value)
            _events.tryEmit(
                if (_unavailable.value) "Couldn't reach Google Play. Check your connection and try again. Purchases need the Play Store version of Cloneout."
                else "Store isn't ready yet. Check your connection and try again."
            )
            connect()
            return
        }
        Telemetry.event(
            "begin_checkout",
            "item_id" to PRO_PRODUCT_ID, "value" to (p.priceMicros / 1_000_000.0), "currency" to p.currency
        )
        when (val code = store.launchCheckout(activity, p)) {
            BillingResponseCode.OK -> Unit
            BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
            else -> {
                Telemetry.event("purchase_error", "code" to code, "stage" to "launch")
                _events.tryEmit("Couldn't open the purchase screen. Please try again.")
            }
        }
    }

    private fun onPurchasesUpdated(code: Int, purchases: List<StorePurchase>) {
        when (code) {
            BillingResponseCode.OK -> {
                if (purchases.any { it.pending }) {
                    Telemetry.event("purchase_pending")
                    _events.tryEmit("Payment pending. Pro unlocks when it completes.")
                }
                val owned = purchases.filter { it.purchased }
                if (owned.isNotEmpty()) {
                    purchaseEpoch++
                    owned.forEach(::acknowledgeIfNeeded)
                    setPro(true)
                    Telemetry.event(
                        "purchase",
                        "item_id" to PRO_PRODUCT_ID,
                        "value" to ((product?.priceMicros ?: 0L) / 1_000_000.0),
                        "currency" to (product?.currency ?: ""),
                        "transaction_id" to owned.first().orderId
                    )
                    _events.tryEmit("Thank you! Pro is unlocked.")
                }
            }
            BillingResponseCode.USER_CANCELED -> Telemetry.event("purchase_cancel")
            BillingResponseCode.ITEM_ALREADY_OWNED -> refresh()
            else -> {
                Telemetry.event("purchase_error", "code" to code, "stage" to "result")
                _events.tryEmit("The purchase didn't complete. If you were charged, tap Restore purchase in Settings.")
                refresh() // if the payment did go through, Pro unlocks right away
            }
        }
    }

    private fun acknowledgeIfNeeded(p: StorePurchase) {
        if (!p.acknowledged) store.acknowledge(p.token)
    }

    private fun setPro(value: Boolean) {
        entitlements.isProCached = value
        _isPro.value = value
    }

    companion object {
        const val PRO_PRODUCT_ID = "pro_unlock"
    }
}
