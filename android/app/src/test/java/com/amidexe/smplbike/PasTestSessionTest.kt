package com.amidexe.smplbike

import org.junit.Assert.*
import org.junit.Test

class PasTestSessionTest {
    private val prefix = byteArrayOf(119, 86, 65, 80, 2)
    private val epoch = 0x12ab

    @Test fun readsFreshControllerStateAndSendsOnlyExplicitAdjustments() {
        val session = PasTestSession()
        assertNull(session.nextRequest(0, observe = false))
        assertArrayEquals(prefix, payload(session.nextRequest(0, observe = true)))
        session.receive(PasReading(100, false, epoch), 5)
        assertTrue(session.status.canAdjust)

        session.select(53, 10)
        assertArrayEquals(prefix + byteArrayOf(1, 53, 0x12, 0xab.toByte()), payload(session.nextRequest(10, true)))
        assertEquals(100, session.status.confirmed?.percent)
        session.receive(PasReading(53, true, epoch), 15)
        assertEquals(53, session.status.confirmed?.percent)
        assertArrayEquals(prefix + byteArrayOf(2, 53, 0x12, 0xab.toByte()), payload(session.nextRequest(760, true)))
    }

    @Test fun manualDisplayChangeCancelsRenewalUntilUserMakesAnotherSelection() {
        val session = activeSession()
        assertEquals(2, payload(session.nextRequest(760, true))[5].toInt())
        session.receive(PasReading(100, false, epoch + 1), 770)
        assertFalse(session.status.canRelease)
        assertArrayEquals(prefix, payload(session.nextRequest(1510, true)))
    }

    @Test fun closingReleasesAndLostRepliesStopRenewing() {
        val closed = activeSession()
        assertEquals(3, payload(closed.nextRequest(760, observe = false))[5].toInt())
        closed.receive(PasReading(100, false, epoch + 1), 765)
        assertNull(closed.nextRequest(1600, false))

        val lost = activeSession()
        assertEquals(2, payload(lost.nextRequest(760, true))[5].toInt())
        assertEquals(3, payload(lost.nextRequest(2260, true))[5].toInt())
        assertNull(lost.status.confirmed)
        lost.reset()
        assertArrayEquals(prefix, payload(lost.nextRequest(2500, true)))
    }

    @Test fun recognizesOnlyValidPasReplies() {
        assertEquals(PasReading(53, true, epoch), PasTestWire.read(prefix + byteArrayOf(53, 1, 0x12, 0xab.toByte())))
        assertNull(PasTestWire.read(prefix + byteArrayOf(53, 0, 0x12, 0xab.toByte())))
        assertNull(PasTestWire.read(prefix + byteArrayOf(101, 1, 0x12, 0xab.toByte())))
        assertNull(PasTestWire.read(prefix))
    }

    private fun activeSession() = PasTestSession().also {
        it.nextRequest(0, true)
        it.receive(PasReading(100, false, epoch), 5)
        it.select(50, 10)
        it.nextRequest(10, true)
        it.receive(PasReading(50, true, epoch), 15)
    }

    private fun payload(frame: ByteArray?): ByteArray = VescFrameStream().accept(checkNotNull(frame)).single()
}
