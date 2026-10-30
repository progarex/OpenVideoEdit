package org.libreframe.app

import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import androidx.test.platform.app.InstrumentationRegistry
import androidx.core.content.ContextCompat
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

internal object MediaFixtures {
    val flags = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION

    fun grant(name: String): Uri {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val uri = Uri.parse("content://org.libreframe.app.test.media/$name")
        val token = UUID.randomUUID().toString()
        val completed = AtomicBoolean(false)
        val receiver = object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                if (intent.getStringExtra("completionToken") == token) completed.set(true)
            }
        }
        ContextCompat.registerReceiver(context, receiver, IntentFilter("org.libreframe.app.test.GRANT_COMPLETE"),
            ContextCompat.RECEIVER_EXPORTED)
        try {
            instrumentation.context.startActivity(
                Intent().setClassName("org.libreframe.app.test", "org.libreframe.app.FixtureGrantActivity")
                    .setData(uri).putExtra("completionToken", token).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            )
            val deadline = SystemClock.elapsedRealtime() + 10_000
            while (!completed.get()) {
                check(SystemClock.elapsedRealtime() < deadline) { "Fixture activity did not finish granting permission." }
                Thread.sleep(100)
            }
        } finally {
            context.unregisterReceiver(receiver)
        }
        check(context.checkUriPermission(uri, Process.myPid(), Process.myUid(), Intent.FLAG_GRANT_READ_URI_PERMISSION) ==
            PackageManager.PERMISSION_GRANTED) { "Fixture grant completed without read permission." }
        return uri
    }
}
