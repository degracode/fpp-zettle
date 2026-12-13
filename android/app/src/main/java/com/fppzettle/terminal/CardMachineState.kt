package com.fppzettle.terminal

/** What the payment loop is doing. */
enum class LoopPhase {
    /** No Zettle client ID was built into the app. */
    NOT_CONFIGURED,
    LOGGED_OUT,

    /** The operator has not started the loop, or stopped it. */
    STOPPED,

    /** Between payments: the next payment opens in a moment. */
    STARTING,

    /** A payment is open on the reader. */
    PAYMENT_OPEN,
}

/** The `state` values published on the MQTT status topic. */
object CardMachineState {
    const val OFFLINE = "offline" // only ever sent as the MQTT last will
    const val NOT_CONFIGURED = "not_configured"
    const val LOGGED_OUT = "logged_out"
    const val STOPPED = "stopped"
    const val BLUETOOTH_OFF = "bluetooth_off"
    const val READER_DISCONNECTED = "reader_disconnected"
    const val STARTING = "starting"
    const val IDLE = "idle"
    const val PROCESSING = "processing"

    /**
     * Picks the single state to report. Problems that stop payments win over normal states.
     * A null Bluetooth/reader value means "unknown" and is ignored.
     */
    fun derive(
        phase: LoopPhase,
        bluetoothEnabled: Boolean?,
        readerConnected: Boolean?,
        processing: Boolean,
    ): String = when {
        phase == LoopPhase.NOT_CONFIGURED -> NOT_CONFIGURED
        phase == LoopPhase.LOGGED_OUT -> LOGGED_OUT
        phase == LoopPhase.STOPPED -> STOPPED
        bluetoothEnabled == false -> BLUETOOTH_OFF
        readerConnected == false -> READER_DISCONNECTED
        phase == LoopPhase.PAYMENT_OPEN && processing -> PROCESSING
        phase == LoopPhase.PAYMENT_OPEN -> IDLE
        else -> STARTING
    }
}
