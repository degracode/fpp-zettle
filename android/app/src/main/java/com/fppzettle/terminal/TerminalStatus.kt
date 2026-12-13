package com.fppzettle.terminal

import android.os.Looper
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import org.json.JSONObject

/**
 * Collects everything that makes up the card machine's status (payment loop, phone Bluetooth,
 * reader link, SDK screen) and publishes it to MQTT whenever it changes.
 * Update only from the main thread.
 */
object TerminalStatus {

    private var phase = LoopPhase.STOPPED
    private var detail = ""
    private var amount: Long? = null
    private var bluetoothEnabled: Boolean? = null
    private var readerConnected: Boolean? = null
    private var readerName: String? = null
    private var sdkScreen: String? = null
    private var processing = false

    private var lastPublished: String? = null

    private val _state = MutableLiveData(CardMachineState.STOPPED)

    /** The current `state` value, for showing on screen. */
    val state: LiveData<String> = _state

    fun setLoop(phase: LoopPhase, detail: String, amount: Long?) {
        this.phase = phase
        this.detail = detail
        this.amount = amount
        if (phase != LoopPhase.PAYMENT_OPEN) {
            sdkScreen = null
            processing = false
        }
        publish()
    }

    fun setBluetoothEnabled(enabled: Boolean?) {
        bluetoothEnabled = enabled
        publish()
    }

    fun setReader(connected: Boolean?, name: String?) {
        readerConnected = connected
        if (name != null) readerName = name
        publish()
    }

    fun setSdkScreen(screen: String?, processing: Boolean) {
        if (phase != LoopPhase.PAYMENT_OPEN) return
        sdkScreen = screen
        this.processing = processing
        publish()
    }

    private fun publish() {
        check(Looper.myLooper() == Looper.getMainLooper()) { "TerminalStatus must be updated on the main thread" }
        val state = CardMachineState.derive(phase, bluetoothEnabled, readerConnected, processing)
        if (_state.value != state) _state.value = state

        val json = JSONObject()
            .put("state", state)
            .put("detail", detail)
            .put("loop", phase.name.lowercase())
            .put("amount", amount ?: JSONObject.NULL)
            .put("amountFormatted", amount?.let(Amounts::format) ?: JSONObject.NULL)
            .put("currency", Amounts.CURRENCY_CODE)
            .put("bluetoothEnabled", bluetoothEnabled ?: JSONObject.NULL)
            .put("readerConnected", readerConnected ?: JSONObject.NULL)
            .put("readerName", readerName ?: JSONObject.NULL)
            .put("sdkScreen", sdkScreen ?: JSONObject.NULL)
            .put("paymentsTaken", PaymentLoop.paymentsTaken)
        val key = json.toString()
        if (key == lastPublished) return
        lastPublished = key
        MqttPublisher.publishStatus(json.put("timestamp", MqttPublisher.isoNow()))
    }
}
