package com.shilapi.xcertplay.orchestration

internal fun isWirelessIphone(name: String?, hasIap2: Boolean): Boolean =
    name?.contains("iPhone", ignoreCase = true) == true || hasIap2
