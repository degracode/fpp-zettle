package com.fppzettle.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AmountsTest {

    @Test
    fun parsesWholeAndDecimalAmounts() {
        assertEquals(500L, Amounts.toMinorUnits("5"))
        assertEquals(500L, Amounts.toMinorUnits("5.00"))
        assertEquals(550L, Amounts.toMinorUnits("5.5"))
        assertEquals(1L, Amounts.toMinorUnits("0.01"))
        assertEquals(1250L, Amounts.toMinorUnits(" 12.50 "))
        assertEquals(500L, Amounts.toMinorUnits("5.000"))
    }

    @Test
    fun acceptsCommaDecimalSeparator() {
        assertEquals(550L, Amounts.toMinorUnits("5,50"))
    }

    @Test
    fun rejectsInvalidAmounts() {
        assertNull(Amounts.toMinorUnits(""))
        assertNull(Amounts.toMinorUnits("0"))
        assertNull(Amounts.toMinorUnits("0.00"))
        assertNull(Amounts.toMinorUnits("-5"))
        assertNull(Amounts.toMinorUnits("0.001"))
        assertNull(Amounts.toMinorUnits("abc"))
        assertNull(Amounts.toMinorUnits("."))
        assertNull(Amounts.toMinorUnits("1e3"))
        assertNull(Amounts.toMinorUnits("1,000.00"))
    }

    @Test
    fun formatsMinorUnits() {
        assertEquals("5.00", Amounts.format(500))
        assertEquals("0.01", Amounts.format(1))
        assertEquals("12.50", Amounts.format(1250))
    }
}
