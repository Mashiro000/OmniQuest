package com.omniquest.app.phonecast

import android.app.Activity
import android.os.Bundle
import com.omniquest.app.OmniContainer

/** Invoke the same handlers as the external Horizon toolbar, which UI Automator cannot enumerate. */
class PhoneLinkTestActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val phone = OmniContainer.get(this).phoneCast
        if (phone.runtime.value.connected) {
            when (intent.getStringExtra("action")) {
                "foreground" -> phone.openForeground(applicationContext)
                "import" -> phone.runtime.value.remoteApps
                    .firstOrNull { it.packageName == intent.getStringExtra("pkg") }
                    ?.let { startImport(this, it.packageName) }
            }
        }
        finish()
    }
}
