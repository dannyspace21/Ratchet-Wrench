// ProBilling.kt (Google Play build) — buying and restoring Ratchet Wrench Pro through Google Play Billing (D164).
// Pro is one product, bought once (ProPurchase.PRODUCT_ID), never used up.  Everything happens between this phone and
// Google Play: no server of ours sees the purchase.  The answer is kept on the phone (SecureStore.proUnlocked) so Pro
// works offline; only a full answer from Play can turn it off again (a refund).  The direct build's copy does nothing.
package com.ratchetwrench.app

import android.app.Activity
import android.content.Context
import com.android.billingclient.api.AcknowledgePurchaseParams
import com.android.billingclient.api.BillingClient
import com.android.billingclient.api.BillingClient.BillingResponseCode
import com.android.billingclient.api.BillingClient.ProductType
import com.android.billingclient.api.BillingClientStateListener
import com.android.billingclient.api.BillingFlowParams
import com.android.billingclient.api.BillingResult
import com.android.billingclient.api.PendingPurchasesParams
import com.android.billingclient.api.Purchase
import com.android.billingclient.api.QueryProductDetailsParams
import com.android.billingclient.api.QueryPurchasesParams
import com.android.billingclient.api.acknowledgePurchase
import com.android.billingclient.api.queryProductDetails
import com.android.billingclient.api.queryPurchasesAsync
import com.ratchetwrench.app.domain.ProPurchase
import com.ratchetwrench.app.ui.Pro
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume

object ProBilling {
    /** This build sells Pro, so the Pro screen shows Unlock Pro and Restore purchase. */
    const val AVAILABLE = true

    // An error from Play never closes the app: it becomes a message on the Pro screen.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate + CoroutineExceptionHandler { _, _ ->
        Pro.status.value = Pro.Status.Message(ProPurchase.NO_PLAY)
    })
    private var client: BillingClient? = null
    private var app: Context? = null

    private fun client(context: Context): BillingClient {
        val ctx = context.applicationContext.also { app = it }
        return client ?: BillingClient.newBuilder(ctx)
            .setListener { result, purchases -> scope.launch { onPurchase(result, purchases.orEmpty()) } }
            .enablePendingPurchases(PendingPurchasesParams.newBuilder().enableOneTimeProducts().build())
            .enableAutoServiceReconnection()
            .build().also { client = it }
    }

    private suspend fun connect(c: BillingClient): Boolean {
        if (c.isReady) return true
        return suspendCancellableCoroutine { cont ->
            c.startConnection(object : BillingClientStateListener {
                override fun onBillingSetupFinished(r: BillingResult) { if (cont.isActive) cont.resume(r.responseCode == BillingResponseCode.OK) }
                override fun onBillingServiceDisconnected() { if (cont.isActive) cont.resume(false) }
            })
        }
    }

    /**
     * Asks Play what this Google account owns, and saves the answer.  Runs each time the app comes to the front, which
     * restores Pro after a reinstall or on a new phone.  [tell]: the user pressed Restore purchase, so say what was found.
     */
    fun refresh(context: Context, tell: Boolean = false) {
        scope.launch {
            if (tell) Pro.status.value = Pro.Status.Working
            val c = client(context)
            val result = if (connect(c)) c.queryPurchasesAsync(QueryPurchasesParams.newBuilder().setProductType(ProductType.INAPP).build()) else null
            val answered = result?.billingResult?.responseCode == BillingResponseCode.OK
            val out = apply(context, answered, complete = true, result?.purchasesList.orEmpty())
            when {
                tell -> Pro.status.value = when {
                    !answered -> Pro.Status.Message(ProPurchase.NO_PLAY)
                    out.pro == true -> Pro.Status.Message(ProPurchase.RESTORED)
                    out.pending -> Pro.Status.Pending
                    else -> Pro.Status.Message(ProPurchase.NOTHING_TO_RESTORE)
                }
                out.pending -> Pro.status.value = Pro.Status.Pending
                out.pro == true && Pro.status.value == Pro.Status.Pending -> Pro.status.value = Pro.Status.Idle
            }
        }
    }

    /** Unlock Pro: opens Google Play's own payment sheet.  The result arrives in [onPurchase]. */
    fun buy(activity: Activity) {
        scope.launch {
            Pro.status.value = Pro.Status.Working
            val c = client(activity)
            if (!connect(c)) { Pro.status.value = Pro.Status.Message(ProPurchase.NO_PLAY); return@launch }
            val product = QueryProductDetailsParams.Product.newBuilder().setProductId(ProPurchase.PRODUCT_ID).setProductType(ProductType.INAPP).build()
            val found = c.queryProductDetails(QueryProductDetailsParams.newBuilder().setProductList(listOf(product)).build())
            val details = found.productDetailsList?.firstOrNull()
            if (found.billingResult.responseCode != BillingResponseCode.OK || details == null) {
                Pro.status.value = Pro.Status.Message(ProPurchase.NOT_FOR_SALE); return@launch
            }
            val flow = BillingFlowParams.newBuilder()
                .setProductDetailsParamsList(listOf(BillingFlowParams.ProductDetailsParams.newBuilder().setProductDetails(details).build()))
                .build()
            val r = c.launchBillingFlow(activity, flow)
            when (r.responseCode) {
                BillingResponseCode.OK -> Unit  // Play's sheet is open
                BillingResponseCode.ITEM_ALREADY_OWNED -> refresh(activity, tell = true)
                else -> Pro.status.value = Pro.Status.Message(ProPurchase.NOT_FINISHED)
            }
        }
    }

    private suspend fun onPurchase(result: BillingResult, purchases: List<Purchase>) {
        val ctx = app ?: return
        when (result.responseCode) {
            BillingResponseCode.OK -> {
                val out = apply(ctx, answered = true, complete = false, purchases)
                Pro.status.value = if (out.pending) Pro.Status.Pending else Pro.Status.Idle
            }
            BillingResponseCode.USER_CANCELED -> Pro.status.value = Pro.Status.Idle
            BillingResponseCode.ITEM_ALREADY_OWNED -> refresh(ctx, tell = true)
            else -> Pro.status.value = Pro.Status.Message(ProPurchase.NOT_FINISHED)
        }
    }

    /** Saves what Play said and confirms new purchases to Play (unconfirmed ones are refunded after 3 days). */
    private suspend fun apply(context: Context, answered: Boolean, complete: Boolean, purchases: List<Purchase>): ProPurchase.Outcome {
        val out = ProPurchase.decide(answered, complete, purchases.map {
            ProPurchase.Owned(it.products, when (it.purchaseState) {
                Purchase.PurchaseState.PURCHASED -> ProPurchase.State.PURCHASED
                Purchase.PurchaseState.PENDING -> ProPurchase.State.PENDING
                else -> ProPurchase.State.OTHER
            }, it.isAcknowledged, it.purchaseToken)
        })
        out.pro?.let { Pro.set(context, it) }
        // A confirmation that fails is tried again the next time the app opens.
        for (token in out.acknowledge) runCatching { client?.acknowledgePurchase(AcknowledgePurchaseParams.newBuilder().setPurchaseToken(token).build()) }
        return out
    }
}
