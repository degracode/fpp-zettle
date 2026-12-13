package com.fppzettle.terminal

import android.util.Log
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import org.eclipse.paho.client.mqttv3.IMqttActionListener
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.IMqttToken
import org.eclipse.paho.client.mqttv3.MqttAsyncClient
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.Executors
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLSocketFactory

/**
 * Publishes the terminal's status and payment events to an MQTT broker.
 *
 * Topics, under the configured prefix:
 *  - `<prefix>/status`: retained JSON with the card machine state. The broker sets it to
 *    `{"state":"offline"}` (the last will) if the app drops off without saying goodbye.
 *  - `<prefix>/payment`: one JSON message per approved payment (QoS 1, not retained).
 *
 * All MQTT work runs on one background thread. Payment events published while the broker is
 * unreachable are queued and sent when the connection comes back.
 */
object MqttPublisher {

    enum class ConnectionState { DISABLED, CONNECTING, CONNECTED, DISCONNECTED }

    data class Connection(val state: ConnectionState, val detail: String = "")

    private const val TAG = "MqttPublisher"
    private const val MAX_QUEUED_PAYMENTS = 100
    private const val MAX_RETRY_DELAY_S = 60L

    private val executor = Executors.newSingleThreadScheduledExecutor { r ->
        Thread(r, "mqtt-publisher").apply { isDaemon = true }
    }

    private val _connection = MutableLiveData(Connection(ConnectionState.DISABLED))
    val connection: LiveData<Connection> = _connection

    // Only touched on the executor thread.
    private var settings = MqttSettings()
    private var client: MqttAsyncClient? = null
    private var generation = 0
    private var retryFuture: ScheduledFuture<*>? = null
    private var retryDelayS = 5L
    private var lastStatusJson: String? = null
    private val pendingPayments = ArrayDeque<String>()

    /** Connects with new settings, dropping any existing connection. */
    fun configure(newSettings: MqttSettings) = executor.execute { reconfigure(newSettings) }

    /** Sets the retained status. Re-sent automatically on every (re)connect. */
    fun publishStatus(json: JSONObject) {
        val payload = json.toString()
        executor.execute {
            lastStatusJson = payload
            publishNow(settings.topic("status"), payload, retained = true)
        }
    }

    /** Publishes an approved payment of [amount] minor units. */
    fun publishPayment(amount: Long, extras: Map<String, Any?>) {
        val json = JSONObject()
            .put("event", "payment")
            .put("amount", amount)
            .put("amountFormatted", Amounts.format(amount))
            .put("currency", Amounts.CURRENCY_CODE)
            .put("timestamp", isoNow())
        extras.forEach { (key, value) -> json.put(key, value ?: JSONObject.NULL) }
        val payload = json.toString()
        executor.execute {
            if (!settings.isUsable) return@execute
            if (!publishNow(settings.topic("payment"), payload, retained = false)) {
                if (pendingPayments.size >= MAX_QUEUED_PAYMENTS) pendingPayments.removeFirst()
                pendingPayments.addLast(payload)
                Log.i(TAG, "Broker unavailable; queued payment event (${pendingPayments.size} waiting)")
            }
        }
    }

    // ---- Connection management (executor thread) ----------------------------------------

