// ProPurchaseTest.kt — what Google Play's answer does to Pro (D165): a purchase turns it on, a refund turns it off,
// being offline never does, a pending payment waits, and every new purchase is confirmed to Play.
package com.ratchetwrench.app

import com.ratchetwrench.app.domain.ProPurchase
import com.ratchetwrench.app.domain.ProPurchase.Owned
import com.ratchetwrench.app.domain.ProPurchase.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProPurchaseTest {
    private val id = ProPurchase.PRODUCT_ID
    private fun owned(state: State, ack: Boolean = true, token: String = "t1", product: String = id) = Owned(listOf(product), state, ack, token)

    @Test fun aPurchaseTurnsProOnAndIsConfirmed() {
        val out = ProPurchase.decide(answered = true, complete = false, listOf(owned(State.PURCHASED, ack = false)))
        assertEquals(true, out.pro); assertFalse(out.pending); assertEquals(listOf("t1"), out.acknowledge)
    }

    @Test fun aConfirmedPurchaseIsNotConfirmedAgain() {
        assertEquals(emptyList<String>(), ProPurchase.decide(true, true, listOf(owned(State.PURCHASED))).acknowledge)
    }

    @Test fun restoreFindsTheEarlierPurchase() {
        assertEquals(true, ProPurchase.decide(answered = true, complete = true, listOf(owned(State.PURCHASED))).pro)
    }

    @Test fun aFullAnswerWithoutThePurchaseTurnsProOff() {  // refunded, or never bought
        assertEquals(false, ProPurchase.decide(answered = true, complete = true, emptyList()).pro)
    }

    @Test fun noAnswerFromPlayLeavesProAlone() {  // offline, Play busy, Play missing
        val out = ProPurchase.decide(answered = false, complete = true, emptyList())
        assertNull(out.pro); assertFalse(out.pending); assertTrue(out.acknowledge.isEmpty())
    }

    @Test fun newsOfAChangeNeverTurnsProOff() {
        assertNull(ProPurchase.decide(answered = true, complete = false, emptyList()).pro)
    }

    @Test fun aPendingPaymentWaitsAndIsNotConfirmed() {
        val out = ProPurchase.decide(true, true, listOf(owned(State.PENDING, ack = false)))
        assertEquals(false, out.pro); assertTrue(out.pending); assertTrue(out.acknowledge.isEmpty())
        assertNull(ProPurchase.decide(true, false, listOf(owned(State.PENDING, ack = false))).pro)
    }

    @Test fun otherProductsDontCount() {
        val out = ProPurchase.decide(true, true, listOf(owned(State.PURCHASED, ack = false, product = "something_else")))
        assertEquals(false, out.pro); assertTrue(out.acknowledge.isEmpty())
    }

    @Test fun theProductIdNeverChanges() {  // it must match Play Console exactly, and Play never lets an ID be reused
        assertEquals("pro_unlock", ProPurchase.PRODUCT_ID)
    }
}
