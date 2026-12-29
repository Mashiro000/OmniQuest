package com.omniquest.app.qgo

import org.junit.Assert.*
import org.junit.Test

class QgoForegroundTest {
    private val game = "topResumedActivity=ActivityRecord{ab u0 com.game.quest/.Main t22}"
    @Test fun preferTopResumedAndIgnoreOtherUsers() {
        val shell = "mResumedActivity: ActivityRecord{ff u0 com.oculus.vrshell/.Shell t6}"
        assertEquals("com.game.quest", QgoForeground.parse("$shell\n$game", 0))
        assertNull(QgoForeground.parse(game, 1))
        assertEquals("com.oculus.vrshell", QgoForeground.parse(shell, 0))
    }
    @Test fun ambiguousFocusOrErrorsNeverTriggerGame() {
        assertNull(QgoForeground.parse("$game\n" + game.replace("game", "other"), 0))
        assertNull(QgoForeground.parse("Permission Denial", 0))
        assertNull(QgoForeground.parse("topResumedActivity=null", 0))
    }
    @Test fun questSecondaryShellMustNotTriggerHomeRestore() {
        val home = "topResumedActivity=ActivityRecord{ab u0 com.oculus.vrshell/.HomeActivity t18}"
        val panels = "Display #0 (activities from top to bottom):\n$game\nDisplay #437 (activities from top to bottom):\n$home"
        assertEquals("com.game.quest", QgoForeground.parse(panels, 0))
        assertNull(QgoForeground.parse(panels.replace("#0 ", "#10 "), 0))
    }

    @Test fun alternatePackageIdsPreserveGenreTier() {
        assertEquals(QgoTier.PERFORMANCE, QgoPresetCatalog.recommendedTier("com.vertigogames.ImpactDevelopment"))
        assertEquals(QgoTier.HD_PLUS, QgoPresetCatalog.recommendedTier("com.Miragesoft.RealVrFishingQ"))
        assertEquals(QgoTier.PERFORMANCE, QgoPresetCatalog.recommendedTier("unity.SUPERHOT_Team.SUPERHOT_VR_QA"))
    }
    @Test fun questWindowFocusMustAgreeWithActivity() {
        val panel = """Display: mDisplayId=542
          mCurrentFocus=null
          Display: mDisplayId=0
          mCurrentFocus=Window{ab u0 com.game.quest/.Main}
          mFocusedApp=ActivityRecord{cd u0 com.game.quest/.Main t2}"""
        assertEquals("com.game.quest", QgoForeground.parse(panel, 0))
        assertNull(QgoForeground.parse(panel.replaceFirst("com.game", "com.overlay"), 0))
        assertNull(QgoForeground.parse(panel, 1))
    }
}
