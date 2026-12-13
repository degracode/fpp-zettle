package com.fppzettle.terminal

import com.fppzettle.terminal.CardMachineState.derive
import org.junit.Assert.assertEquals
import org.junit.Test

class CardMachineStateTest {

    @Test
    fun loopProblemsWin() {
        assertEquals("not_configured", derive(LoopPhase.NOT_CONFIGURED, false, false, true))
        assertEquals("logged_out", derive(LoopPhase.LOGGED_OUT, false, false, true))
        assertEquals("stopped", derive(LoopPhase.STOPPED, false, false, false))
    }

    @Test
    fun bluetoothProblemsWinWhileRunning() {
        assertEquals("bluetooth_off", derive(LoopPhase.PAYMENT_OPEN, false, false, true))
        assertEquals("reader_disconnected", derive(LoopPhase.PAYMENT_OPEN, true, false, true))
        assertEquals("reader_disconnected", derive(LoopPhase.STARTING, null, false, false))
    }

    @Test
    fun normalStates() {
        assertEquals("idle", derive(LoopPhase.PAYMENT_OPEN, true, true, false))
        assertEquals("idle", derive(LoopPhase.PAYMENT_OPEN, null, null, false))
        assertEquals("processing", derive(LoopPhase.PAYMENT_OPEN, true, true, true))
        assertEquals("starting", derive(LoopPhase.STARTING, true, true, false))
        assertEquals("starting", derive(LoopPhase.STARTING, true, true, true))
    }
}
