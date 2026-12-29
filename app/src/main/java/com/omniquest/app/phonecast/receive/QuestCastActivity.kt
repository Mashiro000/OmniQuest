package com.omniquest.app.phonecast.receive

import android.content.Intent
import android.os.Bundle
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.omniquest.app.homescreen.HomeAccessory
import com.omniquest.app.homescreen.HomeToolbarHeight
import dev.questui.QuestOrnamentToolbar
import dev.questui.QuestSelectionItem
import dev.questui.QuestTheme
import metavrx.layout.compose.SpatialScene
import metavrx.layout.window.compose.layout.OffsetStep
import metavrx.layout.window.compose.layout.WindowAnchor
import metavrx.layout.window.compose.layout.WindowEdge
import metavrx.layout.window.compose.layout.WindowModifier
import metavrx.layout.window.compose.layout.anchor
import metavrx.layout.window.compose.layout.offset
import metavrx.layout.window.compose.layout.size

import android.view.WindowManager
import androidx.media3.common.util.UnstableApi
import com.omniquest.app.ui.VisionGlassActionButton
import kotlinx.coroutines.delay

@UnstableApi
open class QuestCastActivity : ComponentActivity() {
    private lateinit var session: MirrorSession

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val handoff = intent.getStringExtra("session")
        session = when {
            handoff != null -> MirrorSession.current?.takeIf { it.id==handoff }
                ?: return finishAndRemoveTask()
            this is CastWaiting -> MirrorSession.start(application, intent.getStringExtra("mode") ?: AIR)
            else -> return finishAndRemoveTask()
        }
        session.owner=this
        if (session.awake) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setContent {
            QuestTheme {
                SpatialScene { ReceiverWindow(session) }
            }
        }
    }

    override fun onDestroy() {
        if (::session.isInitialized && session.owner===this) {
            session.owner=null
            if (!isChangingConfigurations) session.close()
        }
        super.onDestroy()
    }

    private fun openPanel(type: Class<out QuestCastActivity>, stream: MirrorSession) {
        if (stream.owner!==this || isFinishing) return
        val next=Intent(this,type).putExtra("session",stream.id)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK)
        // Release our old system panel before requesting a new one. The receiver
        // survives independently; do not consume two slots in Horizon's workspace.
        stream.replacePanel(next)
    }

    @Composable
    private fun ReceiverWindow(stream: MirrorSession) = with(stream) {
        val target=MirrorShape.from(picture.width,picture.height)
        LaunchedEffect(target) {
            val type=when(target) {
                null -> CastWaiting::class.java
                MirrorShape.Phone -> CastPhone::class.java
                MirrorShape.Tall -> CastTall::class.java
                MirrorShape.Long -> CastLong::class.java
                MirrorShape.Tablet -> CastTablet::class.java
                MirrorShape.Book -> CastBook::class.java
                MirrorShape.Square -> CastSquare::class.java
                MirrorShape.Landscape -> CastLandscape::class.java
                MirrorShape.Wide -> CastWide::class.java
                MirrorShape.Cinema -> CastCinema::class.java
                MirrorShape.Monitor -> CastMonitor::class.java
                MirrorShape.Laptop -> CastLaptop::class.java
                MirrorShape.Classic -> CastClassic::class.java
                MirrorShape.WidePhone -> CastWidePhone::class.java
                MirrorShape.Slim -> CastSlim::class.java
            }
            if (type != this@QuestCastActivity.javaClass) {
                delay(if (target==null) 700 else 150)
                openPanel(type,stream)
            }
        }
        if (this@QuestCastActivity is CastWaiting) {
            Column(Modifier.fillMaxSize().background(Color(0xff101522)).padding(18.dp),
                horizontalAlignment=Alignment.CenterHorizontally,
                verticalArrangement=Arrangement.spacedBy(8.dp,Alignment.CenterVertically)) {
                Icon(Icons.Rounded.Cast,null,Modifier.size(30.dp),tint=Color(0xff89caff))
                Text(if (air) name else "Miracast",color=Color.White,fontSize=21.sp,fontWeight=FontWeight.SemiBold,maxLines=1)
                Text(if (air) "同一 Wi-Fi · 控制中心 → 屏幕镜像"
                    else "安卓无线投屏或 Windows + K",color=Color.LightGray,fontSize=14.sp)
                Text(info,color=Color(0xff93cbff),maxLines=2,fontSize=14.sp)
                if (stopped) VisionGlassActionButton("重新接收") {
                    startActivity(Intent(this@QuestCastActivity,CastWaiting::class.java)
                        .putExtra("mode",protocol).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
                }
            }
            return@with
        }
        var more by remember { mutableStateOf(false) }
        LaunchedEffect(volume,muted) { updateVolume() }
        Box(Modifier.fillMaxSize().background(Color.Black),contentAlignment=Alignment.Center) {
            val frame=if (target==null) Modifier.fillMaxSize() else Modifier.aspectRatio(picture.width.toFloat()/picture.height)
            AndroidView(modifier=frame, factory={ ctx ->
                SurfaceView(ctx).apply {
                    holder.addCallback(object: SurfaceHolder.Callback {
                        override fun surfaceCreated(h: SurfaceHolder) = stream.attach(h.surface)
                        override fun surfaceChanged(h: SurfaceHolder,f:Int,w:Int,t:Int) = Unit
                        override fun surfaceDestroyed(h: SurfaceHolder) = stream.detach(h.surface)
                    })
                }
            })
            if (more) Column(Modifier.align(Alignment.BottomCenter).padding(16.dp)
                .background(Color(0xf2222630),RoundedCornerShape(22.dp)).padding(16.dp),
                verticalArrangement=Arrangement.spacedBy(10.dp)) {
                val fps by produceState<Int?>(null,stream,picture) {
                    var previous = outputFrames()
                    var start = android.os.SystemClock.elapsedRealtime()
                    while (true) {
                        delay(1000)
                        val end = android.os.SystemClock.elapsedRealtime()
                        val count = outputFrames()
                        val elapsed = (end-start).coerceAtLeast(1)
                        value = if (count >= previous) (((count-previous)*1000 + elapsed/2)/elapsed).toInt() else null
                        start=end
                        previous=count
                    }
                }
                Text("$protocol · ${picture.width} × ${picture.height}",color=Color.White)
                Text("目标 $targetFps 帧/秒 · 输出 ${fps ?: "…"} 帧/秒",color=Color.LightGray)
                Row(horizontalArrangement=Arrangement.spacedBy(8.dp),verticalAlignment=Alignment.CenterVertically) {
                    VisionGlassActionButton("−") { volume=(volume-.1f).coerceAtLeast(0f); muted=false }
                    Text("音量 ${if (muted) 0 else (volume*100).toInt()}%",color=Color.White)
                    VisionGlassActionButton("＋") { volume=(volume+.1f).coerceAtMost(1f); muted=false }
                }
                VisionGlassActionButton("断开并重新接收") {
                    startActivity(Intent(this@QuestCastActivity,CastWaiting::class.java)
                        .putExtra("mode",protocol).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_MULTIPLE_TASK))
                }
            }
            val placement = WindowModifier.size(212.dp,HomeToolbarHeight+32.dp)
                .anchor(WindowAnchor(parent=WindowEdge.Bottom,child=WindowEdge.Center))
                .offset(x=0.dp,y= -28.dp-HomeToolbarHeight/2,z=OffsetStep.Near)
            HomeAccessory(key="quest-receiver",placement=placement,modifier=Modifier.align(Alignment.BottomCenter)) {
                QuestOrnamentToolbar(modifier=Modifier.width(180.dp).shadow(12.dp,CircleShape),
                    color=Color(0xF024201D),horizontalPadding=12.dp) {
                    val actions = listOf<Triple<ImageVector,String,()->Unit>>(
                        Triple(if(muted) Icons.AutoMirrored.Rounded.VolumeOff else Icons.AutoMirrored.Rounded.VolumeUp,
                            if(muted) "取消静音" else "静音") { muted=!muted },
                        Triple(Icons.Rounded.CastConnected,"断开并关闭") { finishAndRemoveTask() },
                        Triple(Icons.Rounded.MoreHoriz,"更多") { more=!more })
                    actions.forEachIndexed { i,(icon,label,action) ->
                        QuestSelectionItem(selected=when(i){0->muted;2->more;else->false},
                            label=label,onClick=action,modifier=Modifier.width(52.dp).height(48.dp)) {
                            Icon(icon,label,Modifier.size(22.dp),tint=Color.White)
                        }
                    }
                }
            }
        }
    }
}

@UnstableApi class CastWaiting : QuestCastActivity()
@UnstableApi class CastPhone : QuestCastActivity()
@UnstableApi class CastTall : QuestCastActivity()
@UnstableApi class CastLong : QuestCastActivity()
@UnstableApi class CastTablet : QuestCastActivity()
@UnstableApi class CastBook : QuestCastActivity()
@UnstableApi class CastSquare : QuestCastActivity()
@UnstableApi class CastLandscape : QuestCastActivity()
@UnstableApi class CastWide : QuestCastActivity()
@UnstableApi class CastCinema : QuestCastActivity()
@UnstableApi class CastMonitor : QuestCastActivity()
@UnstableApi class CastLaptop : QuestCastActivity()
@UnstableApi class CastClassic : QuestCastActivity()
@UnstableApi class CastWidePhone : QuestCastActivity()
@UnstableApi class CastSlim : QuestCastActivity()
