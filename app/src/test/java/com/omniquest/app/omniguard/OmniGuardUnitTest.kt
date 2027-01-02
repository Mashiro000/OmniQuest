package com.omniquest.app.omniguard

import com.omniquest.app.omniguard.daemon.EventLogParser
import com.omniquest.app.omniguard.daemon.SystemEvent
import com.omniquest.app.omniguard.daemon.WakeupBackoffTracker
import org.junit.Assert.*
import org.junit.Test

class OmniGuardUnitTest {

    @Test
    fun validatesPackageNamesAgainstShellInjection() {
        assertTrue(OmniGuardSafetyGuard.isValidPackageName("com.tencent.tim"))
        assertTrue(OmniGuardSafetyGuard.isValidPackageName("VirtualDesktop.Android"))
        assertFalse(OmniGuardSafetyGuard.isValidPackageName("com.foo; rm -rf /"))
        assertFalse(OmniGuardSafetyGuard.isValidPackageName("com.foo && id"))
        assertFalse(OmniGuardSafetyGuard.isValidPackageName("ab"))
    }

    @Test
    fun parsesRealQuest3Android14EventLogLinesAccurately() {
        // Real Quest 3 Android 14 am_proc_start samples
        val svcLine = "01-02 15:18:46.601  1553  1659 I am_proc_start: [0,23761,10057,com.meta.rl.trust.service,service,{com.meta.rl.trust.service/androidx.work.impl.background.systemjob.SystemJobService}]"
        val svcEv = EventLogParser.parseLine(svcLine) as? SystemEvent.ProcStart
        assertNotNull(svcEv)
        assertEquals(0, svcEv!!.userId)
        assertEquals(23761, svcEv.pid)
        assertEquals(10057, svcEv.uid)
        assertEquals("com.meta.rl.trust.service", svcEv.packageName)
        assertEquals("service", svcEv.hostingType)
        assertFalse(svcEv.isActivityLaunch)

        val provLine = "01-02 15:27:44.681  1553  1659 I am_proc_start: [0,11332,10075,com.oculus.hzosgallery:remote,content provider,{com.oculus.hzosgallery/com.oculus.hzosgallery.database.GalleryContentProvider}]"
        val provEv = EventLogParser.parseLine(provLine) as? SystemEvent.ProcStart
        assertNotNull(provEv)
        assertEquals("com.oculus.hzosgallery", provEv!!.packageName)
        assertEquals("content provider", provEv.hostingType)

        // Real Quest 3 am_proc_died
        val diedLine = "01-02 16:01:40.838  1553  2921 I am_proc_died: [0,15439,VirtualDesktop.Android,0,2]"
        val diedEv = EventLogParser.parseLine(diedLine) as? SystemEvent.ProcDied
        assertNotNull(diedEv)
        assertEquals("VirtualDesktop.Android", diedEv!!.packageName)
        assertEquals(15439, diedEv.pid)

        // Real Quest 3 wm_set_resumed_activity
        val resumedLine = "01-02 15:37:51.676  1553  1580 I wm_set_resumed_activity: [0,VirtualDesktop.Android/md59102214312e19799944a61bf7bc2f23e.VrActivity,positionChildTaskAt]"
        val resumedEv = EventLogParser.parseLine(resumedLine) as? SystemEvent.ResumedActivity
        assertNotNull(resumedEv)
        assertEquals("VirtualDesktop.Android", resumedEv!!.packageName)

        // FocusPlaceholderActivity is filtered out to avoid false leave-foreground triggers
        val placeholderLine = "01-02 15:37:48.298  1553  1978 I wm_set_resumed_activity: [0,com.oculus.vrshell/.FocusPlaceholderActivity,minimalResumeActivityLocked - onActivityStateChanged]"
        assertNull(EventLogParser.parseLine(placeholderLine))

        // Real Quest 3 wm_task_removed
        val taskRemLine = "01-02 16:01:40.852  1553  2921 I wm_task_removed: [22765,22764,0,removeChild, last child = ActivityRecord{1e1cb00 u0 VirtualDesktop.Android/md59102214312e19799944a61bf7bc2f23e.VrActivity t-1 f}} in Task{396597e #22765 type=standard I=VirtualDesktop.Android/md59102214312e19799944a61bf7bc2f23e.VrActivity}]"
        val taskRemEv = EventLogParser.parseLine(taskRemLine) as? SystemEvent.TaskRemoved
        assertNotNull(taskRemEv)
        assertEquals("VirtualDesktop.Android", taskRemEv!!.packageName)
        assertEquals(22765, taskRemEv.taskId)

        // Real Quest 3 wm_stop_activity & wm_add_to_stopping (multi-panel makeInvisible)
        val stopAct = EventLogParser.parseLine("01-02 16:47:50.084  1553  1638 I wm_stop_activity: [0,226978075,com.omniquest.guardtest.target/.MainActivity]") as? SystemEvent.ActivityStopped
        assertNotNull(stopAct)
        assertEquals("com.omniquest.guardtest.target", stopAct!!.packageName)

        val addStop = EventLogParser.parseLine("01-02 16:47:50.035  1553  1638 I wm_add_to_stopping: [0,226978075,com.omniquest.guardtest.target/.MainActivity,makeInvisible]") as? SystemEvent.ActivityStopped
        assertNotNull(addStop)
        assertEquals("com.omniquest.guardtest.target", addStop!!.packageName)

        // Real Quest 3 screen_toggled & power_screen_state
        val screenOff = EventLogParser.parseLine("01-02 16:04:53.560  1553  1553 I screen_toggled: 0") as? SystemEvent.ScreenState
        assertNotNull(screenOff)
        assertFalse(screenOff!!.screenOn)

        val powerOff = EventLogParser.parseLine("01-02 16:04:53.562  1553  1553 I power_screen_state: [0,3,0,0,197]") as? SystemEvent.ScreenState
        assertNotNull(powerOff)
        assertFalse(powerOff!!.screenOn)

        val powerOn = EventLogParser.parseLine("01-02 16:10:00.100  1553  1553 I power_screen_state: [1,0,0,0,120]") as? SystemEvent.ScreenState
        assertTrue(powerOn!!.screenOn)
    }

