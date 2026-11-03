package org.libreframe.app

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.SystemClock
import android.provider.DocumentsContract
import android.util.Base64
import android.widget.EditText
import android.widget.TextView
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.runner.AndroidJUnitRunner
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Separate host-driven runner: the host must kill the live process between prepare and verify. */
class RecoveryQualificationRunner : AndroidJUnitRunner() {
    private val stateFile get() = AtomicTextFile(File(targetContext.filesDir, "n5-recovery.json"))
    private val files = listOf("editor-session.json", "export-job.json")
    private val flags = MediaFixtures.flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

    override fun onStart() {
        val arguments = androidx.test.platform.app.InstrumentationRegistry.getArguments()
        if (!arguments.containsKey("phase")) {
            super.onStart()
            return
        }
        val result = Bundle()
        try {
            when (arguments.getString("phase")) {
                "prepare" -> prepare(arguments.getString("cycle")!!.toInt())
                "verify" -> verify()
                "cleanup" -> cleanup()
                "storage" -> result.putString("storageReport", StorageExhaustionQualification.run(targetContext))
                else -> error("Specify prepare, verify, cleanup or storage.")
            }
            val storageReport = result.getString("storageReport")
            result.putString("stream", (storageReport?.let { "STORAGE_JSON $it\n" } ?: "") + "N5_QUALIFICATION_OK\n")
            finish(Activity.RESULT_OK, result)
        } catch (error: Exception) {
            result.putString("stream", error.stackTraceToString())
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun prepare(cycle: Int) {
        check(stateFile.read() == null) { "A prior qualification needs cleanup first." }
        check(!ExportJobs.get(targetContext).isBusy) { "Do not interrupt an existing export." }
        val state = JSONObject().put("cycle", cycle).put("pid", Process.myPid()).put("ready", false)
        files.forEach { name ->
            val bytes = AtomicTextFile(File(targetContext.filesDir, name)).readBytes()
            state.put(name, bytes?.let { Base64.encodeToString(it, Base64.NO_WRAP) } ?: JSONObject.NULL)
        }
        state.put("grants", org.json.JSONArray(targetContext.contentResolver.persistedUriPermissions.map { it.uri.toString() }))
        stateFile.write(state.toString())
        val source = MediaFixtures.grant("long.mp4")
        val media = ProjectMedia(ProjectStore(targetContext), MediaAccess(targetContext))
        val project = media.import(media.select(source, MediaFixtures.flags)).withTrim(100_000, 900_000)
        state.put("projectId", project.id).put("sourceHash", hash(source))
        stateFile.write(state.toString())
        ProjectStore(targetContext).commitFixture(project)
        EditorJournal(targetContext).save(EditorSession(projectId = project.id))
        val destination = DocumentsContract.buildDocumentUri(
            ServiceExportProvider.AUTHORITY, "held-${UUID.randomUUID()}.mp4",
        )
        state.put("destination", destination.toString())
        stateFile.write(state.toString())
        context.startActivity(
            Intent().setClassName("org.libreframe.app.test", "org.libreframe.app.FixtureGrantActivity")
                .setData(destination).putExtra("write", true).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        await {
            targetContext.checkUriPermission(destination, Process.myPid(), Process.myUid(),
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION) == PackageManager.PERMISSION_GRANTED
        }
        provider("fixture-create", destination)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            val start = 200 + cycle
            scenario.onActivity { screen ->
                screen.findViewById<EditText>(R.id.trim_start).setText(start.toString())
                check(screen.findViewById<TextView>(R.id.draft_status).text.toString() == "Saved on this device.")
            }
            val saved = requireNotNull(ProjectStore(targetContext).get(project.id))
            check(saved.trimStartUs == start * 1_000L)
            val plan = ExportPlanner(targetContext).plan(saved)
            val approval = ExportApproval(
                saved, plan.effectiveStartUs, plan.effectiveEndUs, plan.sourceFingerprint, true,
                projectRevision = requireNotNull(ProjectStore(targetContext).readEditState(saved.id)).revision,
            )
            scenario.onActivity { screen ->
                val owner = ViewModelProvider(screen)[EditorViewModel::class.java]
                owner.updateSession(owner.session.copy(exportApproval = approval))
                owner.startExport(saved, destination, flags)
            }
            await { provider("fixture-opening", destination).getBoolean("opening") }
            check(ExportJobStore(targetContext).load().record?.state == ExportJobState.RUNNING)
            scenario.onActivity { screen ->
                screen.findViewById<EditText>(R.id.trim_end).setText("")
                check(screen.findViewById<TextView>(R.id.draft_status).text.startsWith("Not saved:"))
            }
            check(ProjectStore(targetContext).get(project.id) == saved)
            state.put("ready", true)
            stateFile.write(state.toString())
            Thread.sleep(120_000)
            error("Host did not kill the prepared process within two minutes.")
        }
    }

    private fun verify() {
        val state = JSONObject(requireNotNull(stateFile.read()))
        check(state.getBoolean("ready"))
        check(state.getInt("pid") != Process.myPid()) { "Verification must use a fresh process." }
        val project = requireNotNull(ProjectStore(targetContext).get(state.getString("projectId")))
        check(project.trimStartUs == (200 + state.getInt("cycle")) * 1_000L)
        check(project.trimEndUs == 900_000L)
        check(hash(Uri.parse(project.sourceUri)) == state.getString("sourceHash"))
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            scenario.onActivity { screen ->
                check(screen.findViewById<EditText>(R.id.trim_start).text.toString() == (200 + state.getInt("cycle")).toString())
                val owner = ViewModelProvider(screen)[EditorViewModel::class.java]
                val job = requireNotNull(owner.exportJobs.record.value)
                check(job.state == ExportJobState.INTERRUPTED)
                check(job.destination == state.getString("destination"))
                check(job.message.contains(job.destination) && job.message.contains("new destination"))
                check(!owner.exportJobs.isBusy)
            }
        }
        val snapshot = ExportJobStore(targetContext).load()
        check(snapshot.record?.state == ExportJobState.INTERRUPTED)
        check(state.getString("destination") in snapshot.usedDestinations)
        cleanup()
    }

    private fun cleanup() {
        val state = stateFile.read()?.let(::JSONObject) ?: return
        if (state.has("destination")) provider("fixture-cleanup", Uri.parse(state.getString("destination")))
        val jobs = ExportJobs.get(targetContext)
        if (jobs.isBusy) {
            jobs.cancel()
            await { !jobs.isBusy }
        }
        if (state.has("projectId")) ProjectStore(targetContext).delete(state.getString("projectId"))
        val priorGrants = state.getJSONArray("grants").let { list -> (0 until list.length()).map { list.getString(it) }.toSet() }
        targetContext.contentResolver.persistedUriPermissions.filter { it.uri.toString() !in priorGrants }.forEach {
            var permissions = 0
            if (it.isReadPermission) permissions = permissions or Intent.FLAG_GRANT_READ_URI_PERMISSION
            if (it.isWritePermission) permissions = permissions or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            targetContext.contentResolver.releasePersistableUriPermission(it.uri, permissions)
        }
        files.forEach { name ->
            val file = File(targetContext.filesDir, name)
            if (state.isNull(name)) check(!file.exists() || file.delete())
            else AtomicTextFile(file).writeBytes(Base64.decode(state.getString(name), Base64.NO_WRAP))
        }
        jobs.restore()
        check(stateFile.file.delete())
    }

    private fun provider(method: String, uri: Uri): Bundle = requireNotNull(
        run {
            val latch = CountDownLatch(1)
            var result: Bundle? = null
            var error: String? = null
            var code = Activity.RESULT_CANCELED
            val request = Intent(ServiceExportAdminReceiver.ACTION)
                .setComponent(ComponentName(
                    "org.libreframe.app.test",
                    "org.libreframe.app.ServiceExportAdminReceiver",
                ))
                .putExtra(ServiceExportAdminReceiver.EXTRA_METHOD, method)
                .putExtra(
                    ServiceExportAdminReceiver.EXTRA_DOCUMENT_ID,
                    DocumentsContract.getDocumentId(uri),
                )
            this.context.sendOrderedBroadcast(
                request, null,
                object : BroadcastReceiver() {
                    override fun onReceive(context: android.content.Context, intent: Intent) {
                        code = resultCode
                        val response = getResultExtras(false)
                        result = response?.getBundle(ServiceExportAdminReceiver.EXTRA_RESULT)
                        error = response?.getString(ServiceExportAdminReceiver.EXTRA_ERROR)
                        latch.countDown()
                    }
                },
                null, Activity.RESULT_CANCELED, null, null,
            )
            check(latch.await(10, TimeUnit.SECONDS)) { "Fixture admin bridge timed out." }
            check(code == Activity.RESULT_OK) { "Fixture admin bridge failed: $error" }
            result
        },
    )

    private fun hash(uri: Uri): String = targetContext.contentResolver.openInputStream(uri)!!.use { input ->
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(4096)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
        digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
    }

    private fun await(condition: () -> Boolean) {
        val deadline = SystemClock.elapsedRealtime() + 30_000
        while (!condition()) {
            check(SystemClock.elapsedRealtime() < deadline) { "Qualification condition timed out." }
            Thread.sleep(25)
        }
    }
}
