package com.nedrichards.brooklet

import com.nedrichards.brooklet.model.WEAR_REQUEST_LIFETIME_MS
import com.nedrichards.brooklet.model.WearProvisioningAcknowledgementV1
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WearApprovalTest {
    private val request = PendingWearSetup("watch", "My watch", "original", 100)
    private val sent = request.copy(sentGeneration = 3)

    @Test fun onlyFreshUnsentRequestsAreApprovable() {
        assertFalse(request.canApprove(99))
        assertTrue(request.canApprove(100))
        assertTrue(request.canApprove(100 + WEAR_REQUEST_LIFETIME_MS))
        assertFalse(request.canApprove(101 + WEAR_REQUEST_LIFETIME_MS))
        assertFalse(sent.canApprove(101))
    }

    @Test fun acknowledgementMustMatchTheApprovedWatchRequestAndAccount() {
        val ack = WearProvisioningAcknowledgementV1(request.nonce, 3, true)
        assertEquals(request, request.acknowledge("watch", ack))
        assertEquals(sent, sent.acknowledge("other", ack))
        assertEquals(sent, sent.acknowledge("watch", ack.copy(nonce = "replacement")))
        assertEquals(sent, sent.acknowledge("watch", ack.copy(accountGeneration = 4)))
        assertEquals("Connected", sent.acknowledge("watch", ack).status)
    }
}
