package com.dpjha.cloneout.billing

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.ProductDetails
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams

/** The Pro product as the store describes it. [details] is what Play needs back to open checkout. */
class StoreProduct(val price: String?, val priceMicros: Long, val currency: String, val details: Any? = null)

/** A purchase of the Pro product. */
class StorePurchase(
    val purchased: Boolean,
    val pending: Boolean,
    val acknowledged: Boolean,
    val token: String,
    val orderId: String?
)

/**
 * The few Google Play calls [BillingManager] needs. Kept apart from its logic so UI tests can stand in
 * for the store (dropped connection, slow price, errors). Codes are BillingResponseCode values, and every
 * callback runs on the main thread.
 */
interface StoreClient {
    val isReady: Boolean

    /** Play's answer to a checkout, whenever it arrives. */
    fun setPurchaseListener(listener: (code: Int, purchases: List<StorePurchase>) -> Unit)
    fun connect(onResult: (code: Int) -> Unit, onDisconnected: () -> Unit)
    fun queryProduct(onResult: (code: Int, product: StoreProduct?) -> Unit)
    fun queryPurchases(onResult: (code: Int, purchases: List<StorePurchase>) -> Unit)
    fun launchCheckout(activity: Activity, product: StoreProduct): Int
    fun acknowledge(token: String)
}

/** The real store, through Google Play Billing. */
class PlayStoreClient(context: Context) : StoreClient {

    private val main = Handler(Looper.getMainLooper())
    private var purchaseListener: (Int, List<StorePurchase>) -> Unit = { _, _ -> }

    private val client: BillingClient = BillingClient.newBuilder(context.applicationContext)
        .setListener { result, purchases ->
            main.post { purchaseListener(result.responseCode, purchases.orEmpty().toStore()) }
        }
        .enablePendingPurchases(
            PendingPurchasesParams.newBuilder().enableOneTimeProducts().build()
        )
        .build()

    override val isReady: Boolean get() = client.isReady

    override fun setPurchaseListener(listener: (Int, List<StorePurchase>) -> Unit) {
        purchaseListener = listener
    }

    override fun connect(onResult: (Int) -> Unit, onDisconnected: () -> Unit) {
        client.startConnection(object : BillingClientStateListener {
            override fun onBillingSetupFinished(result: BillingResult) {
                main.post { onResult(result.responseCode) }
            }

            override fun onBillingServiceDisconnected() {
                main.post { onDisconnected() }
            }
        })
    }

    override fun queryProduct(onResult: (Int, StoreProduct?) -> Unit) {
        val params = QueryProductDetailsParams.newBuilder()
            .setProductList(
                listOf(
                    QueryProductDetailsParams.Product.newBuilder()
                        .setProductId(BillingManager.PRO_PRODUCT_ID)
                        .setProductType(BillingClient.ProductType.INAPP)
                        .build()
                )
            )
            .build()
        client.queryProductDetailsAsync(params) { result, queryResult ->
            val product = queryResult.productDetailsList.firstOrNull()?.let { d ->
                val offer = d.oneTimePurchaseOfferDetails
                StoreProduct(offer?.formattedPrice, offer?.priceAmountMicros ?: 0L, offer?.priceCurrencyCode ?: "", d)
            }
            main.post { onResult(result.responseCode, product) }
        }
    }

    override fun queryPurchases(onResult: (Int, List<StorePurchase>) -> Unit) {
        val params = QueryPurchasesParams.newBuilder().setProductType(BillingClient.ProductType.INAPP).build()
        client.queryPurchasesAsync(params) { result, purchases ->
            main.post { onResult(result.responseCode, purchases.toStore()) }
        }
    }

    override fun launchCheckout(activity: Activity, product: StoreProduct): Int {
        val flow = BillingFlowParams.newBuilder()
            .setProductDetailsParamsList(
                listOf(
                    BillingFlowParams.ProductDetailsParams.newBuilder()
                        .setProductDetails(product.details as ProductDetails)
                        .build()
                )
            )
            .build()
        return client.launchBillingFlow(activity, flow).responseCode
    }

    override fun acknowledge(token: String) {
        client.acknowledgePurchase(
            AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()
        ) { /* Play refunds unacknowledged purchases after 3 days; retried on the next refresh(). */ }
    }

    private fun List<Purchase>.toStore(): List<StorePurchase> =
        filter { it.products.contains(BillingManager.PRO_PRODUCT_ID) }.map {
            StorePurchase(
                purchased = it.purchaseState == Purchase.PurchaseState.PURCHASED,
                pending = it.purchaseState == Purchase.PurchaseState.PENDING,
                acknowledged = it.isAcknowledged,
                token = it.purchaseToken,
                orderId = it.orderId
            )
        }
}
