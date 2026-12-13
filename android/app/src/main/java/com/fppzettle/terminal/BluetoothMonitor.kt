package com.fppzettle.terminal

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat

/**
 * Watches the phone's Bluetooth and the card reader's Bluetooth link, and reports both to
 * [TerminalStatus].
 *
 * The Zettle SDK has no public "reader connected" signal, so the reader is recognised by its
 * Bluetooth name (it contains "Zettle" or "PayPal"); once seen, its address is remembered.
 * Seeing device names needs the BLUETOOTH_CONNECT permission on Android 12 and later; without
 * it the reader link is reported as unknown (null).
 */
// Calls that need BLUETOOTH_CONNECT are guarded by hasConnectPermission() and SecurityException
// handling, which lint cannot see.
@SuppressLint("MissingPermission")
object BluetoothMonitor {

    private const val TAG = "BluetoothMonitor"
    private const val PREFS_NAME = "bluetooth"
    private const val KEY_READER_ADDRESS = "reader_address"
    private val READER_NAME = Regex("zettle|paypal", RegexOption.IGNORE_CASE)

    private lateinit var appContext: Context
    private var started = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                BluetoothAdapter.ACTION_STATE_CHANGED -> {
                    when (intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)) {
                        BluetoothAdapter.STATE_ON -> TerminalStatus.setBluetoothEnabled(true)
                        BluetoothAdapter.STATE_OFF, BluetoothAdapter.STATE_TURNING_OFF -> {
                            TerminalStatus.setBluetoothEnabled(false)
                            TerminalStatus.setReader(false, null)
                        }
                    }
                }
                BluetoothDevice.ACTION_ACL_CONNECTED, BluetoothDevice.ACTION_ACL_DISCONNECTED -> {
                    val device = intent.bluetoothDevice() ?: return
                    if (!isReader(device)) return
                    val connected = intent.action == BluetoothDevice.ACTION_ACL_CONNECTED
                    Log.i(TAG, "Card reader ${if (connected) "connected" else "disconnected"}")
                    TerminalStatus.setReader(connected, nameOf(device))
                }
            }
        }
    }

    fun start(context: Context) {
        if (started) return
        started = true
        appContext = context.applicationContext
        val filter = IntentFilter().apply {
            addAction(BluetoothAdapter.ACTION_STATE_CHANGED)
            addAction(BluetoothDevice.ACTION_ACL_CONNECTED)
            addAction(BluetoothDevice.ACTION_ACL_DISCONNECTED)
        }
        // System broadcasts still arrive with RECEIVER_NOT_EXPORTED.
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        refresh()
    }

    /** Re-reads the current state, e.g. after the Bluetooth permission has been granted. */
    fun refresh() {
        if (!started) return
        val manager = appContext.getSystemService(BluetoothManager::class.java)
        val adapter = manager?.adapter
        val enabled = try {
            adapter?.isEnabled ?: false
        } catch (e: SecurityException) {
            null
        }
        TerminalStatus.setBluetoothEnabled(enabled)
        if (enabled == false) {
            TerminalStatus.setReader(false, null)
            return
        }
        if (!hasConnectPermission()) return
        try {
            // A Bluetooth LE reader the SDK is talking to shows up as a GATT connection.
            val reader = manager?.getConnectedDevices(BluetoothProfile.GATT)?.firstOrNull { isReader(it) }
            if (reader != null) TerminalStatus.setReader(true, nameOf(reader))
        } catch (e: SecurityException) {
            Log.w(TAG, "Could not list connected devices", e)
        }
    }

    fun hasConnectPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.BLUETOOTH_CONNECT) ==
            PackageManager.PERMISSION_GRANTED

    private fun isReader(device: BluetoothDevice): Boolean {
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val address = device.address
        if (address != null && address == prefs.getString(KEY_READER_ADDRESS, null)) return true
        val name = nameOf(device) ?: return false
        if (!READER_NAME.containsMatchIn(name)) return false
        prefs.edit().putString(KEY_READER_ADDRESS, address).apply()
        return true
    }

    private fun nameOf(device: BluetoothDevice): String? = try {
        if (hasConnectPermission()) device.name else null
    } catch (e: SecurityException) {
        null
    }

    private fun Intent.bluetoothDevice(): BluetoothDevice? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE, BluetoothDevice::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(BluetoothDevice.EXTRA_DEVICE)
        }
}
