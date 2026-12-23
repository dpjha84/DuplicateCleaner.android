package com.dpjha.cloneout.ui

import android.app.Activity
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.dpjha.cloneout.billing.StoreClient
import com.dpjha.cloneout.billing.StoreProduct
import com.dpjha.cloneout.billing.StorePurchase

/**
 * Stands in for Google Play. Connections wait until the test answers them; once connected, the price and
 * purchase questions are answered at once. Call everything on the main thread.
 */
class FakeStore : StoreClient {
    override var isReady = false
    var product: StoreProduct? = StoreProduct("₹49.00", 49_000_000, "INR")
    var purchases: List<StorePurchase> = emptyList()
    var launchCode = BillingResponseCode.OK

    /** How often checkout was opened. */
    var launches = 0
    var connects = 0

    private var onResult: ((Int) -> Unit)? = null
    private var onDisconnected: (() -> Unit)? = null
    private var onPurchase: (Int, List<StorePurchase>) -> Unit = { _, _ -> }

    val connecting: Boolean get() = onResult != null

    /** Answers the open connection attempt. */
    fun answer(code: Int = BillingResponseCode.OK) {
        val cb = onResult ?: error("nobody is connecting")
        onResult = null
        isReady = code == BillingResponseCode.OK
        cb(code)
    }

    /** The Play Store service went away. */
    fun drop() {
        isReady = false
        onResult = null
        onDisconnected?.invoke()
    }

    /** Google's checkout sheet closed with this result. */
    fun checkoutResult(code: Int, purchases: List<StorePurchase> = emptyList()) = onPurchase(code, purchases)

    override fun setPurchaseListener(listener: (Int, List<StorePurchase>) -> Unit) { onPurchase = listener }

    override fun connect(onResult: (Int) -> Unit, onDisconnected: () -> Unit) {
        connects++
        this.onResult = onResult
        this.onDisconnected = onDisconnected
    }

    override fun queryProduct(onResult: (Int, StoreProduct?) -> Unit) = onResult(BillingResponseCode.OK, product)
    override fun queryPurchases(onResult: (Int, List<StorePurchase>) -> Unit) = onResult(BillingResponseCode.OK, purchases)
    override fun launchCheckout(activity: Activity, product: StoreProduct): Int { launches++; return launchCode }
    override fun acknowledge(token: String) = Unit
}
