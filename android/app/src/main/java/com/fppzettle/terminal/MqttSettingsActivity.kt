package com.fppzettle.terminal

import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat

/** Lets the operator enter and save the MQTT broker details. */
class MqttSettingsActivity : AppCompatActivity() {

    private lateinit var enabled: SwitchCompat
    private lateinit var host: EditText
    private lateinit var port: EditText
    private lateinit var tls: CheckBox
    private lateinit var username: EditText
    private lateinit var password: EditText
    private lateinit var clientId: EditText
    private lateinit var topicPrefix: EditText
    private lateinit var topics: TextView
    private lateinit var connection: TextView

    private val store by lazy { MqttSettingsStore(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_mqtt_settings)
        supportActionBar?.setDisplayHomeAsUpEnabled(true)

        enabled = findViewById(R.id.mqtt_enabled)
        host = findViewById(R.id.mqtt_host)
        port = findViewById(R.id.mqtt_port)
        tls = findViewById(R.id.mqtt_tls)
        username = findViewById(R.id.mqtt_username)
        password = findViewById(R.id.mqtt_password)
        clientId = findViewById(R.id.mqtt_client_id)
        topicPrefix = findViewById(R.id.mqtt_topic_prefix)
        topics = findViewById(R.id.mqtt_topics)
        connection = findViewById(R.id.mqtt_connection)

        val saved = store.load()
        enabled.isChecked = saved.enabled
        host.setText(saved.host)
        port.setText(saved.port.toString())
        tls.isChecked = saved.useTls
        username.setText(saved.username)
        password.setText(saved.password)
        clientId.setText(saved.clientId)
        topicPrefix.setText(saved.topicPrefix)
        showTopics()

        // Switch between the standard ports when TLS is toggled, unless a custom port is set.
        tls.setOnCheckedChangeListener { _, checked ->
            val current = port.text.toString().toIntOrNull()
            if (current == null || current == MqttSettings.DEFAULT_PORT || current == MqttSettings.DEFAULT_TLS_PORT) {
                port.setText((if (checked) MqttSettings.DEFAULT_TLS_PORT else MqttSettings.DEFAULT_PORT).toString())
            }
        }
        topicPrefix.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) = showTopics()
        })

        findViewById<Button>(R.id.mqtt_save).setOnClickListener { save() }

        MqttPublisher.connection.observe(this) { c ->
            connection.text = getString(R.string.mqtt_connection_status, c.state.label(), c.detail)
        }
    }

    override fun onSupportNavigateUp(): Boolean {
        finish()
        return true
    }

    private fun current() = MqttSettings(
        enabled = enabled.isChecked,
        host = host.text.toString().trim(),
        port = port.text.toString().toIntOrNull() ?: 0,
        useTls = tls.isChecked,
        username = username.text.toString(),
        password = password.text.toString(),
        clientId = clientId.text.toString().trim(),
        topicPrefix = topicPrefix.text.toString().trim(),
    )

    private fun save() {
        val settings = current()
        settings.validationError()?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            return
        }
        store.save(settings)
        MqttPublisher.configure(settings)
        Toast.makeText(this, R.string.mqtt_saved, Toast.LENGTH_SHORT).show()
    }

    private fun showTopics() {
        val s = current()
        topics.text = getString(R.string.mqtt_topics, s.topic("status"), s.topic("payment"))
    }

    private fun MqttPublisher.ConnectionState.label(): String = when (this) {
        MqttPublisher.ConnectionState.DISABLED -> "Off"
        MqttPublisher.ConnectionState.CONNECTING -> "Connecting"
        MqttPublisher.ConnectionState.CONNECTED -> "Connected"
        MqttPublisher.ConnectionState.DISCONNECTED -> "Not connected"
    }
}
