package com.omniquest.app.omniguard

import org.junit.Assert.*
import org.junit.Test

class GuardEligibilityTest {
    private val self = "com.mashiro.omniquest.debug"

    @Test
    fun hardProtectedCoreListIsSingleSourceOfTruth() {
        val mustBeHard = listOf(
            self,
            "android",
            "com.android.systemui",
            "com.android.shell",
            "com.oculus.vrshell",
            "com.oculus.systemux",
            "com.oculus.vrruntimeservice",
            "com.oculus.guardian",
            "com.oculus.horizon",
            "com.meta.shell.env.footprint.haven2025",
            "horizonos.system.runtime"
        )
        for (pkg in mustBeHard) {
            assertTrue("Expected $pkg hard-protected", OmniGuardSafetyGuard.isHardProtectedCorePackage(pkg, self))
            assertEquals(
                OmniGuardSafetyGuard.isHardProtectedCorePackage(pkg, self),
                OmniGuardSafetyGuard.isHardProtectedSystemPackage(pkg, self)
            )
            val prot = OmniGuardSafetyGuard.evaluateEnrollmentProtection(pkg, self)
            assertFalse("Expected $pkg not enrollable", prot.canEnroll)
            assertEquals(ProtectionTier.HARD, prot.primaryReason.tier)
        }

        // Non-core Meta/Oculus apps like Instagram VR or Browser are NOT hard-locked
        assertFalse(OmniGuardSafetyGuard.isHardProtectedCorePackage("com.oculus.igvr", self))
        assertFalse(OmniGuardSafetyGuard.isHardProtectedCorePackage("com.oculus.browser", self))
    }

    @Test
    fun defaultImeUidBelow10000AndPersistentAreHardProtected() {
        val defaultIme = OmniGuardSafetyGuard.evaluateEnrollmentProtection(
            packageName = "com.iflytek.inputmethod",
            selfPackage = self,
            defaultImePackage = "com.iflytek.inputmethod"
        )
        assertFalse(defaultIme.canEnroll)
        assertEquals(GuardProtectionReason.DEFAULT_IME, defaultIme.hardReason)

        // Non-default enabled IME is SOFT, not HARD!
        val nonDefaultIme = OmniGuardSafetyGuard.evaluateEnrollmentProtection(
            packageName = "com.google.android.inputmethod.latin",
            selfPackage = self,
            defaultImePackage = "com.iflytek.inputmethod",
            nonDefaultEnabledImes = setOf("com.google.android.inputmethod.latin")
        )
        assertTrue(nonDefaultIme.canEnroll)
        assertEquals(listOf(GuardProtectionReason.NON_DEFAULT_IME), nonDefaultIme.softReasons)

        val lowUid = OmniGuardSafetyGuard.evaluateEnrollmentProtection("com.example.sys", self, uid = 1000)
        assertFalse(lowUid.canEnroll)
        assertEquals(GuardProtectionReason.SYSTEM_UID, lowUid.hardReason)

        val persistent = OmniGuardSafetyGuard.evaluateEnrollmentProtection("com.example.persist", self, isPersistent = true)
        assertFalse(persistent.canEnroll)
        assertEquals(GuardProtectionReason.PERSISTENT_APP, persistent.hardReason)
    }

    @Test
    fun softProtectedAppsCanEnrollWithOverrideConfirmationIncludingVpnSystemAndSharedUid() {
        val vpn = OmniGuardSafetyGuard.evaluateEnrollmentProtection(
            packageName = "com.netclashapp.apk.hx",
            selfPackage = self,
            staticVpnPackages = setOf("com.netclashapp.apk.hx")
        )
        assertTrue(vpn.canEnroll)
        assertEquals(listOf(GuardProtectionReason.VPN_SERVICE), vpn.softReasons)

        val sysShared = OmniGuardSafetyGuard.evaluateEnrollmentProtection(
            packageName = "com.oculus.browser",
            selfPackage = self,
            isSystemApp = true,
            sharedUid = true,
            enabledA11yPackages = setOf("com.oculus.browser")
        )
        assertTrue(sysShared.canEnroll)
        assertTrue(GuardProtectionReason.SYSTEM_APP in sysShared.softReasons)
        assertTrue(GuardProtectionReason.SHARED_UID in sysShared.softReasons)
        assertTrue(GuardProtectionReason.ENABLED_A11Y in sysShared.softReasons)
    }

    @Test
    fun dynamicProbeIsolationNeverVetoesWholeCycleAndEmptyVisibleIsValid() {
        // Immersive VR game running -> visible-apps has NO 2D panels (empty set, known=true)
        val immersiveDynamic = DynamicProtectionSnapshot(
            visible = OmniGuardSafetyGuard.parseVisibleAppsProbe("WINDOW MANAGER DISPLAY CONTENTS\n  mFocusedApp=null"),
            activeVpn = ProbeResult(known = true, packages = emptySet()),
            playingAudio = ProbeResult(known = true, packages = emptySet()),
            activeCastOrRecord = ProbeResult(known = true, packages = emptySet())
        )
        assertTrue(immersiveDynamic.visible.known)
        assertTrue(immersiveDynamic.visible.packages.isEmpty())

        val decision = OmniGuardSafetyGuard.evaluateDynamicDecision(
            packageName = "com.tencent.tim",
            entry = GuardEntry(mode = GuardMode.FORCE_STOP, keepWhilePlaying = true),
            dynamic = immersiveDynamic,
            foregroundPackage = "com.beatgames.beatsaber"
        )
        assertTrue(decision.allowForceStop)
        assertTrue(decision.allowStandby)

        // Audio probe fails -> skips force-stop ONLY for keepWhilePlaying=true, STILL allows standby!
        val audioUnknown = immersiveDynamic.copy(playingAudio = ProbeResult(known = false, error = "audio unknown"))
        val withKeepPlaying = OmniGuardSafetyGuard.evaluateDynamicDecision(
            packageName = "com.tencent.tim",
            entry = GuardEntry(mode = GuardMode.FORCE_STOP, keepWhilePlaying = true),
            dynamic = audioUnknown
        )
        assertFalse(withKeepPlaying.allowForceStop)
        assertTrue(withKeepPlaying.allowStandby)

        // When keepWhilePlaying=false, audio probe unknown does NOT even block force-stop!
        val withoutKeepPlaying = OmniGuardSafetyGuard.evaluateDynamicDecision(
            packageName = "com.tencent.tim",
            entry = GuardEntry(mode = GuardMode.FORCE_STOP, keepWhilePlaying = false),
            dynamic = audioUnknown
        )
        assertTrue(withoutKeepPlaying.allowForceStop)
        assertTrue(withoutKeepPlaying.allowStandby)

        // VPN probe unknown does NOT block a non-VPN app!
        val vpnUnknown = immersiveDynamic.copy(activeVpn = ProbeResult(known = false, error = "vpn unknown"))
        val nonVpnDecision = OmniGuardSafetyGuard.evaluateDynamicDecision(
            packageName = "com.tencent.tim",
            entry = GuardEntry(mode = GuardMode.FORCE_STOP),
            dynamic = vpnUnknown,
            isStaticVpnApp = false
        )
        assertTrue(nonVpnDecision.allowForceStop)
    }
}
