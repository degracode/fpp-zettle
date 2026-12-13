package com.fppzettle.terminal

/** Broker details entered on the MQTT settings screen. */
data class MqttSettings(
    val enabled: Boolean = false,
    val host: String = "",
    val port: Int = DEFAULT_PORT,
    val useTls: Boolean = false,
    val username: String = "",
    val password: String = "",
    val clientId: String = "",
    val topicPrefix: String = DEFAULT_TOPIC_PREFIX,
) {
    val serverUri: String
        get() {
            val h = host.trim()
            val uriHost = if (':' in h && !h.startsWith("[")) "[$h]" else h // IPv6 literal
            return "${if (useTls) "ssl" else "tcp"}://$uriHost:$port"
        }

    /** Full topic name for [suffix], e.g. topic("status") -> "fpp-zettle/status". */
    fun topic(suffix: String): String = "${topicPrefix.trim().trim('/')}/$suffix"

    /** A message describing what is wrong, or null if these settings can be used. */
    fun validationError(): String? {
        if (!enabled) return null
        val h = host.trim()
        val prefix = topicPrefix.trim().trim('/')
        return when {
            h.isEmpty() -> "Enter the broker host"
            "://" in h || h.any { it.isWhitespace() || it == '/' } ->
                "Enter just the host name or IP address, e.g. 192.168.1.10"
            port !in 1..65535 -> "The port must be between 1 and 65535"
            clientId.isBlank() -> "Enter a client ID"
            clientId.length > 64 -> "The client ID can be at most 64 characters"
            prefix.isEmpty() -> "Enter a topic prefix"
            prefix.any { it == '#' || it == '+' } -> "The topic prefix cannot contain # or +"
            else -> null
        }
    }

    val isUsable: Boolean get() = enabled && validationError() == null

    companion object {
        const val DEFAULT_PORT = 1883
        const val DEFAULT_TLS_PORT = 8883
        const val DEFAULT_TOPIC_PREFIX = "fpp-zettle"
    }
}
