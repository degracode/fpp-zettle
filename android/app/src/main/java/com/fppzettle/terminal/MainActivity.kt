package com.fppzettle.terminal

import android.Manifest
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.Log
import android.view.Menu
import android.view.MenuItem
import android.view.View
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.widget.Button
import android.widget.EditText
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.Lifecycle
import com.zettle.sdk.ZettleSDK
import com.zettle.sdk.core.auth.User
import com.zettle.sdk.feature.cardreader.payment.PayPalReaderTippingStyle
import com.zettle.sdk.feature.cardreader.payment.TippingConfiguration
import com.zettle.sdk.feature.cardreader.payment.TransactionReference
import com.zettle.sdk.feature.cardreader.payment.ZettleReaderTippingStyle
import com.zettle.sdk.feature.cardreader.ui.CardReaderAction
import com.zettle.sdk.feature.cardreader.ui.RetrieveResult
import com.zettle.sdk.feature.cardreader.ui.ZettlePaymentProcessingStrategy
import com.zettle.sdk.feature.cardreader.ui.payment.CardPaymentResult
import com.zettle.sdk.features.charge
import com.zettle.sdk.features.retrieve
import com.zettle.sdk.features.show
import com.zettle.sdk.ui.ZettleResult
import com.zettle.sdk.ui.zettleResult
import java.util.UUID

/**
 * Single-screen terminal: the operator types an amount and taps Start. The app then opens a
 * Zettle card payment for that amount, and as soon as it finishes (approved, declined or
 * cancelled) opens the next one, so the reader is always ready for another card.
 *
 * A payment screen that has been waiting for 60 minutes is closed and reopened, in case the
 * reader has dropped its connection or timed out without telling us.
 *
 * Status changes and approved payments are also sent to MQTT (see [MqttPublisher]).
 */
class MainActivity : AppCompatActivity() {

    private lateinit var amountInput: EditText
    private lateinit var startStopButton: Button
    private lateinit var loginButton: Button
    private lateinit var statusText: TextView
    private lateinit var machineText: TextView
    private lateinit var countText: TextView

    private val loop = PaymentLoop
    private val handler = Handler(Looper.getMainLooper())
    private val prefs by lazy { getSharedPreferences(PREFS_NAME, MODE_PRIVATE) }

    private var zettleConfigured = false

    /** Null until the SDK has told us whether we are logged in. */
    private var loggedIn: Boolean? = null

    /** The current status message, without the countdown. */
    private var statusMessage = ""

    /** When the next payment opens (elapsedRealtime), or 0 if none is scheduled. */
    private var nextLaunchAt = 0L
    private var nextLaunchMessage = ""

    private var machineState = CardMachineState.STOPPED
    private var mqttLabel = "off"

    private val launchRunnable = Runnable {
        nextLaunchAt = 0L
        launchPayment()
    }

    private val countdownTicker = object : Runnable {
        override fun run() {
            if (nextLaunchAt == 0L) return
            val seconds = ((nextLaunchAt - SystemClock.elapsedRealtime() + 999) / 1000).coerceAtLeast(0)
            statusText.text = "$nextLaunchMessage\nNext payment opens in ${seconds}s."
            handler.postDelayed(this, 1_000)
        }
    }

    /**
     * Runs while a payment screen is open. After [MAX_PAYMENT_DURATION_MS] it closes the screen
     * (the result comes back to onActivityResult and the loop opens a fresh payment). If the
     * screen will not close, it brings this activity back to the top, which finishes everything
     * above it.
     */
    private val watchdog = object : Runnable {
        override fun run() {
            if (!loop.paymentInFlight) return
            val openFor = SystemClock.elapsedRealtime() - loop.paymentStartedAt
            if (openFor >= MAX_PAYMENT_DURATION_MS) {
                if (!loop.forcedRestart) {
                    Log.i(TAG, "Payment open for ${openFor / 60_000} min; restarting it")
                    loop.forcedRestart = true
                    finishActivity(REQUEST_PAYMENT)
                } else {
                    Log.w(TAG, "Payment screen did not close; clearing it from the task")
                    startActivity(
                        Intent(this@MainActivity, MainActivity::class.java)
                            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    )
                }
            }
            handler.postDelayed(this, WATCHDOG_INTERVAL_MS)
        }
    }

