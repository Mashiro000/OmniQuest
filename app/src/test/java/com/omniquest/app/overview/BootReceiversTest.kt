package com.omniquest.app.overview

import com.omniquest.app.ui.StartupAppItem
import org.junit.Assert.*
import org.junit.Test

class BootReceiversTest {
    @Test fun sharedReceiversMustKeepOtherWakeups() {
        val boot = setOf("android.intent.action.BOOT_COMPLETED", "android.intent.action.LOCKED_BOOT_COMPLETED")
        assertTrue(BootReceivers.bootOnly(boot))
        assertFalse(BootReceivers.bootOnly(boot + "android.intent.action.MY_PACKAGE_REPLACED"))
        assertFalse(BootReceivers.bootOnly(emptySet()))
    }

    @Test fun onlyAdjustReceiversEnabledBeforeDisabling() {
        val all = listOf("main", "lockedBoot", "disabledByDefault")
        val enabled = setOf("main", "lockedBoot")
        val changed = BootReceivers.targets(all, enabled, emptyList(), false, false)
        assertEquals(enabled.toList(), changed)
        assertEquals(changed, BootReceivers.targets(all, emptySet(), changed, true, false))
        assertTrue(BootReceivers.targets(all, emptySet(), emptyList(), true, true).isEmpty())
    }

    @Test fun commandOnlyAcceptsComponentsAndQuotesNestedClass() {
        val name = "app.demo/app.demo.Main\$Boot"
        assertEquals("pm disable --user 10 '$name'", BootReceivers.command(10, name, 2))
        assertEquals("pm default-state --user 0 '$name'", BootReceivers.command(0, name, 0))
        for (invalid in listOf("app.demo", "app.demo/", "a/b;echo", "a/b'")) {
            assertTrue(runCatching { BootReceivers.command(0, invalid, 2) }.isFailure)
        }
    }

    @Test fun systemItemsNeverEnterRecommendations() {
        val app = StartupAppItem("app.demo", "Demo", true, false, advice = StartupAdvice.DISABLE)
        val report = StartupAuditReport(listOf(app, app.copy(system = true), app.copy(appEnabled = false)), true)
        assertEquals(listOf(app), report.recommended)
    }
}
