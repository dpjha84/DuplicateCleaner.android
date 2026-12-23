package com.dpjha.cloneout.billing

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.lifecycle.Lifecycle
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.dpjha.cloneout.telemetry.Telemetry
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference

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

    /** The user tapped Buy and is waiting for the store: checkout opens by itself once it is ready. */
    private val _buyWaiting = MutableStateFlow(false)
    val buyWaiting: StateFlow<Boolean> = _buyWaiting.asStateFlow()

    private val _events = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val events: SharedFlow<String> = _events.asSharedFlow()

    /** Bumped when a purchase completes, so an older, slower ownership query can't undo it. */
    private var purchaseEpoch = 0
    /** The user tapped Restore and is waiting for an answer. */
    private var restorePending = false
    private var connecting = false

    private var product: StoreProduct? = null

    /** A Buy tap the store wasn't ready for. The activity is held weakly: a closed screen can't check out. */
    private class PendingBuy(val activity: WeakReference<ComponentActivity>, val from: String)
    private var pendingBuy: PendingBuy? = null
    /** Where the last checkout was started from, for the events that follow it. */
    private var checkoutFrom = "unknown"
    private var checkoutAt = -CHECKOUT_GUARD_MS
    private val handler = Handler(Looper.getMainLooper())
    private val buyTimeout = Runnable {
        connecting = false // it never answered: let Retry start over
        failPendingBuy(CANT_REACH)
    }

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
                    failWaiting()
                }
            },
            onDisconnected = {
                val wasConnecting = connecting
                connecting = false
                // No price and nothing on its way: offer Retry rather than "Loading price…" for ever.
                if (product == null) _unavailable.value = true
                // Dropped before it ever answered: whoever is waiting must hear about it.
                if (wasConnecting) failWaiting()
            }
        )
    }

    /** Someone was waiting for a connection that didn't happen. */
    private fun failWaiting() {
        failPendingBuy(CANT_REACH)
        if (restorePending) {
            restorePending = false
            _events.tryEmit(CANT_REACH)
        }
    }

    /** The Pro screen opened: make sure there is a live connection and a current price. */
    fun prepare() {
        if (store.isReady) loadProduct() else connect()
    }

    private fun loadProduct() {
        store.queryProduct { code, found ->
            if (code == BillingResponseCode.OK) {
                product = found
                _price.value = found?.price
                _unavailable.value = found == null
                if (found == null) {
                    Telemetry.event("billing_product_missing")
                    failPendingBuy("Pro isn't available here. Purchases need the Play Store version of Cloneout.")
                } else {
                    resumePendingBuy(found)
                }
            } else {
                _unavailable.value = true
                Telemetry.event("billing_product_failed", "code" to code)
                failPendingBuy(CANT_REACH)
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
                        when {
                            owned.isNotEmpty() -> "Pro restored. Thank you!"
                            purchases.any { it.pending } -> PAYMENT_PENDING
                            else -> "No Pro purchase found for this Google account."
                        }
                    )
                }
            } else {
                Telemetry.event("pro_status_check", "code" to code, "cached" to entitlements.isProCached, "manual" to manual)
                if (manual) {
                    Telemetry.event("restore_purchase_result", "found" to false, "code" to code)
                    _events.tryEmit(CANT_REACH)
                }
            }
        }
    }

    /**
     * Opens Google Play's checkout, or, when the store isn't ready, connects first and then carries on to
     * the checkout the user asked for. [from] is the screen that led to the Pro screen.
     */
    fun buy(activity: ComponentActivity, from: String) {
        // A second tap while waiting, or while checkout is opening, must not start another one.
        if (pendingBuy != null || SystemClock.elapsedRealtime() - checkoutAt < CHECKOUT_GUARD_MS) return
        val p = product
        if (store.isReady && p != null) {
            checkout(activity, p, from, waited = false)
            return
        }
        Telemetry.event("purchase_blocked", "store_unavailable" to _unavailable.value, "from" to from)
        pendingBuy = PendingBuy(WeakReference(activity), from)
        _buyWaiting.value = true
        handler.postDelayed(buyTimeout, BUY_WAIT_MS)
        prepare()
    }

    /** The Pro screen was closed: a purchase still waiting for the store is off. */
    fun cancelPendingBuy() {
        takePendingBuy()
    }

    private fun takePendingBuy(): PendingBuy? {
        val waiting = pendingBuy
        pendingBuy = null
        _buyWaiting.value = false
        handler.removeCallbacks(buyTimeout)
        return waiting
    }

    private fun failPendingBuy(message: String) {
        val waiting = takePendingBuy() ?: return
        if (product == null) _unavailable.value = true
        Telemetry.event("purchase_wait_failed", "from" to waiting.from)
        _events.tryEmit(message)
    }

    private fun resumePendingBuy(p: StoreProduct) {
        val waiting = takePendingBuy() ?: return
        // The user left the app or the screen was rebuilt meanwhile: don't throw a checkout at them.
        val activity = waiting.activity.get()
            ?.takeIf { it.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) } ?: return
        checkout(activity, p, waiting.from, waited = true)
    }

    private fun checkout(activity: ComponentActivity, p: StoreProduct, from: String, waited: Boolean) {
        checkoutFrom = from
        Telemetry.event(
            "begin_checkout",
            "item_id" to PRO_PRODUCT_ID, "value" to (p.priceMicros / 1_000_000.0), "currency" to p.currency,
            "from" to from, "waited" to waited
        )
        when (val code = store.launchCheckout(activity, p)) {
            BillingResponseCode.OK -> checkoutAt = SystemClock.elapsedRealtime()
            BillingResponseCode.ITEM_ALREADY_OWNED -> refresh(userInitiated = true)
            else -> {
                Telemetry.event("purchase_error", "code" to code, "stage" to "launch", "from" to from)
                _events.tryEmit("Couldn't open the purchase screen. Please try again.")
            }
        }
    }

    private fun onPurchasesUpdated(code: Int, purchases: List<StorePurchase>) {
        checkoutAt = -CHECKOUT_GUARD_MS
        when (code) {
            BillingResponseCode.OK -> {
                if (purchases.any { it.pending }) {
                    Telemetry.event("purchase_pending", "from" to checkoutFrom)
                    _events.tryEmit(PAYMENT_PENDING)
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
                        "transaction_id" to owned.first().orderId,
                        "from" to checkoutFrom
                    )
                    _events.tryEmit("Thank you! Pro is unlocked.")
                }
            }
            BillingResponseCode.USER_CANCELED -> Telemetry.event("purchase_cancel", "from" to checkoutFrom)
            BillingResponseCode.ITEM_ALREADY_OWNED -> refresh(userInitiated = true)
            else -> {
                Telemetry.event("purchase_error", "code" to code, "stage" to "result", "from" to checkoutFrom)
                _events.tryEmit("The purchase didn't complete. If you were charged, tap Restore purchase.")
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
        /** How long a Buy tap waits for the store before giving up with a message. */
        private const val BUY_WAIT_MS = 15_000L
        /** Google's checkout sheet takes a moment to cover the button; ignore taps until then. */
        private const val CHECKOUT_GUARD_MS = 3_000L
        private const val CANT_REACH = "Couldn't reach Google Play. Check your connection and try again."
        private const val PAYMENT_PENDING = "Payment pending. Pro unlocks when it completes."
    }
}