    private fun reconfigure(newSettings: MqttSettings) {
        generation++
        retryFuture?.cancel(false)
        retryDelayS = 5L
        client?.let { closeGracefully(it) }
        client = null
        if (newSettings.topicPrefix != settings.topicPrefix) pendingPayments.clear()
        settings = newSettings

        if (!newSettings.enabled) {
            post(ConnectionState.DISABLED, "MQTT is turned off")
            return
        }
        newSettings.validationError()?.let {
            post(ConnectionState.DISCONNECTED, it)
            return
        }

        val gen = generation
        val newClient = try {
            MqttAsyncClient(newSettings.serverUri, newSettings.clientId.trim(), MemoryPersistence())
        } catch (e: Exception) {
            Log.e(TAG, "Could not create MQTT client", e)
            post(ConnectionState.DISCONNECTED, e.message ?: e.javaClass.simpleName)
            return
        }
        newClient.setCallback(object : MqttCallbackExtended {
            override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                executor.execute { onConnected(newClient, gen) }
            }

            override fun connectionLost(cause: Throwable?) {
                executor.execute {
                    if (gen == generation) {
                        post(ConnectionState.DISCONNECTED, "Connection lost (${cause?.message ?: "unknown"}); reconnecting")
                    }
                }
            }

            override fun messageArrived(topic: String?, message: MqttMessage?) = Unit
            override fun deliveryComplete(token: IMqttDeliveryToken?) = Unit
        })
        client = newClient
        connect(newClient, gen)
    }

    private fun connect(target: MqttAsyncClient, gen: Int) {
        post(ConnectionState.CONNECTING, settings.serverUri)
        try {
            target.connect(connectOptions(settings), null, object : IMqttActionListener {
                override fun onSuccess(asyncActionToken: IMqttToken?) = Unit // handled in connectComplete

                override fun onFailure(asyncActionToken: IMqttToken?, exception: Throwable?) {
                    executor.execute { onConnectFailed(target, gen, exception) }
                }
            })
        } catch (e: Exception) {
            onConnectFailed(target, gen, e)
        }
    }

    private fun onConnectFailed(target: MqttAsyncClient, gen: Int, error: Throwable?) {
        if (gen != generation) return
        val delay = retryDelayS
        retryDelayS = (retryDelayS * 2).coerceAtMost(MAX_RETRY_DELAY_S)
        Log.w(TAG, "MQTT connect to ${settings.serverUri} failed; retrying in ${delay}s", error)
        post(ConnectionState.DISCONNECTED, "${error?.message ?: "Could not connect"}; retrying in ${delay}s")
        // Paho only reconnects by itself after a first successful connection.
        retryFuture = executor.schedule(Runnable {
            if (gen == generation && client === target && !target.isConnected) connect(target, gen)
        }, delay, TimeUnit.SECONDS)
    }

    private fun onConnected(target: MqttAsyncClient, gen: Int) {
        if (gen != generation) {
            // A client from before the settings changed finished connecting late: get rid of it.
            closeGracefully(target)
            return
        }
        retryDelayS = 5L
        post(ConnectionState.CONNECTED, settings.serverUri)
        lastStatusJson?.let { publishNow(settings.topic("status"), it, retained = true) }
        while (pendingPayments.isNotEmpty()) {
            if (!publishNow(settings.topic("payment"), pendingPayments.first(), retained = false)) break
            pendingPayments.removeFirst()
        }
    }

    private fun connectOptions(s: MqttSettings) = MqttConnectOptions().apply {
        isCleanSession = true
        isAutomaticReconnect = true
        connectionTimeout = 10
        keepAliveInterval = 30
        maxInflight = 100
        if (s.username.isNotBlank()) userName = s.username
        if (s.password.isNotEmpty()) password = s.password.toCharArray()
        if (s.useTls) socketFactory = SSLSocketFactory.getDefault()
        setWill(s.topic("status"), offlineStatus().toByteArray(), 1, true)
    }

    /** Returns false if the message could not be handed to a connected client. */
    private fun publishNow(topic: String, payload: String, retained: Boolean): Boolean {
        val c = client ?: return false
        if (!c.isConnected) return false
        return try {
            c.publish(topic, MqttMessage(payload.toByteArray()).apply {
                qos = 1
                isRetained = retained
            })
            true
        } catch (e: Exception) {
            Log.w(TAG, "Publish to $topic failed", e)
            false
        }
    }

    /** Marks the terminal offline (a clean disconnect does not trigger the last will), then closes. */
    private fun closeGracefully(target: MqttAsyncClient) {
        try {
            if (target.isConnected) {
                target.publish(settings.topic("status"), MqttMessage(offlineStatus().toByteArray()).apply {
                    qos = 1
                    isRetained = true
                }).waitForCompletion(2_000)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not publish offline status", e)
        }
        try {
            target.disconnectForcibly(500, 1_000)
        } catch (e: Exception) {
            Log.w(TAG, "Disconnect failed", e)
        }
        try {
            target.close()
        } catch (e: Exception) {
            Log.w(TAG, "Close failed", e)
        }
    }

    private fun offlineStatus() = JSONObject()
        .put("state", CardMachineState.OFFLINE)
        .toString()

    private fun post(state: ConnectionState, detail: String) {
        _connection.postValue(Connection(state, detail))
    }

    fun isoNow(): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }
        .format(Date())
}
