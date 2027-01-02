# OmniQuest Release R8 / ProGuard Rules

# Keep all JNI native methods and their classes
-keepclasseswithmembernames,includedescriptorclasses class * {
    native <methods>;
}

# Keep Shizuku / Rish / AppOpsNext privileged IPC, AIDL, and shell entrypoints
-keep class rikka.shizuku.** { *; }
-keep class rikka.rish.** { *; }
-keep class rikka.hidden.compat.PackageManagerApis { *; }
-keep class rikka.hidden.compat.ActivityManagerApis { *; }
-keep class rikka.hidden.compat.UserManagerApis { *; }
-keep class rikka.hidden.compat.DeviceIdleControllerApis { *; }
-keep class rikka.hidden.compat.PermissionManagerApis { *; }
-keep class rikka.hidden.compat.Services { *; }
-keep class rikka.buildcompat.** { *; }
-keep class rikka.refine.** { *; }
-keep class moe.shizuku.** { *; }
-keep class dev.izumi.appopsnext.** { *; }
-keep class android.content.IIntentSender** { *; }
-keep class android.content.IIntentReceiver** { *; }

# Keep Sherpa-ONNX (offline voice ASR) & Quest UI / Rime JNI bridges
-keep class com.k2fsa.sherpa.onnx.** { *; }
-keep class dev.questui.ime.** { *; }
-keep class dev.questui.asr.** { *; }
-keep class dev.questui.voice.** { *; }

# Keep Conscrypt & HiddenApiBypass
-keep class org.conscrypt.** { *; }
-keep class org.lsposed.hiddenapibypass.** { *; }

# Keep MetaVRX / Meta Spatial SDK reflection hooks
-keep class metavrx.** { *; }
-keep class com.meta.** { *; }
-keep class com.oculus.** { *; }

# Keep Parcelables and Serializable models
-keepclassmembers class * implements android.os.Parcelable {
    public static final ** CREATOR;
}

# Kotlinx Serialization
-keepattributes *Annotation*, InnerClasses
-dontnote kotlinx.serialization.AnnotationsKt
-keepclassmembers class kotlinx.serialization.json.** {
    *** Companion;
}
-keepclasseswithmembers class kotlinx.serialization.json.** {
    kotlinx.serialization.KSerializer serializer(...);
}
-keep,includedescriptorclasses class com.omniquest.**$$serializer { *; }
-keepclassmembers class com.omniquest.** {
    *** Companion;
}
-keepclasseswithmembers class com.omniquest.** {
    kotlinx.serialization.KSerializer serializer(...);
}

# Room Database
-keep class * extends androidx.room.RoomDatabase
-keep @androidx.room.Entity class * { *; }
-dontwarn androidx.room.paging.**

# Keep custom Application / Activities / Services / Receivers / Providers
-keep public class * extends android.app.Activity
-keep public class * extends android.app.Application
-keep public class * extends android.app.Service
-keep public class * extends android.content.BroadcastReceiver
-keep public class * extends android.content.ContentProvider

# Suppress harmless warnings from hidden APIs, BouncyCastle, and Conscrypt
-dontwarn org.bouncycastle.**
-dontwarn org.conscrypt.**
-dontwarn javax.naming.**
-dontwarn javax.security.**
-dontwarn java.lang.management.**
-dontwarn sun.misc.**
-dontwarn sun.security.**
-dontwarn com.android.org.conscrypt.**
-dontwarn rikka.shizuku.**
-dontwarn moe.shizuku.**
-dontwarn android.os.**
-dontwarn android.content.pm.**
-dontwarn android.content.IContentProvider
-dontwarn android.hardware.display.**
-dontwarn android.permission.IPermissionManager
-dontwarn com.android.internal.**
-dontwarn android.app.**
-dontwarn android.view.**
-dontwarn metavrx.**
-dontwarn javax.el.**
-dontwarn org.ietf.jgss.**

-keep class com.omniquest.app.homescreen.PanelShell { *; }
-keep class com.omniquest.app.phonecast.receive.WfdAdvertise { public static void main(java.lang.String[]); }
-keep class com.omniquest.app.omniguard.daemon.OmniGuardDaemonMain { public static void main(java.lang.String[]); }

# The receiver library uses class-relative Java resources.
-keepnames class io.github.airplayreceiver.protocol.**
