package com.omniquest.app.omniguard

import org.junit.Assert.*
import org.junit.Test

class GuardEligibilityTest {
    private val self = "com.mashiro.omniquest.debug"
    private val browser = "com.oculus.browser"

    @Test fun vendorNameDoesNotMakeInstagramCore() {
        val pkg = "com.oculus.igvr"
        assertTrue(OmniGuardSafetyGuard.supportsGuard(pkg, self, false))
        assertFalse(OmniGuardSafetyGuard.guardCore(pkg, self))
        assertTrue(OmniGuardSafetyGuard.isHardProtectedSystemPackage(pkg, self))
        for (core in listOf(self, "com.oculus.vrshell", "com.oculus.guardian", "com.android.systemui")) {
            assertFalse(OmniGuardSafetyGuard.supportsGuard(core, self, false))
            assertEquals(core != self, OmniGuardSafetyGuard.supportsGuard(core, self, true))
        }
        assertTrue(OmniGuardSafetyGuard.supportsGuard("com.oculus.unknown", self, true))
        assertTrue(OmniGuardSafetyGuard.supportsGuard(browser, self, true))
    }

    @Test fun allAndSystemNeedAcknowledgementBeforeShowingSystemApps() {
        assertFalse(GuardAppSourceFilter.THIRD_PARTY.requiresWarning(false))
        for (filter in listOf(GuardAppSourceFilter.ALL, GuardAppSourceFilter.SYSTEM)) {
            assertTrue(filter.requiresWarning(false))
            assertFalse(filter.requiresWarning(true))
        }
    }

    @Test fun systemSelectionDoesNotOverrideActiveWindow() {
        val pkg = "com.oculus.vrshell"
        fun reason(visible: Set<String>) = OmniGuardSafetyGuard.evaluateProtection(
            pkg, self, emptySet(), emptySet(), emptySet(), emptySet(), emptySet(),
            DynamicProtectionSnapshot(visiblePackages = visible), systemPackage = true)
        assertEquals(GuardProtectionReason.NONE, reason(emptySet()))
        assertEquals(GuardProtectionReason.VISIBLE_WINDOW, reason(setOf(pkg)))
        assertFalse(OmniGuardConfig().allowsSystemAction(pkg, "standby"))
    }

    @Test fun visibleAppsRemainConfigurable() {
        val entry = GuardAppEntry("com.oculus.igvr", "Instagram", false, isManaged = true,
            protectionReason = GuardProtectionReason.VISIBLE_WINDOW)
        assertTrue(entry.canConfigure && entry.isProtected && entry.isManaged)
        assertFalse(entry.copy(protectionReason = GuardProtectionReason.SYSTEM_CORE).canConfigure)
    }

    @Test fun systemRequiresSeparateConsentAndExplicitPolicy() {
        val old = OmniGuardConfig(managedPackages = setOf(browser), perAppPolicy = mapOf(browser to GuardPolicyLevel.HIBERNATE))
        assertFalse(old.allowsSystemAction(browser, "hibernate"))
        val enabled = old.copy(systemOptIns = setOf(browser))
        assertTrue(enabled.allowsSystemAction(browser, "hibernate"))
        assertFalse(enabled.allowsSystemAction(browser, "freeze"))
        assertFalse(enabled.copy(managedPackages = emptySet()).allowsSystemAction(browser, "standby"))
        val light = enabled.copy(perAppPolicy = mapOf(browser to GuardPolicyLevel.STANDBY))
        assertTrue(light.allowsSystemAction(browser, "standby"))
        assertFalse(light.allowsSystemAction(browser, "hibernate"))
        assertFalse(light.allowsSystemAction(browser, "restrict_bg"))
    }
}
