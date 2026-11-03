package org.libreframe.app

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest

internal object StorageExhaustionQualification {
    fun run(context: Context): String {
        val root = File(context.filesDir, "n5-storage-volume")
        val initial = Os.statvfs(root.path)
        val capacity = initial.f_blocks * initial.f_frsize
        check(capacity == 4L * 1024 * 1024 &&
            Os.stat(root.path).st_dev != Os.stat(context.filesDir.path).st_dev) {
            "Refusing to fill anything except the host-mounted, isolated 4 MiB test filesystem."
        }
        check(requireNotNull(root.list()).isEmpty()) { "Qualification volume must be empty." }
        var serviceStarts = 0
        val isolated = object : ContextWrapper(context) {
            override fun getFilesDir(): File = root
            override fun startForegroundService(service: Intent): ComponentName? {
                serviceStarts++
                error("A full journal must prevent service launch.")
            }
        }
        val source = MediaFixtures.grant("long.mp4")
        fun sourceHash(): String = context.contentResolver.openInputStream(source)!!.use { stream ->
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(8192)
            while (true) {
                val count = stream.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        }
        val hash = sourceHash()
        val project = EditProject.create("Storage qualification", source.toString(), "long.mp4", 2_000_000)
        val store = ProjectStore(isolated)
        val jobs = ExportJobs(isolated)
        val filler = File(root, "filler.bin")
        val output = File(root, "output.mp4")
        try {
            store.list()
            store.save(project)
            val acknowledged = store.original("${project.id}.json")
            val plan = ExportPlanner(context).plan(project)
            check(output.createNewFile())
            val filled = failure {
                filler.outputStream().use { stream ->
                    val bytes = ByteArray(8192)
                    repeat((capacity / bytes.size + 1).toInt()) { stream.write(bytes) }
                }
            }
            check(isNoSpace(filled)) { "Filling failed for a reason other than ENOSPC: $filled" }
            val full = Os.statvfs(root.path)
            check(full.f_bavail == 0L)
            val saveError = failure { store.commitFixture(project.withTrim(100_000, 900_000)) }
            check(isNoSpace(saveError)) { "Draft failure was not ENOSPC: $saveError" }
            check(store.get(project.id) == project &&
                acknowledged.contentEquals(store.original("${project.id}.json"))) {
                "The last acknowledged draft changed after storage exhaustion."
            }
            val approval = ExportApproval(project, plan.effectiveStartUs, plan.effectiveEndUs, plan.sourceFingerprint, true)
            val jobError = failure { jobs.submit(approval, Uri.parse("content://fixture/storage-destination")) }
            check(isNoSpace(jobError)) { "Job failure was not ENOSPC: $jobError" }
            check(serviceStarts == 0 && !jobs.isBusy && jobs.record.value == null)
            check(ExportJobStore(isolated).load() == ExportJobSnapshot())
            val exportError = failure { TrimExporter(context).export(project, Uri.fromFile(output), { false }, plan) }
            check(!output.exists()) { "Failed export left an unreported partial destination." }
            check(sourceHash() == hash) { "Storage exhaustion modified source bytes." }
            check(filler.delete())
            store.commitFixture(project.withTrim(100_000, 900_000))
            check(store.get(project.id)?.trimStartUs == 100_000L)
            return JSONObject().put("api", Build.VERSION.SDK_INT).put("fingerprint", Build.FINGERPRINT)
                .put("filesystemCapacityBytes", capacity).put("availableBlocksAtFailure", full.f_bavail)
                .put("fillingErrno", "ENOSPC").put("draftErrno", "ENOSPC").put("jobErrno", "ENOSPC")
                .put("lastAcknowledgedDraftUnchanged", true).put("serviceStarts", serviceStarts)
                .put("exportError", exportError.toString()).put("partialOutputRemoved", true)
                .put("sourceSha256", hash).put("saveAfterSpaceReclaimed", true).toString()
        } finally {
            for (file in listOf(filler, output) +
                listOf("", ".new", ".bak").map { File(root, "export-job.json$it") } +
                listOf("", ".new", ".bak").map { File(root, "projects/${project.id}.json$it") }) {
                check(!file.exists() || file.delete()) { "Cannot remove owned qualification file: $file" }
            }
            val projects = File(root, "projects")
            check(!projects.exists() || projects.delete())
        }
    }

    private fun failure(action: () -> Unit): Exception {
        try {
            action()
        } catch (error: Exception) {
            check(!error.message.isNullOrBlank()) { "Storage failure was not explicit." }
            return error
        }
        error("Operation unexpectedly succeeded with no available storage.")
    }

    private fun isNoSpace(error: Throwable): Boolean =
        generateSequence(error) { it.cause }.take(16).any { it is ErrnoException && it.errno == OsConstants.ENOSPC }
}
