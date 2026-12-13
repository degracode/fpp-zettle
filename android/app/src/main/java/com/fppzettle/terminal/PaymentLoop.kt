package com.fppzettle.terminal

/**
 * Process-wide state of the payment loop. Kept outside the activity so that it survives the
 * activity being recreated while the Zettle payment screen is on top.
 */
object PaymentLoop {
    var initialised = false

    /** The operator has started the loop: keep taking payments until they stop it. */
    var running = false

    /** A Zettle payment screen is currently open. */
    var paymentInFlight = false
    var currentReference: String? = null
    var paymentStartedAt = 0L // SystemClock.elapsedRealtime()

    /** We closed the payment screen ourselves because it had been open too long. */
    var forcedRestart = false

    var consecutiveFailures = 0
    var paymentsTaken = 0
}

sealed interface PaymentOutcome {
    /** [details] are extra fields for the MQTT payment event (transaction ID, card type, ...). */
    data class Completed(val amount: Long, val details: Map<String, Any?> = emptyMap()) : PaymentOutcome
    data object Cancelled : PaymentOutcome
    data class Failed(val reason: String) : PaymentOutcome

    /** The payment screen went away without returning a result. */
    data object NoResult : PaymentOutcome
}
