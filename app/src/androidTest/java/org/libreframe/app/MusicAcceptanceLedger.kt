package org.libreframe.app

import android.os.Build
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID

internal object MusicAcceptanceLedger {
    fun write(case: String, data: JSONObject): File {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val root = File(context.filesDir, "music-qualification-ledgers")
        check(root.isDirectory || root.mkdirs())
        val file = File(root, "api-${Build.VERSION.SDK_INT}-$case-${UUID.randomUUID()}.json")
        data.put("ledgerVersion", 1).put("case", case).put("sdkInt", Build.VERSION.SDK_INT)
            .put("buildFingerprint", Build.FINGERPRINT)
            .put("applicationApkSha256", hash(File(context.applicationInfo.sourceDir)))
            .put("testApkSha256", hash(File(InstrumentationRegistry.getInstrumentation().context.applicationInfo.sourceDir)))
        AtomicTextFile(file).write(data.toString(2))
        Log.i("CortoMusicAcceptance", "F35_LEDGER path=${file.absolutePath} data=$data")
        return file
    }

    fun hash(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val block = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(block)
                if (count < 0) break
                digest.update(block, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it.toInt() and 255) }
    }
}
