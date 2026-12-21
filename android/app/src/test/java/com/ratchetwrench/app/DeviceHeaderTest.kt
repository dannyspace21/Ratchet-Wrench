package com.ratchetwrench.app

import com.ratchetwrench.app.data.Api
import org.junit.Assert.assertEquals
import org.junit.Test

/** Settings > Connected devices (D171): what the phone tells the server it is. */
class DeviceHeaderTest {
    @Test
    fun makerOnceThenModel() {
        assertEquals("Google Pixel 9 Pro", Api.deviceName("Google", "Pixel 9 Pro"))
        assertEquals("Samsung SM-S921U", Api.deviceName("samsung", "SM-S921U"))
        assertEquals("motorola moto g 5G", Api.deviceName("motorola", "motorola moto g 5G"))
    }

    @Test
    fun headerTextIsPlainAsciiAndShort() {
        assertEquals("Xiaomi Redmi Note", Api.headerText("Xiaomi Redmi Note\u2122"))
        assertEquals(96, Api.headerText("x".repeat(200)).length)
    }
}