    @Test
    fun parsesFallbackResumedActivityAndServiceWakeupCaller() {
        val dump = """
            ResumedActivity: ActivityRecord{e5e8be0 u0 com.oculus.vrshell/.HomeActivity t22537}
            topResumedActivity=ActivityRecord{12345 u0 com.tencent.tim/.SplashActivity t22540}
        """.trimIndent()
        assertEquals("com.tencent.tim", EventLogParser.parseResumedActivityDump(dump))

        val serviceDump = """
            * ServiceRecord{abc u0 com.omniquest.guardtest.target/.StickyService}
              Bindings:
              * IntentBindRecord{def}:
                * AppBindRecord{123 com.omniquest.guardtest.target/.StickyService:com.omniquest.guardtest.waker}
        """.trimIndent()
        assertEquals(
            "com.omniquest.guardtest.waker",
            EventLogParser.parseServiceWakeupCaller(serviceDump, "com.omniquest.guardtest.target")
        )
    }

    @Test
    fun exponentialBackoffPausesAfterTenWakeupsPerMinute() {
        val tracker = WakeupBackoffTracker(windowMs = 60_000L, maxWakeupsInWindow = 10, baseBackoffMs = 60_000L)
        var now = 1_000_000L
        repeat(10) {
            val d = tracker.recordWakeup("com.noisy.app", now)
            assertTrue(d.shouldSuppress)
            assertFalse(d.inBackoff)
            now += 1_000L
        }
        // 11th wakeup inside 60s triggers backoff + alert
        val eleventh = tracker.recordWakeup("com.noisy.app", now)
        assertFalse(eleventh.shouldSuppress)
        assertTrue(eleventh.inBackoff)
        assertTrue(eleventh.shouldEmitAlert)
        assertTrue("com.noisy.app" in tracker.activeBackoffPackages(now))

        // Clearing when user returns app to foreground resets backoff
        tracker.clear("com.noisy.app")
        assertTrue(tracker.recordWakeup("com.noisy.app", now + 1_000L).shouldSuppress)
    }

