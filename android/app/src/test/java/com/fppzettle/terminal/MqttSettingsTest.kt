package com.fppzettle.terminal

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MqttSettingsTest {

    private val valid = MqttSettings(enabled = true, host = "192.168.1.10", clientId = "fpp-zettle-abc")

    @Test
    fun buildsServerUri() {
        assertEquals("tcp://192.168.1.10:1883", valid.serverUri)
        assertEquals("ssl://broker.example.com:8883", valid.copy(host = " broker.example.com ", port = 8883, useTls = true).serverUri)
        assertEquals("tcp://[fd00::1]:1883", valid.copy(host = "fd00::1").serverUri)
    }

    @Test
    fun buildsTopics() {
        assertEquals("fpp-zettle/status", valid.topic("status"))
        assertEquals("show/zettle/payment", valid.copy(topicPrefix = "/show/zettle/ ").topic("payment"))
    }

    @Test
    fun validates() {
        assertNull(valid.validationError())
        assertTrue(valid.isUsable)
        assertNull(MqttSettings(enabled = false).validationError())
        assertFalse(MqttSettings(enabled = false).isUsable)
        assertNotNull(valid.copy(host = "").validationError())
        assertNotNull(valid.copy(host = "tcp://192.168.1.10").validationError())
        assertNotNull(valid.copy(port = 0).validationError())
        assertNotNull(valid.copy(port = 70000).validationError())
        assertNotNull(valid.copy(clientId = " ").validationError())
        assertNotNull(valid.copy(topicPrefix = "/").validationError())
        assertNotNull(valid.copy(topicPrefix = "show/#").validationError())
    }
}
