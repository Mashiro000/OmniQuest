package com.omniquest.app.accessibility

import android.accessibilityservice.AccessibilityServiceInfo

internal object WindowCompatibility {
    fun usesGestures(capabilities: Int) =
        capabilities and AccessibilityServiceInfo.CAPABILITY_CAN_PERFORM_GESTURES != 0

    data class Plan(val enabled: Set<String>, val suspended: Set<String>)

    fun plan(active: Set<String>, suspended: Set<String>, gestures: Set<String>, enable: Boolean): Plan {
        if (!enable) return Plan(active + suspended, emptySet())
        val affected = active.intersect(gestures)
        return Plan(active - affected, suspended + affected)
    }
}
