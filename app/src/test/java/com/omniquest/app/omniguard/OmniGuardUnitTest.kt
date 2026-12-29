package com.omniquest.app.omniguard

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OmniGuardUnitTest {

    @Test
    fun `validates package names against shell injection`() {
        assertTrue(OmniGuardSafetyGuard.isValidPackageName("com.tencent.tim"))
        assertTrue(OmniGuardSafetyGuard.isValidPackageName("com.github.kr328.clash.foss"))
        assertFalse(OmniGuardSafetyGuard.isValidPackageName("com.foo; rm -rf /"))
        assertFalse(OmniGuardSafetyGuard.isValidPackageName("com.foo && id"))
        assertFalse(OmniGuardSafetyGuard.isValidPackageName("ab"))
    }

    @Test
    fun `parses Quest 3 multi-window visible apps output accurately`() {
        val sample = """
            mFocusedApp=ActivityRecord{b369094 u0 com.oculus.vrshell/.HomeActivity t17322}
              * ActivityRecord{572842c u0 com.pipi.pipi520x/.MainActivity t17328}
              * ActivityRecord{c9686bb u0 com.vrzwk.QuestTool/com.vrzwk.questtool.MainActivity t17330}
        """.trimIndent()
        val visible = OmniGuardSafetyGuard.parseVisibleAppsOutput(sample)
        assertTrue("com.oculus.vrshell" in visible)
        assertTrue("com.pipi.pipi520x" in visible)
        assertTrue("com.vrzwk.QuestTool" in visible)
        assertFalse("com.tencent.tim" in visible)
    }

    @Test
    fun `parses active VPN UIDs from connectivity dump and ignores WiFi`() {
        val sample = """
            NetworkAgentInfo{network{100} nc{[ Transports: WIFI Capabilities: NOT_VPN OwnerUid: 10068 AdminUids: [10068] ]}}
            NetworkAgentInfo{network{101} nc{[ Transports: VPN Capabilities: INTERNET OwnerUid: 10245 AdminUids: [10245] ]}}
        """.trimIndent()
        val uids = OmniGuardSafetyGuard.parseActiveVpnUids(sample)
        assertEquals(setOf(10245), uids)
    }

    @Test
    fun `parses playing media packages only when state is PLAYING`() {
        val sample = """
            package=com.android.bluetooth
            state=PlaybackState {state=ERROR(7), position=0}
            package=com.spotify.music
            state=PlaybackState {state=PLAYING(3), position=12345}
            package=com.netease.cloudmusic
            state=PlaybackState {state=PAUSED(2), position=5000}
        """.trimIndent()
        val playing = OmniGuardSafetyGuard.parsePlayingMediaPackages(sample)
        assertEquals(setOf("com.spotify.music"), playing)
    }

    @Test
    fun `aggregates subprocess RSS by base package name`() {
        val sample = """
             PID   RSS NAME
            3002 100000 com.tencent.tim
            3005  96744 com.tencent.tim:MSF
            8077 184944 com.microsoft.rdc.androidx
             100   1200 kworker/0:1
        """.trimIndent()
        val rss = OmniGuardSafetyGuard.parseProcessRssKb(sample)
        assertEquals(196744L, rss["com.tencent.tim"])
        assertEquals(184944L, rss["com.microsoft.rdc.androidx"])
        assertFalse(rss.containsKey("kworker/0:1"))
    }

    @Test
    fun `parses proc meminfo accurately`() {
        val sample = """
            MemTotal:        7943084 kB
            MemFree:          480716 kB
            MemAvailable:    3907992 kB
        """.trimIndent()
        val snap = OmniGuardSafetyGuard.parseProcMemInfo(sample, nowMs = 1000L)
        assertEquals(7943084L, snap.totalKb)
        assertEquals(3907992L, snap.availableKb)
        assertFalse(snap.lowMemory)
    }

    @Test
    fun `parses exact TOTAL PSS from dumpsys meminfo`() {
        val sampleA = """
            App Summary
                                   Pss(KB)
                        TOTAL PSS:   248912            TOTAL RSS:   310200
        """.trimIndent()
        assertEquals(248912L, OmniGuardSafetyGuard.parseTotalPssKb(sampleA))

        val sampleB = """
                  TOTAL   182400   120000    14000        0
        """.trimIndent()
        assertEquals(182400L, OmniGuardSafetyGuard.parseTotalPssKb(sampleB))
    }

    @Test
    fun `frozen app entry reports FROZEN runtime state`() {
        val entry = GuardAppEntry(
            packageName = "com.example.heavy",
            label = "Heavy",
            isSystemApp = false,
            isFrozen = true,
            rssKb = 0L,
            isRunning = false
        )
        assertEquals(GuardRuntimeState.FROZEN, entry.runtimeState)
    }

    @Test
    fun `evaluates 6-layer safety protection priority correctly`() {
        val dynamic = DynamicProtectionSnapshot(
            visiblePackages = setOf("com.pipi.pipi520x"),
            activeVpnPackages = setOf("com.clash.meta"),
            playingAudioPackages = setOf("com.spotify.music"),
            probeSucceeded = true
        )
        assertEquals(
            GuardProtectionReason.SYSTEM_CORE,
            OmniGuardSafetyGuard.evaluateProtection(
                packageName = "com.oculus.vrshell",
                selfPackage = "com.mashiro.omniquest.debug",
                activeImePackages = emptySet(),
                enabledA11yPackages = emptySet(),
                staticVpnPackages = emptySet(),
                ignoredStaticVpnPackages = emptySet(),
                userProtectedPackages = emptySet(),
                dynamic = dynamic
            )
        )
        assertEquals(
            GuardProtectionReason.VPN_ACTIVE,
            OmniGuardSafetyGuard.evaluateProtection(
                packageName = "com.clash.meta",
                selfPackage = "com.mashiro.omniquest.debug",
                activeImePackages = emptySet(),
                enabledA11yPackages = emptySet(),
                staticVpnPackages = setOf("com.clash.meta"),
                ignoredStaticVpnPackages = emptySet(),
                userProtectedPackages = emptySet(),
                dynamic = dynamic
            )
        )
        assertEquals(
            GuardProtectionReason.VISIBLE_WINDOW,
            OmniGuardSafetyGuard.evaluateProtection(
                packageName = "com.pipi.pipi520x",
                selfPackage = "com.mashiro.omniquest.debug",
                activeImePackages = emptySet(),
                enabledA11yPackages = emptySet(),
                staticVpnPackages = emptySet(),
                ignoredStaticVpnPackages = emptySet(),
                userProtectedPackages = emptySet(),
                dynamic = dynamic
            )
        )
        assertEquals(
            GuardProtectionReason.VPN_STATIC,
            OmniGuardSafetyGuard.evaluateProtection(
                packageName = "com.v2ray.ang",
                selfPackage = "com.mashiro.omniquest.debug",
                activeImePackages = emptySet(),
                enabledA11yPackages = emptySet(),
                staticVpnPackages = setOf("com.v2ray.ang"),
                ignoredStaticVpnPackages = emptySet(),
                userProtectedPackages = emptySet(),
                dynamic = dynamic
            )
        )
        assertEquals(
            GuardProtectionReason.NONE,
            OmniGuardSafetyGuard.evaluateProtection(
                packageName = "com.tencent.tim",
                selfPackage = "com.mashiro.omniquest.debug",
                activeImePackages = setOf("com.iflytek.inputmethod"),
                enabledA11yPackages = emptySet(),
                staticVpnPackages = setOf("com.v2ray.ang"),
                ignoredStaticVpnPackages = emptySet(),
                userProtectedPackages = emptySet(),
                dynamic = dynamic
            )
        )
    }
}
