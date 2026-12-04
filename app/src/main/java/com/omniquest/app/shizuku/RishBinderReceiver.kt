package com.omniquest.app.shizuku

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.IBinder
import android.os.Parcel
import rikka.shizuku.Shizuku

/** Binder handoff only. The ADB-shell server authorizes the Rish process by its real UID. */
class RishBinderReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != "rikka.shizuku.intent.action.REQUEST_BINDER" ||
            intent.`package` != context.packageName
        ) return
        val callback = intent.getBundleExtra("data")?.getBinder("binder") ?: return
        val reply = Parcel.obtain()
        try {
            reply.writeStrongBinder(Shizuku.getBinder()?.takeIf { it.pingBinder() })
            reply.writeString(context.applicationInfo.sourceDir)
            runCatching { callback.transact(1, reply, null, IBinder.FLAG_ONEWAY) }
        } finally {
            reply.recycle()
        }
    }
}
