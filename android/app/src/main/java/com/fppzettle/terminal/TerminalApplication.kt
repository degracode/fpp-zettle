package com.fppzettle.terminal

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.lifecycle.ProcessLifecycleOwner
import com.zettle.sdk.ZettleSDK
import com.zettle.sdk.ZettleSDKLifecycle
import com.zettle.sdk.config
import com.zettle.sdk.feature.cardreader.ui.CardReaderFeature

class TerminalApplication : Application() {

    /** False when no Zettle client ID was configured at build time. */
    var zettleConfigured: Boolean = false
        private set

    override fun onCreate() {
        super.onCreate()
        registerActivityLifecycleCallbacks(KeepScreenOn)
        registerActivityLifecycleCallbacks(SdkScreenTracker)
        configureZettle()
        MqttPublisher.configure(MqttSettingsStore(this).load())
        BluetoothMonitor.start(this)
    }

    private fun configureZettle() {
        val clientId = getString(R.string.zettle_client_id)
        if (clientId.isBlank()) {
            Log.e(TAG, "zettle.clientId is not set; see android/README.md")
            return
        }
        val redirectUrl =
            "${getString(R.string.zettle_redirect_scheme)}://${getString(R.string.zettle_redirect_host)}"

        val config = config(applicationContext) {
            isDevMode = BuildConfig.ZETTLE_DEV_MODE
            auth {
                this.clientId = clientId
                this.redirectUrl = redirectUrl
            }
            logging {
                allowWhileRoaming = false
            }
            addFeature(CardReaderFeature)
        }
        ZettleSDK.configure(config)
        // Starts/stops the SDK with the app process, as in the official example.
        ProcessLifecycleOwner.get().lifecycle.addObserver(ZettleSDKLifecycle())
        zettleConfigured = true
    }

    /**
     * Keeps the screen on for every activity in the app, including the Zettle SDK's payment
     * screen, so the device never sleeps while it is waiting for a card.
     */
    private object KeepScreenOn : ActivityLifecycleCallbacks {
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
            activity.window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }

        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    }

    private companion object {
        const val TAG = "TerminalApplication"
    }
}
