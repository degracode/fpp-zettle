package com.fppzettle.terminal

import java.math.BigDecimal

/** Converts between what the operator types (e.g. "5.00") and the SDK's minor units (500). */
object Amounts {

    private const val FRACTION_DIGITS = 2

    /** The Zettle account's currency, reported in MQTT messages. Change it if yours differs. */
    const val CURRENCY_CODE = "GBP"

    const val DEFAULT_AMOUNT = "3.00"

    /** Returns the amount in minor units, or null if the text is not a positive amount. */
    fun toMinorUnits(text: String): Long? {
        var cleaned = text.trim()
        if (cleaned.isEmpty()) return null
        // Some locales' keyboards type a comma as the decimal separator.
        if (',' in cleaned && '.' !in cleaned) cleaned = cleaned.replace(',', '.')
        if (!cleaned.all { it.isDigit() || it == '.' }) return null

        val value = cleaned.toBigDecimalOrNull() ?: return null
        if (value.signum() <= 0 || value.stripTrailingZeros().scale() > FRACTION_DIGITS) return null
        return try {
            value.movePointRight(FRACTION_DIGITS).longValueExact()
        } catch (e: ArithmeticException) {
            null
        }
    }

    fun format(minorUnits: Long): String =
        BigDecimal.valueOf(minorUnits, FRACTION_DIGITS).toPlainString()
}