    private val bluetoothPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { BluetoothMonitor.refresh() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        amountInput = findViewById(R.id.amount_input)
        startStopButton = findViewById(R.id.start_stop_button)
        loginButton = findViewById(R.id.login_button)
        statusText = findViewById(R.id.status_text)
        machineText = findViewById(R.id.machine_text)
        countText = findViewById(R.id.count_text)

        amountInput.setText(prefs.getString(KEY_AMOUNT, Amounts.DEFAULT_AMOUNT))
        amountInput.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = onAmountEdited()
        })
        amountInput.setOnEditorActionListener { _, actionId, _ ->
            if (actionId == EditorInfo.IME_ACTION_DONE) hideKeyboard()
            false
        }

        startStopButton.setOnClickListener {
            if (loop.running) stopLoop("Stopped. Tap Start to take payments again.") else startLoop()
        }
        loginButton.setOnClickListener { ZettleSDK.instance?.login(this) }

        if (!loop.initialised) {
            loop.initialised = true
            // Pick up where we left off if the app was restarted while the loop was running.
            loop.running = prefs.getBoolean(KEY_LOOP_ENABLED, false)
        }

        TerminalStatus.state.observe(this) { state ->
            machineState = state
            renderMachineStatus()
        }
        MqttPublisher.connection.observe(this) { connection ->
            mqttLabel = when (connection.state) {
                MqttPublisher.ConnectionState.DISABLED -> "off"
                MqttPublisher.ConnectionState.CONNECTING -> "connecting"
                MqttPublisher.ConnectionState.CONNECTED -> "connected"
                MqttPublisher.ConnectionState.DISCONNECTED -> "not connected"
            }
            renderMachineStatus()
        }

        val sdk = ZettleSDK.instance
        zettleConfigured = sdk != null && (application as TerminalApplication).zettleConfigured
        if (sdk == null || !zettleConfigured) {
            loop.running = false
            startStopButton.isEnabled = false
            setStatus("Zettle SDK is not configured: set zettle.clientId and rebuild (see README).")
        } else {
            sdk.authState.observe(this) { state -> onAuthStateChanged(state is User.AuthState.LoggedIn) }
        }

        requestBluetoothPermissionIfNeeded()

        if (loop.paymentInFlight) handler.postDelayed(watchdog, WATCHDOG_INTERVAL_MS)
        render()
    }

    override fun onResume() {
        super.onResume()
        if (loop.paymentInFlight) {
            // Results are delivered before onResume, so if we are back on top with a payment
            // still marked open, the payment screen went away without telling us.
            onPaymentEnded(PaymentOutcome.NoResult)
        } else if (loop.running && nextLaunchAt == 0L) {
            scheduleNextPayment(RESUME_DELAY_MS, nextLaunchMessage.ifEmpty { "Ready." })
        }
    }

    override fun onPause() {
        super.onPause()
        // Never open a payment over another screen (reader settings, login, ...).
        // onResume schedules it again.
        cancelScheduledPayment()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun onCreateOptionsMenu(menu: Menu): Boolean {
        menuInflater.inflate(R.menu.main, menu)
        return true
    }

    override fun onOptionsItemSelected(item: MenuItem): Boolean = when (item.itemId) {
        R.id.action_reader_settings -> {
            if (ZettleSDK.instance != null) startActivity(CardReaderAction.Settings.show(this))
            true
        }
        R.id.action_mqtt_settings -> {
            startActivity(Intent(this, MqttSettingsActivity::class.java))
            true
        }
        R.id.action_logout -> {
            stopLoop("Logged out.")
            ZettleSDK.instance?.logout()
            true
        }
        else -> super.onOptionsItemSelected(item)
    }

    // ---- Loop control --------------------------------------------------------------------

    private fun startLoop() {
        if (currentAmount() == null) {
            amountInput.error = getString(R.string.amount_invalid)
            return
        }
        hideKeyboard()
        amountInput.clearFocus()
        setLoopRunning(true)
        loop.consecutiveFailures = 0
        render()
        launchPayment()
    }

    private fun stopLoop(message: String) {
        setLoopRunning(false)
        cancelScheduledPayment()
        nextLaunchMessage = ""
        setStatus(message)
        render()
    }

    private fun setLoopRunning(running: Boolean) {
        loop.running = running
        prefs.edit().putBoolean(KEY_LOOP_ENABLED, running).apply()
    }

    private fun onAmountEdited() {
        val text = amountInput.text.toString()
        val amount = Amounts.toMinorUnits(text)
        if (amount != null) prefs.edit().putString(KEY_AMOUNT, text.trim()).apply()
        amountInput.error = if (amount == null && text.isNotBlank()) getString(R.string.amount_invalid) else null

        // Editing during the countdown between payments pauses the loop, so the next payment
        // does not open with a half-typed amount.
        if (loop.running && !loop.paymentInFlight) {
            stopLoop("Paused while the amount is changed. Tap Start to take payments.")
        } else {
            reportStatus()
        }
    }

    private fun onAuthStateChanged(isLoggedIn: Boolean) {
        loggedIn = isLoggedIn
        render()
        if (!isLoggedIn) {
            setStatus("Log in to Zettle to start taking payments.")
            return
        }
        val resumed = lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        if (resumed && loop.running && !loop.paymentInFlight && nextLaunchAt == 0L) {
            scheduleNextPayment(RESUME_DELAY_MS, "Logged in.")
        } else if (!loop.running) {
            setStatus("Ready. Tap Start to take payments.")
        }
    }

    private fun scheduleNextPayment(delayMs: Long, message: String) {
        cancelScheduledPayment()
        nextLaunchMessage = message
        setStatus(message)
        if (!loop.running) return
        nextLaunchAt = SystemClock.elapsedRealtime() + delayMs
        handler.postDelayed(launchRunnable, delayMs)
        handler.post(countdownTicker)
    }

    private fun cancelScheduledPayment() {
        nextLaunchAt = 0L
        handler.removeCallbacks(launchRunnable)
        handler.removeCallbacks(countdownTicker)
    }

    // ---- Payments ------------------------------------------------------------------------

    private fun launchPayment() {
        if (!loop.running || loop.paymentInFlight) return
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) return // onResume retries
        if (loggedIn != true) {
            setStatus("Log in to Zettle to start taking payments.")
            return // onAuthStateChanged retries
        }
        val amount = currentAmount() ?: run {
            stopLoop("Enter a valid amount to start.")
            return
        }

        val referenceId = UUID.randomUUID().toString()
        val reference = TransactionReference.Builder(referenceId)
            .put("SOURCE", "fpp-zettle-android")
            .build()

        try {
            val intent = CardReaderAction.Payment(
                reference = reference,
                amount = amount,
                tippingConfiguration = NO_TIPPING,
                enableInstallments = false,
                processingStrategy = ZettlePaymentProcessingStrategy.OnlineOnly,
            ).charge(this)

            loop.paymentInFlight = true
            loop.forcedRestart = false
            loop.currentReference = referenceId
            loop.paymentStartedAt = SystemClock.elapsedRealtime()

            // The request-code API (rather than ActivityResultLauncher) is used on purpose:
            // it lets the watchdog close the payment screen with finishActivity(REQUEST_PAYMENT).
            @Suppress("DEPRECATION")
            startActivityForResult(intent, REQUEST_PAYMENT)

            handler.removeCallbacks(watchdog)
            handler.postDelayed(watchdog, WATCHDOG_INTERVAL_MS)
            setStatus("Waiting for a card: ${Amounts.format(amount)}")
        } catch (e: Exception) {
            Log.e(TAG, "Could not open the payment screen", e)
            loop.paymentInFlight = false
            loop.currentReference = null
            loop.paymentStartedAt = SystemClock.elapsedRealtime()
            onPaymentEnded(PaymentOutcome.Failed(e.javaClass.simpleName))
        }
    }

    @Deprecated("Used with startActivityForResult; see launchPayment")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        @Suppress("DEPRECATION")
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_PAYMENT || !loop.paymentInFlight) return

        val outcome = when (val result = data?.zettleResult()) {
            is ZettleResult.Completed<*> -> {
                val payment: CardPaymentResult.Completed = CardReaderAction.fromPaymentResult(result)
                val payload = payment.payload
                PaymentOutcome.Completed(
                    amount = payload.amount,
                    details = mapOf(
                        "reference" to payload.reference?.id,
                        "transactionId" to payload.transactionId,
                        "referenceNumber" to payload.referenceNumber,
                        "cardType" to payload.cardType,
                        "entryMode" to payload.cardPaymentEntryMode,
                        "gratuityAmount" to payload.gratuityAmount,
                    ),
                )
            }
            is ZettleResult.Cancelled -> PaymentOutcome.Cancelled
            is ZettleResult.Failed -> PaymentOutcome.Failed(result.reason.javaClass.simpleName)
            else -> PaymentOutcome.NoResult
        }
        onPaymentEnded(outcome)
    }

    private fun onPaymentEnded(outcome: PaymentOutcome) {
        handler.removeCallbacks(watchdog)
        val wasForced = loop.forcedRestart
        val referenceId = loop.currentReference
        val openForMs = SystemClock.elapsedRealtime() - loop.paymentStartedAt
        loop.paymentInFlight = false
        loop.forcedRestart = false
        loop.currentReference = null
        Log.i(TAG, "Payment ended after ${openForMs / 1000}s: $outcome (forced restart: $wasForced)")

        when {
            outcome is PaymentOutcome.Completed -> {
                loop.paymentsTaken++
                loop.consecutiveFailures = 0
                MqttPublisher.publishPayment(
                    outcome.amount,
                    outcome.details + mapOf("source" to "payment", "paymentsTaken" to loop.paymentsTaken),
                )
                scheduleNextPayment(AFTER_SUCCESS_DELAY_MS, "Payment of ${Amounts.format(outcome.amount)} approved.")
            }
            wasForced -> {
                referenceId?.let(::checkClosedPayment)
                scheduleNextPayment(AFTER_FORCED_RESTART_DELAY_MS, "Payment refreshed after 60 minutes.")
            }
            outcome is PaymentOutcome.Failed -> {
                // A failure after a long wait is most likely a timeout rather than a fault, so
                // it does not count towards the backoff.
                if (openForMs >= LONG_WAIT_MS) loop.consecutiveFailures = 0
                loop.consecutiveFailures++
                // 5s, 10s, 20s, then every 30s while it keeps failing quickly (e.g. reader off).
                val backoff = AFTER_FAILURE_BASE_DELAY_MS shl (loop.consecutiveFailures - 1).coerceAtMost(4)
                scheduleNextPayment(
                    backoff.coerceAtMost(MAX_FAILURE_DELAY_MS),
                    "Payment failed (${outcome.reason}).",
                )
            }
            else -> {
                // Cancelled on the phone or on the reader. Restart after a pause long enough for
                // the operator to tap Stop or change the amount.
                scheduleNextPayment(AFTER_CANCEL_DELAY_MS, "Payment cancelled. Tap Stop to change the amount.")
            }
        }
        render()
    }

    /**
     * After we close a payment screen ourselves, ask Zettle whether that payment went through
     * anyway (a card could have been tapped at the last moment), so it is still counted and
     * sent to MQTT.
     */
    private fun checkClosedPayment(referenceId: String) {
        try {
            CardReaderAction.Transaction(referenceId).retrieve { result ->
                if (result is ZettleResult.Completed<*>) {
                    val transaction: RetrieveResult.Completed =
                        CardReaderAction.fromRetrieveTransactionResult(result)
                    val payload = transaction.payload
                    Log.w(TAG, "Payment $referenceId completed before it was closed: ${payload.amount}")
                    runOnUiThread {
                        loop.paymentsTaken++
                        MqttPublisher.publishPayment(
                            payload.amount,
                            mapOf(
                                "reference" to payload.referenceId,
                                "transactionId" to payload.transactionId,
                                "referenceNumber" to payload.referenceNumber,
                                "cardType" to payload.cardType,
                                "entryMode" to payload.cardPaymentEntryMode,
                                "source" to "recovered",
                                "paymentsTaken" to loop.paymentsTaken,
                            ),
                        )
                        render()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not check payment $referenceId", e)
        }
    }

    // ---- UI and status -------------------------------------------------------------------

    private fun currentAmount(): Long? = Amounts.toMinorUnits(amountInput.text.toString())

    private fun currentPhase(): LoopPhase = when {
        !zettleConfigured -> LoopPhase.NOT_CONFIGURED
        loggedIn == false -> LoopPhase.LOGGED_OUT
        !loop.running -> LoopPhase.STOPPED
        loop.paymentInFlight -> LoopPhase.PAYMENT_OPEN
        else -> LoopPhase.STARTING
    }

    /** Sends the loop's current state to [TerminalStatus] (and so to MQTT if it changed). */
    private fun reportStatus() {
        TerminalStatus.setLoop(currentPhase(), statusMessage, currentAmount())
    }

    private fun render() {
        startStopButton.setText(if (loop.running) R.string.stop else R.string.start)
        loginButton.visibility = if (loggedIn == false) View.VISIBLE else View.GONE
        countText.text = getString(R.string.payments_taken, loop.paymentsTaken)
        reportStatus()
    }

    private fun renderMachineStatus() {
        machineText.text = getString(R.string.machine_status, machineState.replace('_', ' '), mqttLabel)
    }

    private fun setStatus(message: String) {
        statusMessage = message
        statusText.text = message
        reportStatus()
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)
            ?.hideSoftInputFromWindow(amountInput.windowToken, 0)
    }

    /** Lets the status report the reader's Bluetooth link (Android 12+). */
    private fun requestBluetoothPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !BluetoothMonitor.hasConnectPermission()) {
            bluetoothPermission.launch(Manifest.permission.BLUETOOTH_CONNECT)
        }
    }

    private companion object {
        const val TAG = "FppZettleTerminal"
        const val REQUEST_PAYMENT = 1001

        const val PREFS_NAME = "terminal"
        const val KEY_AMOUNT = "amount"
        const val KEY_LOOP_ENABLED = "loop_enabled"

        const val MAX_PAYMENT_DURATION_MS = 60L * 60 * 1000
        const val WATCHDOG_INTERVAL_MS = 15_000L

        const val AFTER_SUCCESS_DELAY_MS = 3_000L
        const val AFTER_CANCEL_DELAY_MS = 10_000L
        const val AFTER_FORCED_RESTART_DELAY_MS = 1_000L
        const val AFTER_FAILURE_BASE_DELAY_MS = 5_000L
        const val MAX_FAILURE_DELAY_MS = 30_000L
        const val LONG_WAIT_MS = 60_000L
        const val RESUME_DELAY_MS = 2_000L

        val NO_TIPPING = TippingConfiguration(
            ZettleReaderTippingStyle.None,
            PayPalReaderTippingStyle.None,
        )
    }
}
