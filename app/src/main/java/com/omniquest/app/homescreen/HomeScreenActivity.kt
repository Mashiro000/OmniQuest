package com.omniquest.app.homescreen

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.view.MotionEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import com.omniquest.app.nav.QuestNavState
import com.omniquest.core.model.SpatialAppContract as Spatial
import com.omniquest.app.phonecast.PhoneCastController
import dev.questui.QuestTheme
import dev.questui.configureQuestGlass
import metavrx.layout.compose.SpatialScene

private val DefaultHomeTint = Color(0xFF24201D)

internal enum class HomeLanguage {
    EN, ZH;
    operator fun invoke(en: String, zh: String): String = if (this == ZH) zh else en
}

@Composable
internal fun rememberHomeLanguage(): HomeLanguage {
    val systemLanguage = LocalConfiguration.current.locales[0].language
    return if (systemLanguage == "zh") HomeLanguage.ZH else HomeLanguage.EN
}

internal data class HomeAppearance(
    val tint: Color,
    val windowOpacity: Int = 50,
    val floatingOpacity: Int = 95,
) {
    val windowColor: Color get() = tint.copy(alpha = windowOpacity / 100f)
    val floatingColor: Color get() = tint.copy(alpha = floatingOpacity / 100f)
}

@Composable
internal fun rememberHomeAppearance(): HomeAppearance {
    val ambientTint = QuestNavState.ambientColor
    val tint by animateColorAsState(ambientTint ?: DefaultHomeTint, label = "HomeAmbientTint")
    return HomeAppearance(tint = tint)
}

internal fun Modifier.homeSettingsWindow(appearance: HomeAppearance): Modifier =
    fillMaxSize().background(appearance.windowColor).systemBarsPadding()

open class HomeScreenWindow : ComponentActivity() {
    internal var onIconHoverEvent: ((MotionEvent) -> Unit)? = null
    private val requestedTab = mutableStateOf<String?>(null)
    private val requestedTabNonce = mutableIntStateOf(0)

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_HOVER_ENTER, MotionEvent.ACTION_HOVER_MOVE, MotionEvent.ACTION_HOVER_EXIT ->
                onIconHoverEvent?.invoke(event)
        }
        return super.dispatchGenericMotionEvent(event)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyTabExtra(intent)
    }

    private fun applyTabExtra(intent: Intent?) {
        val tab = intent?.getStringExtra(PhoneCastController.EXTRA_INITIAL_HOME_TAB) ?: return
        requestedTab.value = tab
        requestedTabNonce.intValue++
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        applyTabExtra(intent)
        HomeAppCatalog.start(this)
        configureQuestGlass(blurRadiusPx = 0)
        setContent {
            val container = androidx.compose.runtime.remember { com.omniquest.app.OmniContainer.get(this) }
            val appSettings by container.settingsRepository.settingsFlow.collectAsState(
                initial = com.omniquest.core.model.AppSettingsState()
            )
            com.omniquest.app.rememberSyncedAmbientColor(appSettings)
            val language = rememberHomeLanguage()
            val appearance = rememberHomeAppearance()
            QuestTheme {
                SpatialScene {
                    HomeScreenContent(
                        l = language,
                        appearance = appearance,
                        requestedTab = requestedTab.value,
                        requestedTabNonce = requestedTabNonce.intValue
                    )
                }
            }
        }
    }

    companion object {
        internal const val TOOLS_TAB = "tools"

        internal fun openTools(context: Context) {
            context.startActivity(Intent(context, HomeScreenWindow::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(PhoneCastController.EXTRA_INITIAL_HOME_TAB, TOOLS_TAB))
        }
    }
}

class EmbeddedHomeScreenWindow : HomeScreenWindow() {
    internal fun openSpatialApp(kind: String, packageName: String, activity: String = "", label: String = "") {
        val callback = intent.getParcelableExtra(Spatial.CALLBACK, PendingIntent::class.java)
            ?.takeIf { it.creatorPackage == "com.mashiro.omniquest.omnispace" }
            ?: throw android.content.ActivityNotFoundException("MR 应用入口不可用")
        try {
            callback.send(this, 0, Intent().apply {
                putExtra(Spatial.KIND, kind)
                putExtra(Spatial.PACKAGE, packageName)
                putExtra(Spatial.ACTIVITY, activity)
                putExtra(Spatial.LABEL, label)
            })
        } catch (error: PendingIntent.CanceledException) {
            throw android.content.ActivityNotFoundException(error.message)
        }
    }
}
