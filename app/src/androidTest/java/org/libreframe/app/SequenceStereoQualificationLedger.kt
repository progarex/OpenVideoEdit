package org.libreframe.app

import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Rewrites one bounded per-case receipt during execution; survives loss of the logcat ring buffer. */
internal class SequenceStereoQualificationLedger(
    runId: String, caseIndex: Int, caseName: String, channels: Int, provenance: JSONObject,
) {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val root = File(context.filesDir, "sequence-stereo-qualification-ledgers")
    val file = File(root, "$runId-case-$caseIndex.json")
    val data = JSONObject().put("ledgerVersion", 1).put("runId", runId).put("caseIndex", caseIndex)
        .put("case", caseName).put("channels", channels).put("status", "running")
        .put("sdkInt", Build.VERSION.SDK_INT).put("buildFingerprint", Build.FINGERPRINT)
        .put("supportedAbis", JSONArray(Build.SUPPORTED_ABIS.toList()))
        .put("provenance", provenance).put("startedElapsedMs", SystemClock.elapsedRealtime())
        .put("declaredDurationUs", 1_700_000).put("declaredVideoFrames", 51)
        .put("videoPtsToleranceUs", 1).put("commonAvToleranceUs", 50_000)
        .put("liveReceiptIntervalMs", 1_000).put("liveReceiptCap", 121)

    init {
        check(root.isDirectory || root.mkdirs())
        write()
        Log.i("CortoStereoStability", "CASE_DECLARED index=$caseIndex channels=$channels ledger=${file.name}")
    }

    fun job(record: ExportJobRecord?) {
        if (record == null) return
        data.put("jobId", record.id).put("jobState", record.state.name).put("jobMessage", record.message)
            .put("workspaceRetained", record.workspace != null).put("ownedDestinationFlags", record.ownedDestinationFlags)
            .put("engineWorkspacePinned", SequenceRenderSession.isPinned(record.id))
            .put("engineOwnerPoisoned", SequenceRenderSession.isPoisoned())
        SequenceExportDiagnostics.forJob(record.id)?.let {
            data.put("lastNativeState", it.snapshot()).put("firstFailureState", it.failureSnapshot() ?: JSONObject.NULL)
        }
    }

    fun write() {
        data.put("updatedElapsedMs", SystemClock.elapsedRealtime())
        val text = data.toString(2)
        check(text.toByteArray(Charsets.UTF_8).size <= 64 * 1024) { "Stereo qualification receipt exceeded its declared 64 KiB cap." }
        AtomicTextFile(file).write(text)
    }

    fun finish(error: Throwable?) {
        data.put("status", if (error == null) "passed" else "failed")
        error?.let { data.put("failure", ExportFailureDiagnostics.describe(it)) }
        write()
        Log.i("CortoStereoStability", "CASE_RESULT ledger=${file.name} status=${data.getString("status")}")
    }

    companion object {
        fun provenance(): JSONObject {
            val instrumentation = InstrumentationRegistry.getInstrumentation()
            return JSONObject()
                .put("applicationApkSha256", MusicAcceptanceLedger.hash(File(instrumentation.targetContext.applicationInfo.sourceDir)))
                .put("testApkSha256", MusicAcceptanceLedger.hash(File(instrumentation.context.applicationInfo.sourceDir)))
        }
    }
}
