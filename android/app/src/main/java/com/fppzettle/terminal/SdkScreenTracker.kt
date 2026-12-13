package com.fppzettle.terminal

import android.app.Activity
import android.app.Application
import android.os.Bundle
import android.util.Log
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager

/**
 * Best-effort "processing" detection.
 *
 * The Zettle SDK's payment flow is its own UI and does not report its progress. This tracker
 * watches which SDK screens (activities and fragments) appear while a payment is open, and
 * treats a screen whose class name looks like card processing as `processing`. The current
 * screen name is published as `sdkScreen` in the MQTT status, so the pattern below can be
 * tuned once the real names have been seen on a device.
 */
object SdkScreenTracker : Application.ActivityLifecycleCallbacks {

    private const val TAG = "SdkScreenTracker"
    private val PROCESSING = Regex("process|authori[sz]|pin(?!g)|approv|verif", RegexOption.IGNORE_CASE)
    private val OWN_PACKAGE = SdkScreenTracker::class.java.name.substringBeforeLast('.')

    private val fragmentCallbacks = object : FragmentManager.FragmentLifecycleCallbacks() {
        override fun onFragmentResumed(fm: FragmentManager, f: Fragment) = report(f.javaClass)
    }

    private fun isSdk(activity: Activity) = !activity.javaClass.name.startsWith(OWN_PACKAGE)

    private fun report(screen: Class<*>) {
        val name = screen.simpleName.ifEmpty { screen.name }
        Log.d(TAG, "SDK screen: ${screen.name}")
        TerminalStatus.setSdkScreen(name, PROCESSING.containsMatchIn(name))
    }

    override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) {
        if (isSdk(activity) && activity is FragmentActivity) {
            activity.supportFragmentManager.registerFragmentLifecycleCallbacks(fragmentCallbacks, true)
        }
    }

    override fun onActivityResumed(activity: Activity) {
        if (isSdk(activity)) report(activity.javaClass)
    }

    override fun onActivityStarted(activity: Activity) = Unit
    override fun onActivityPaused(activity: Activity) = Unit
    override fun onActivityStopped(activity: Activity) = Unit
    override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
    override fun onActivityDestroyed(activity: Activity) = Unit
}