    @Test
    fun migratesLegacyV1ConfigToV2Cleanly() {
        val legacyJson = """
            {
              "autoEnabled": true,
              "dryRunOnly": false,
              "closeWindowDelaySeconds": 7,
              "screenOffHibernateEnabled": true,
              "screenOffDelayMinutes": 3,
              "autoHibernateEnabled": true,
              "autoHibernateMinutes": 45,
              "lowMemGuardEnabled": true,
              "lowMemThresholdMb": 2000,
              "defaultPolicyLevel": "HIBERNATE",
              "systemOptIns": ["com.oculus.browser"],
              "managedPackages": ["com.a.hib", "com.b.restrict", "com.c.standby", "com.d.freeze", "com.oculus.browser"],
              "perAppPolicy": {
                "com.a.hib": "HIBERNATE",
                "com.b.restrict": "RESTRICT_BG",
                "com.c.standby": "STANDBY",
                "com.d.freeze": "FREEZE",
                "com.oculus.browser": "STANDBY"
              },
              "originalModes": {
                "com.a.hib": {
                  "RUN_IN_BACKGROUND": "allow",
                  "RUN_ANY_IN_BACKGROUND": "default"
                }
              },
              "frozenPackages": ["com.e.alreadyfrozen"]
            }
        """.trimIndent()

        val migrated = OmniGuardStore.migrateLegacyConfigJson(legacyJson)
        assertTrue(migrated.enabled)
        assertTrue(migrated.onboardingCompleted)
        assertEquals(7, migrated.leaveDelaySeconds)
        assertEquals(3, migrated.screenOffMinutes)
        assertTrue(migrated.lowMemAutoEnabled)
        assertEquals(2000, migrated.lowMemThresholdMb)

        assertEquals(GuardMode.FORCE_STOP, migrated.entries["com.a.hib"]?.mode)
        assertEquals(GuardMode.FORCE_STOP, migrated.entries["com.b.restrict"]?.mode)
        assertEquals(GuardMode.STANDBY, migrated.entries["com.c.standby"]?.mode)
        assertEquals(GuardMode.STANDBY, migrated.entries["com.oculus.browser"]?.mode)
        assertEquals(45, migrated.entries["com.c.standby"]?.escalateMinutes)

        // FREEZE moved out of background entries into independent frozenPackages
        assertFalse("com.d.freeze" in migrated.entries)
        assertTrue("com.d.freeze" in migrated.frozenPackages)
        assertTrue("com.e.alreadyfrozen" in migrated.frozenPackages)

        // systemOptIns migrated to userOverrides
        assertTrue("com.oculus.browser" in migrated.userOverrides)

        // originalModes migrated
        assertEquals("allow", migrated.originalModes["com.a.hib"]?.runInBackground)
        assertEquals("default", migrated.originalModes["com.a.hib"]?.runAnyInBackground)
    }

    @Test
    fun parsesVisibleVpnAudioMediaRssAndMeminfo() {
        val visible = OmniGuardSafetyGuard.parseVisibleAppsOutput(
            "mFocusedApp=ActivityRecord{b369094 u0 com.oculus.vrshell/.HomeActivity t17322}\n" +
                "  * Task{1 #10 U=0 visible=true visibleRequested=true}\n" +
                "    * ActivityRecord{572842c u0 com.pipi.pipi520x/.MainActivity t17328}\n" +
                "  * Task{2 #11 U=0 visible=false visibleRequested=false}\n" +
                "    * ActivityRecord{9999999 u0 com.bg.hidden/.MainActivity t17329}"
        )
        assertEquals(setOf("com.oculus.vrshell", "com.pipi.pipi520x"), visible)
        assertFalse("com.bg.hidden" in visible)

        val vpnUids = OmniGuardSafetyGuard.parseActiveVpnUids(
            "NetworkAgentInfo{network{100} nc{[ Transports: WIFI Capabilities: NOT_VPN OwnerUid: 10068 ]}}\n" +
                "NetworkAgentInfo{network{101} nc{[ Transports: VPN Capabilities: INTERNET OwnerUid: 10245 AdminUids: [10245] ]}}"
        )
        assertEquals(setOf(10245), vpnUids)

        val audioOk = OmniGuardSafetyGuard.parsePlayingAudioUids("AudioPlaybackConfiguration piid:455 u/pid:10111/1235 state:started")
        assertTrue(audioOk.known)
        assertEquals(setOf(10111), audioOk.uids)

        val audioUnresolved = OmniGuardSafetyGuard.parsePlayingAudioUids("state:started no uid here")
        assertFalse(audioUnresolved.known)

        val rss = OmniGuardSafetyGuard.parseProcessRssKb(
            "PID RSS NAME\n3002 100000 com.tencent.tim\n3005 96744 com.tencent.tim:MSF\n100 1200 kworker/0:1"
        )
        assertEquals(196744L, rss["com.tencent.tim"])
        assertFalse(rss.containsKey("kworker/0:1"))

        val mem = OmniGuardSafetyGuard.parseProcMemInfo(
            "MemTotal:        7943084 kB\nMemFree:          480716 kB\nMemAvailable:    3907992 kB",
            nowMs = 1000L
        )
        assertEquals(7943084L, mem.totalKb)
        assertEquals(3907992L, mem.availableKb)
        assertFalse(mem.lowMemory)
    }
}
