package com.omniquest.app.keymapper

import android.view.KeyEvent
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyMapperEngineTest {
    @Test
    fun legacyRulesKeepTheirActionAndDefaultBehavior() {
        val config = Json.decodeFromString<KeyMapperConfig>(
            """{"masterEnabled":true,"rules":[{"triggerKeyCodes":[96],"actions":[{"actionType":"SIMULATE_KEY","targetKeyCodes":[97]}]}]}"""
        )
        val rule = config.rules.single()
        assertEquals(KeyActionType.SIMULATE_KEY, rule.actions.single().actionType)
        assertEquals(listOf(97), rule.actions.single().targetKeyCodes)
        assertEquals(KeyTriggerType.SHORT_PRESS, rule.triggerType)
        assertEquals(KeyBehaviorMode.INTERCEPT_ON_MATCH, rule.keyBehavior)
        assertEquals(KeyMappingRule.SCENE_GLOBAL_ID, config.preferredSceneId)
    }

    @Test
    fun singlePressWithoutDoubleBindingRunsImmediatelyAndPassesBothEvents() = runBlocking {
        val rule = rule("single", KeyTriggerType.SHORT_PRESS, KeyEvent.KEYCODE_BUTTON_X)
        val fixture = Fixture(this, listOf(rule))
        assertFalse(fixture.down(KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(listOf("single"), fixture.executed)
        assertFalse(fixture.up(KeyEvent.KEYCODE_BUTTON_X))
        assertEquals(listOf("single"), fixture.executed)
    }

    @Test
    fun chordCancelsPendingSingleAndLongActions() = runBlocking {
        val a = KeyEvent.KEYCODE_BUTTON_X
        val b = KeyEvent.KEYCODE_BUTTON_B
        val fixture = Fixture(this, listOf(
            rule("single", KeyTriggerType.SHORT_PRESS, a),
            rule("long", KeyTriggerType.LONG_PRESS, a),
            rule("chord", KeyTriggerType.COMBO, a, b)
        ))
        assertFalse(fixture.down(a))
        assertFalse(fixture.down(b))
        assertFalse(fixture.up(b))
        assertFalse(fixture.up(a))
        assertEquals(listOf("chord"), fixture.executed)
    }

    @Test
    fun longPressDoesNotRunSingleAtReleaseAndStillPassesThrough() = runBlocking {
        val a = KeyEvent.KEYCODE_BUTTON_X
        val fixture = Fixture(this, listOf(
            rule("single", KeyTriggerType.SHORT_PRESS, a),
            rule("long", KeyTriggerType.LONG_PRESS, a).copy(customLongPressMs = 150)
        ))
        assertFalse(fixture.down(a))
        delay(210)
        assertFalse(fixture.up(a))
        assertEquals(listOf("long"), fixture.executed)
    }

    @Test
    fun observeModeShowsWinnerAndSuppressedRuleWithoutExecutingOrIntercepting() = runBlocking {
        val a = KeyEvent.KEYCODE_BUTTON_X
        val fixture = Fixture(this, listOf(
            rule("higher", KeyTriggerType.SHORT_PRESS, a).copy(priority = 80, keyBehavior = KeyBehaviorMode.INTERCEPT_ALWAYS),
            rule("lower", KeyTriggerType.SHORT_PRESS, a)
        ), observeOnly = true)
        assertFalse(fixture.down(a))
        assertFalse(fixture.up(a))
        assertTrue(fixture.executed.isEmpty())
        assertEquals(listOf("higher", "lower"), fixture.traces.map { it.matchedRuleTitle })
        assertTrue(fixture.traces.last().executionResult.contains("覆盖"))
    }

    @Test
    fun injectedEventCannotRetriggerItsMapping() = runBlocking {
        val a = KeyEvent.KEYCODE_BUTTON_X
        val fixture = Fixture(this, listOf(rule("single", KeyTriggerType.SHORT_PRESS, a)))
        fixture.engine.markReplayBypass(a)
        assertFalse(fixture.engine.onKeyEvent(a, KeyEvent.ACTION_DOWN, 0, virtual = true))
        assertFalse(fixture.engine.onKeyEvent(a, KeyEvent.ACTION_UP, 0, virtual = true))
        assertTrue(fixture.executed.isEmpty())
        fixture.down(a)
        fixture.up(a)
        assertEquals(listOf("single"), fixture.executed)
    }

    @Test
    fun appScopeTakesPrecedenceWhenItMatches() {
        val a = KeyEvent.KEYCODE_BUTTON_X
        val global = rule("global", KeyTriggerType.SHORT_PRESS, a).copy(priority = 100)
        val app = rule("app", KeyTriggerType.SHORT_PRESS, a).copy(
            conditions = RuleConditions(scopeMode = KeyScopeMode.ONLY_APPS, scopePackages = listOf("example.app"))
        )
        val config = KeyMapperConfig(rules = listOf(global, app))
        assertEquals(listOf(app, global), KeyMapperEngine.resolveActiveRules(config, null, KeyEnvironmentSnapshot(foregroundPackage = "example.app")))
        assertEquals(listOf(global), KeyMapperEngine.resolveActiveRules(config, null, KeyEnvironmentSnapshot()))
    }

    @Test
    fun doublePressShadowsItsPendingSingleAndPassesThrough() = runBlocking {
        val a = KeyEvent.KEYCODE_BUTTON_X
        val fixture = Fixture(this, listOf(
            rule("single", KeyTriggerType.SHORT_PRESS, a),
            rule("double", KeyTriggerType.DOUBLE_PRESS, a).copy(customDoublePressMs = 150)
        ))
        assertFalse(fixture.down(a))
        assertFalse(fixture.up(a))
        assertTrue(fixture.executed.isEmpty())
        assertFalse(fixture.down(a))
        assertFalse(fixture.up(a))
        assertEquals(listOf("double"), fixture.executed)
    }

    @Test
    fun backupRoundTripKeepsRulesProfilesAndUnknownActions() {
        val incoming = KeyMapperStore.decodeBackup(
            """{"formatVersion":2,"scenes":[{"id":"movies","name":"Movies"}],"rules":[{"id":"r","sceneId":"movies","triggerKeyCodes":[97],"actions":[{"actionType":"FUTURE_ACTION","targetPackage":"example.missing"},{"actionType":"OPEN_HOME"}]}],"actionMenus":[{"id":"panel","name":"Panel"}]}"""
        )
        val raw = KeyMapperStore.json.encodeToString(KeyMapperConfig.serializer(), incoming)
        val restored = KeyMapperStore.decodeBackup(raw)
        assertEquals(incoming, restored)
        assertEquals("movies", restored.scenes.single().id)
        assertEquals("panel", restored.actionMenus.single().id)
        val unknown = restored.rules.single().actions.first()
        assertEquals(KeyActionType.UNAVAILABLE, unknown.actionType)
        assertEquals("FUTURE_ACTION", unknown.unknownActionId)
        assertEquals("example.missing", unknown.targetPackage)
    }

    @Test(expected = IllegalArgumentException::class)
    fun futureBackupVersionIsRejectedBeforeImport() {
        KeyMapperStore.decodeBackup("""{"formatVersion":999}""")
    }

    @Test
    fun onlySystemHardUnsupportedKeysAreBlockedWhileWarnKeysExecuteWhenForceEnabled() = runBlocking {
        // 真正不可接管的系统硬限制键
        for (hard in listOf(
            0,
            KeyEvent.KEYCODE_HOME,
            KeyEvent.KEYCODE_APP_SWITCH,
            KeyEvent.KEYCODE_POWER,
            KeyEvent.KEYCODE_SLEEP,
            KeyEvent.KEYCODE_WAKEUP
        )) {
            assertEquals(KeyProtection.Level.UNSUPPORTED, KeyProtection.binding(hard).level)
            assertTrue(KeyProtection.binding(hard).unsupported)
        }

        // 风险提示键：允许绑定、需要二次确认、强制开启后在引擎中正常触发执行
        val warnKeys = listOf(
            KeyEvent.KEYCODE_VOLUME_UP,
            KeyEvent.KEYCODE_BUTTON_A,
            KeyEvent.KEYCODE_BUTTON_B,
            KeyEvent.KEYCODE_BUTTON_SELECT,
            KeyEvent.KEYCODE_BACK,
            KeyEvent.KEYCODE_DPAD_UP
        )
        for (k in warnKeys) {
            assertEquals(KeyProtection.Level.WARN, KeyProtection.binding(k).level)
            assertFalse(KeyProtection.binding(k).unsupported)
            val r = rule("warn_$k", KeyTriggerType.SHORT_PRESS, k).copy(forceEnabled = true)
            assertEquals(null, KeyProtection.unsupportedReason(r))
            val check = KeyProtection.checkConfirmation(r, KeyMapperConfig())
            assertTrue(check.needsConfirmation)
            assertTrue(check.riskReasons.isNotEmpty())
        }

        val volRule = rule("vol_up", KeyTriggerType.SHORT_PRESS, KeyEvent.KEYCODE_VOLUME_UP).copy(forceEnabled = true)
        val padARule = rule("pad_a", KeyTriggerType.SHORT_PRESS, KeyEvent.KEYCODE_BUTTON_A).copy(forceEnabled = true)
        val homeRule = rule("home", KeyTriggerType.SHORT_PRESS, KeyEvent.KEYCODE_HOME).copy(forceEnabled = true)
        val fixture = Fixture(this, listOf(volRule, padARule, homeRule))

        fixture.down(KeyEvent.KEYCODE_VOLUME_UP)
        fixture.up(KeyEvent.KEYCODE_VOLUME_UP)
        fixture.down(KeyEvent.KEYCODE_BUTTON_A)
        fixture.up(KeyEvent.KEYCODE_BUTTON_A)
        assertFalse(fixture.down(KeyEvent.KEYCODE_HOME))
        assertFalse(fixture.up(KeyEvent.KEYCODE_HOME))
        assertEquals(listOf("vol_up", "pad_a"), fixture.executed)
    }

    @Test
    fun confirmationCheckDetectsRuleConflictsAcrossSameAndGlobalScene() {
        val existing = rule("existing_x", KeyTriggerType.SHORT_PRESS, KeyEvent.KEYCODE_BUTTON_X)
        val incoming = rule("new_x", KeyTriggerType.LONG_PRESS, KeyEvent.KEYCODE_BUTTON_X)
        val check = KeyProtection.checkConfirmation(incoming, KeyMapperConfig(rules = listOf(existing)))
        assertTrue(check.needsConfirmation)
        assertEquals(listOf(existing), check.conflictingRules)
        assertTrue(check.summaryMessage().contains("existing_x"))
    }

    @Test
    fun gamepadMotionMapperConvertsHatAndTriggersWithPairedDownUp() {
        val mapper = GamepadMotionMapper()
        // 按下左方向 + 左扳机
        val down1 = mapper.processAxes("pad1", hatX = -1f, hatY = 0f, lTrigger = 0.8f, rTrigger = 0f)
        assertEquals(
            listOf(
                GamepadMotionMapper.KeyTransition(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_DOWN),
                GamepadMotionMapper.KeyTransition(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.ACTION_DOWN)
            ),
            down1
        )
        // 持续按住不重复触发
        assertTrue(mapper.processAxes("pad1", hatX = -1f, hatY = 0f, lTrigger = 0.9f, rTrigger = 0f).isEmpty())

        // 切换到右方向 + 右扳机，同时松开左方向和左扳机
        val switch1 = mapper.processAxes("pad1", hatX = 1f, hatY = 1f, lTrigger = 0.1f, rTrigger = 0.7f)
        assertEquals(
            listOf(
                GamepadMotionMapper.KeyTransition(KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.ACTION_UP),
                GamepadMotionMapper.KeyTransition(KeyEvent.KEYCODE_BUTTON_L2, KeyEvent.ACTION_UP),
                GamepadMotionMapper.KeyTransition(KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.ACTION_DOWN),
                GamepadMotionMapper.KeyTransition(KeyEvent.KEYCODE_DPAD_DOWN, KeyEvent.ACTION_DOWN),
                GamepadMotionMapper.KeyTransition(KeyEvent.KEYCODE_BUTTON_R2, KeyEvent.ACTION_DOWN)
            ),
            switch1
        )

        // 全部归零释放
        val upAll = mapper.processAxes("pad1", hatX = 0f, hatY = 0f, lTrigger = 0f, rTrigger = 0f)
        assertEquals(3, upAll.size)
        assertTrue(upAll.all { it.action == KeyEvent.ACTION_UP })
    }

    @Test
    fun geteventParserConvertsGamepadButtonsAndAnalogAxes() {
        val parser = GeteventGamepadParser()
        parser.registerTriggerMax("/dev/input/event4", 1023)

        val btnDown = parser.parseLine("/dev/input/event4: EV_KEY       BTN_SOUTH            DOWN")
        assertEquals(1, btnDown.size)
        assertEquals(KeyEvent.KEYCODE_BUTTON_A, btnDown.single().keyCode)
        assertEquals(KeyEvent.ACTION_DOWN, btnDown.single().action)

        val btnUp = parser.parseLine("/dev/input/event4: EV_KEY       BTN_SOUTH            UP")
        assertEquals(KeyEvent.ACTION_UP, btnUp.single().action)

        // EV_ABS 左扳机超过 50% (0x0300 = 768 / 1023 > 0.5)
        val ltDown = parser.parseLine("/dev/input/event4: EV_ABS       ABS_Z                00000300")
        assertEquals(1, ltDown.size)
        assertEquals(KeyEvent.KEYCODE_BUTTON_L2, ltDown.single().keyCode)
        assertEquals(KeyEvent.ACTION_DOWN, ltDown.single().action)

        // EV_ABS 左扳机释放
        val ltUp = parser.parseLine("/dev/input/event4: EV_ABS       ABS_Z                00000000")
        assertEquals(KeyEvent.KEYCODE_BUTTON_L2, ltUp.single().keyCode)
        assertEquals(KeyEvent.ACTION_UP, ltUp.single().action)

        // EV_ABS Hat 向上 (-1 = ffffffff)
        val hatUp = parser.parseLine("/dev/input/event4: EV_ABS       ABS_HAT0Y            ffffffff")
        assertEquals(KeyEvent.KEYCODE_DPAD_UP, hatUp.single().keyCode)
        assertEquals(KeyEvent.ACTION_DOWN, hatUp.single().action)
    }

    @Test
    fun resetKeepsDownAndUpPairedWithoutReplayingOldPress() {
        val reset = KeyPressReset()
        val consumed = KeyPressReset.Press("pad", KeyEvent.KEYCODE_BUTTON_X)
        val passed = KeyPressReset.Press("pad", KeyEvent.KEYCODE_BUTTON_Y)
        reset.after(consumed, KeyEvent.ACTION_DOWN, 0, true)
        reset.after(passed, KeyEvent.ACTION_DOWN, 0, false)
        reset.invalidateHeld()
        assertEquals(true, reset.before(consumed, KeyEvent.ACTION_DOWN, 1))
        assertEquals(true, reset.before(consumed, KeyEvent.ACTION_UP, 0))
        assertEquals(false, reset.before(passed, KeyEvent.ACTION_UP, 0))
        assertEquals(null, reset.before(consumed, KeyEvent.ACTION_DOWN, 0))
    }

    @Test
    fun resettingCancelsPendingSingleAndLongGestures() = runBlocking {
        val key = KeyEvent.KEYCODE_BUTTON_X
        val fixture = Fixture(this, listOf(
            rule("single", KeyTriggerType.SHORT_PRESS, key),
            rule("double", KeyTriggerType.DOUBLE_PRESS, key).copy(customDoublePressMs = 150),
            rule("long", KeyTriggerType.LONG_PRESS, key).copy(customLongPressMs = 150)
        ))
        fixture.down(key)
        fixture.up(key)
        fixture.down(key)
        fixture.engine.reset()
        fixture.up(key)
        delay(220)
        assertTrue(fixture.executed.isEmpty())
    }

    @Test
    fun globalFilterModesAndSystemHomeMatrix() = runBlocking {
        val gameA = "com.beatgames.beatsaber"
        val gameB = "com.vrchat.oculus.quest"
        val homePkgs = listOf(
            "com.oculus.vrshell",
            "com.oculus.shellenv",
            "com.oculus.systemux",
            "com.oculus.home",
            "com.meta.systemui",
            "com.android.systemui",
            "com.oculus.panelapp.library"
        )
        for (hp in homePkgs) {
            assertTrue("Expected system home: $hp", KeyMapperEngine.isSystemHomePackage(hp))
        }
        assertFalse(KeyMapperEngine.isSystemHomePackage(gameA))
        assertFalse(KeyMapperEngine.isSystemHomePackage(""))

        val interceptRule = rule("intercept_x", KeyTriggerType.SHORT_PRESS, KeyEvent.KEYCODE_BUTTON_X)
            .copy(keyBehavior = KeyBehaviorMode.INTERCEPT_ALWAYS)

        // 1. ALL 模式：普通游戏放行；系统主界面受 allowTriggerOnSystemHome 控制
        run {
            val cfgAllowHome = KeyMapperConfig(
                masterEnabled = true,
                appFilterMode = GlobalAppFilterMode.ALL,
                allowTriggerOnSystemHome = true,
                rules = listOf(interceptRule)
            )
            assertTrue(KeyMapperEngine.shouldAllowTriggerInForeground(cfgAllowHome, gameA).allowed)
            assertTrue(KeyMapperEngine.shouldAllowTriggerInForeground(cfgAllowHome, "com.oculus.vrshell").allowed)

            val cfgBlockHome = cfgAllowHome.copy(allowTriggerOnSystemHome = false)
            assertTrue(KeyMapperEngine.shouldAllowTriggerInForeground(cfgBlockHome, gameA).allowed)
            val homeDecision = KeyMapperEngine.shouldAllowTriggerInForeground(cfgBlockHome, "com.oculus.vrshell")
            assertFalse(homeDecision.allowed)
            assertEquals("已跳过：系统主界面触发已关闭", homeDecision.skipReason)
        }

        // 2. BLACKLIST 模式：黑名单内游戏跳过且透传原键，其余游戏放行；主界面由 allowTriggerOnSystemHome 决定
        run {
            val cfg = KeyMapperConfig(
                masterEnabled = true,
                appFilterMode = GlobalAppFilterMode.BLACKLIST,
                globalExcludedPackages = listOf(gameA),
                allowTriggerOnSystemHome = true,
                rules = listOf(interceptRule)
            )
            val logs = mutableListOf<String>()
            val executed = mutableListOf<String>()
            var currentPkg = gameA
            val engine = KeyMapperEngine(
                scope = this,
                configProvider = { cfg },
                envProvider = { dev, _ -> KeyEnvironmentSnapshot(foregroundPackage = currentPkg, deviceId = dev) },
                dryRunStateProvider = { Triple(false, false, null) },
                onExecuteRule = { r, _, _, _, _ -> executed += r.name },
                onReplayOriginalKey = {},
                onLogEvent = { _, detail, _, _, _ -> logs += detail }
            )

            // 命中黑名单：返回 false（透传原键）且不执行规则
            assertFalse(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN, 0, "pad"))
            assertFalse(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP, 0, "pad"))
            assertTrue(executed.isEmpty())
            assertTrue(logs.any { it.contains("黑名单") })

            // 未在黑名单的游戏：正常拦截并触发
            currentPkg = gameB
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN, 0, "pad"))
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP, 0, "pad"))
            assertEquals(listOf("intercept_x"), executed)

            // 系统主界面：allowTriggerOnSystemHome = true 时放行
            currentPkg = "com.oculus.vrshell"
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN, 0, "pad"))
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP, 0, "pad"))
            assertEquals(listOf("intercept_x", "intercept_x"), executed)
        }

        // 3. WHITELIST 模式：仅白名单游戏放行，其他游戏跳过并透传；allowTriggerOnSystemHome=true 时主界面仍可触发，false 时不触发
        run {
            var allowHome = true
            val executed = mutableListOf<String>()
            val logs = mutableListOf<String>()
            var currentPkg = gameB
            val engine = KeyMapperEngine(
                scope = this,
                configProvider = {
                    KeyMapperConfig(
                        masterEnabled = true,
                        appFilterMode = GlobalAppFilterMode.WHITELIST,
                        globalIncludedPackages = listOf(gameA),
                        allowTriggerOnSystemHome = allowHome,
                        rules = listOf(interceptRule)
                    )
                },
                envProvider = { dev, _ -> KeyEnvironmentSnapshot(foregroundPackage = currentPkg, deviceId = dev) },
                dryRunStateProvider = { Triple(false, false, null) },
                onExecuteRule = { r, _, _, _, _ -> executed += r.name },
                onReplayOriginalKey = {},
                onLogEvent = { _, detail, _, _, _ -> logs += detail }
            )

            // 不在白名单：透传原键且不执行
            assertFalse(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN, 0, "pad"))
            assertFalse(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP, 0, "pad"))
            assertTrue(executed.isEmpty())
            assertTrue(logs.any { it.contains("白名单") })

            // 在白名单内：正常触发
            currentPkg = gameA
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN, 0, "pad"))
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP, 0, "pad"))
            assertEquals(listOf("intercept_x"), executed)

            // 系统主界面 + allowTriggerOnSystemHome = true：即便白名单未包含 vrshell 也允许触发
            currentPkg = "com.oculus.vrshell"
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN, 0, "pad"))
            assertTrue(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP, 0, "pad"))
            assertEquals(listOf("intercept_x", "intercept_x"), executed)

            // 系统主界面 + allowTriggerOnSystemHome = false：禁止触发并透传
            allowHome = false
            assertFalse(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_DOWN, 0, "pad"))
            assertFalse(engine.onKeyEvent(KeyEvent.KEYCODE_BUTTON_X, KeyEvent.ACTION_UP, 0, "pad"))
            assertEquals(2, executed.size)
            assertTrue(logs.any { it.contains("系统主界面触发已关闭") })
        }
    }

    @Test
    fun singleRuleScopeRespectsIncludeSystemHome() {
        val onlyGameWithHome = RuleConditions(
            scopeMode = KeyScopeMode.ONLY_APPS,
            scopePackages = listOf("com.beatgames.beatsaber"),
            includeSystemHome = true
        )
        assertTrue(KeyMapperEngine.matchesConditions(onlyGameWithHome, KeyEnvironmentSnapshot(foregroundPackage = "com.oculus.vrshell")))
        assertTrue(KeyMapperEngine.matchesConditions(onlyGameWithHome, KeyEnvironmentSnapshot(foregroundPackage = "com.beatgames.beatsaber")))
        assertFalse(KeyMapperEngine.matchesConditions(onlyGameWithHome, KeyEnvironmentSnapshot(foregroundPackage = "com.other.app")))

        val onlyGameNoHome = onlyGameWithHome.copy(includeSystemHome = false)
        assertFalse(KeyMapperEngine.matchesConditions(onlyGameNoHome, KeyEnvironmentSnapshot(foregroundPackage = "com.oculus.vrshell")))
        assertTrue(KeyMapperEngine.matchesConditions(onlyGameNoHome, KeyEnvironmentSnapshot(foregroundPackage = "com.beatgames.beatsaber")))
    }

    @Test
    fun omniFeatureRegistryExposesControlCenterAndSearchMatches() {
        assertTrue(OmniFeatureRegistry.findById("open_control_center") != null)
        assertTrue(OmniFeatureRegistry.findById("toggle_screen_record") != null)
        assertTrue(OmniFeatureRegistry.search("控制中心").any { it.id == "open_control_center" })
        val spec = KeyActionSpec(actionType = KeyActionType.OMNI_FEATURE, textOrUrl = "open_control_center")
        assertEquals("打开控制中心", spec.summary())
    }

    @Test
    fun appActionDiscoveryParsesDumpsysShortcutsAndDeepLinks() {
        val shortcutDump = """
            ShortcutInfo {id=sc_search, flags=0x1 [Dyn], packageName=com.example.demo, shortLabel=搜索视频, intent=Intent { act=android.intent.action.VIEW dat=demo://search }}
            ShortcutInfo {id=sc_profile, flags=0x2 [Man], packageName=com.example.demo, shortLabel=个人主页, intent=Intent { cmp=com.example.demo/.ProfileActivity }}
        """.trimIndent()
        val parsed = AppActionDiscovery.parseDumpsysShortcuts(shortcutDump, "com.example.demo", "Demo")
        assertEquals(2, parsed.size)
        assertEquals("搜索视频", parsed[0].title)
        assertEquals(KeyActionType.ACTIVITY_INTENT, parsed[0].spec.actionType)
        assertEquals("demo://search", parsed[0].spec.textOrUrl)
        assertEquals("个人主页", parsed[1].title)
        assertEquals(KeyActionType.LAUNCH_ACTIVITY, parsed[1].spec.actionType)
        assertEquals("com.example.demo.ProfileActivity", parsed[1].spec.textOrUrl)

        val pkgDump = """
            Schemes:
              demo:
                Scheme: "demo"
                Authority: "watch": -1
              https:
                Scheme: "https"
                Authority: "example.com": -1
            Non-Data Actions:
        """.trimIndent()
        val links = AppActionDiscovery.parseSchemesFromDumpsysPackage(pkgDump, "com.example.demo")
        assertEquals(listOf("demo://watch"), links)
    }

    private class Fixture(scope: CoroutineScope, rules: List<KeyMappingRule>, observeOnly: Boolean = false) {
        val executed = mutableListOf<String>()
        val traces = mutableListOf<DryRunTrace>()
        val engine = KeyMapperEngine(
            scope = scope,
            configProvider = { KeyMapperConfig(masterEnabled = true, rules = rules) },
            envProvider = { device, _ -> KeyEnvironmentSnapshot(deviceId = device) },
            dryRunStateProvider = { Triple(observeOnly, false, null) },
            onExecuteRule = { rule, _, _, _, _ -> executed += rule.name },
            onReplayOriginalKey = { error("Unexpected replay of a passthrough key") },
            onDryRunTrace = { traces += it }
        )

        fun down(code: Int) = engine.onKeyEvent(code, KeyEvent.ACTION_DOWN, 0, "controller")
        fun up(code: Int) = engine.onKeyEvent(code, KeyEvent.ACTION_UP, 0, "controller")
    }

    private fun rule(name: String, trigger: KeyTriggerType, vararg codes: Int) = KeyMappingRule(
        name = name,
        triggerType = trigger,
        triggerKeyCodes = codes.toList(),
        keyBehavior = KeyBehaviorMode.KEEP_ORIGINAL
    )
}
