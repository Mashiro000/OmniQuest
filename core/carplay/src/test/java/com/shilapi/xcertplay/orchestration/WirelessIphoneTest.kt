package com.shilapi.xcertplay.orchestration

import org.junit.Assert.*
import org.junit.Test

class WirelessIphoneTest {
    @Test fun loneLaptopIsNotAPhone() {
        assertFalse(isWirelessIphone("HXDD233-LAPTOP", false))
    }

    @Test fun iphoneWithoutCachedServices() {
        assertTrue(isWirelessIphone("我的 iPhone", false))
    }

    @Test fun renamedPhoneWithIap2() {
        assertTrue(isWirelessIphone("Phone", true))
    }
}
