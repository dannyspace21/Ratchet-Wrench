// ProPurchase.kt — what Google Play's answer means for Pro (D164).  Plain logic with no Play code, so the direct
// build's tests check it too.  The Play build's ProBilling (src/play) feeds it what Play returns.
package com.ratchetwrench.app.domain

object ProPurchase {
    /** The one-time product in Play Console (Monetize > Products > One-time products).  Never reuse or rename it. */
    const val PRODUCT_ID = "pro_unlock"

    enum class State { PURCHASED, PENDING, OTHER }

    /** One purchase as Play reports it. */
    data class Owned(val products: List<String>, val state: State, val acknowledged: Boolean, val token: String)

    /**
     * What to do with an answer from Play.
     * [pro] null = leave the phone's saved Pro as it is (Play didn't answer, or the answer was only news of a change).
     * [acknowledge] = purchase tokens to confirm to Play (an unconfirmed purchase is refunded by Play after 3 days).
     */
    data class Outcome(val pro: Boolean?, val pending: Boolean, val acknowledge: List<String>)

    /**
     * [answered]: Play answered OK.  [complete]: [purchases] is everything this account owns (a purchase query), not just
     * news of one change (a purchase that just finished).  Only a complete answer may turn Pro off: a refund or a cancelled
     * payment then drops it, while being offline or Play being busy never does.
     */
    fun decide(answered: Boolean, complete: Boolean, purchases: List<Owned>): Outcome {
        if (!answered) return Outcome(pro = null, pending = false, acknowledge = emptyList())
        val ours = purchases.filter { PRODUCT_ID in it.products }
        val bought = ours.filter { it.state == State.PURCHASED }
        val pro = when {
            bought.isNotEmpty() -> true
            complete -> false
            else -> null
        }
        return Outcome(pro, pending = bought.isEmpty() && ours.any { it.state == State.PENDING },
            acknowledge = bought.filter { !it.acknowledged }.map { it.token })
    }

    // Words shown on the Pro screen.
    const val PENDING_TEXT = "Waiting for your payment to clear. Pro turns on by itself once Google Play confirms it."
    const val RESTORE = "Restore purchase"
    const val RESTORED = "Pro is unlocked. Thanks!"
    const val NOTHING_TO_RESTORE = "No Pro purchase found for the Google account on this phone."
    const val NO_PLAY = "Couldn’t reach Google Play. Check the connection and try again."
    const val NOT_FINISHED = "The purchase didn’t finish. Try again, or tap Restore purchase if Google Play charged you."
    const val NOT_FOR_SALE = "Pro isn’t available to buy right now. Try again later."
}
