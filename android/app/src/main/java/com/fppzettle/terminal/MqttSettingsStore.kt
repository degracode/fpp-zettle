package com.fppzettle.terminal

import android.content.Context
import java.util.UUID

/**
 * Saves the broker details in the app's private storage, which other apps cannot read.
 * The password is stored there as plain text.
 */
class MqttSettingsStore(context: Context) {

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    fun load(): MqttSettings = MqttSettings(
        enabled = prefs.getBoolean(KEY_ENABLED, false),
        host = prefs.getString(KEY_HOST, "").orEmpty(),
        port = prefs.getInt(KEY_PORT, MqttSettings.DEFAULT_PORT),
        useTls = prefs.getBoolean(KEY_TLS, false),
        username = prefs.getString(KEY_USERNAME, "").orEmpty(),
        password = prefs.getString(KEY_PASSWORD, "").orEmpty(),
        clientId = prefs.getString(KEY_CLIENT_ID, null) ?: defaultClientId(),
        topicPrefix = prefs.getString(KEY_TOPIC_PREFIX, MqttSettings.DEFAULT_TOPIC_PREFIX).orEmpty(),
    )

    fun save(settings: MqttSettings) {
        prefs.edit()
            .putBoolean(KEY_ENABLED, settings.enabled)
            .putString(KEY_HOST, settings.host.trim())
            .putInt(KEY_PORT, settings.port)
            .putBoolean(KEY_TLS, settings.useTls)
            .putString(KEY_USERNAME, settings.username)
            .putString(KEY_PASSWORD, settings.password)
            .putString(KEY_CLIENT_ID, settings.clientId.trim())
            .putString(KEY_TOPIC_PREFIX, settings.topicPrefix.trim())
            .apply()
    }

    /** A client ID unique to this install, so two phones never kick each other off the broker. */
    private fun defaultClientId(): String {
        val id = "fpp-zettle-" + UUID.randomUUID().toString().take(8)
        prefs.edit().putString(KEY_CLIENT_ID, id).apply()
        return id
    }

    private companion object {
        const val PREFS_NAME = "mqtt"
        const val KEY_ENABLED = "enabled"
        const val KEY_HOST = "host"
        const val KEY_PORT = "port"
        const val KEY_TLS = "tls"
        const val KEY_USERNAME = "username"
        const val KEY_PASSWORD = "password"
        const val KEY_CLIENT_ID = "client_id"
        const val KEY_TOPIC_PREFIX = "topic_prefix"
    }
}
