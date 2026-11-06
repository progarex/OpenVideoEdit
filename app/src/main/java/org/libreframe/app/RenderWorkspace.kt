package org.libreframe.app

import android.content.Context
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.ErrnoException
import android.system.OsConstants
import org.json.JSONArray
import org.json.JSONObject
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.FileVisitResult
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.atomic.AtomicBoolean

internal class RenderWorkspace(val jobId: String, sourceIds: List<String>, val version: Int = if (sourceIds.size > 3) 3 else if (sourceIds.size > 2) 2 else 1) {
    val sourceIds: List<String> = Collections.unmodifiableList(sourceIds.toList())

    init {
        requireStableId(jobId)
        require(version in 1..4)
        require(this.sourceIds.size in 1..(when (version) { 1 -> 2; 2 -> 3; 3 -> 6; else -> 7 }) &&
            this.sourceIds.distinct().size == this.sourceIds.size)
        this.sourceIds.forEach(::requireStableId)
    }

    override fun equals(other: Any?): Boolean = other is RenderWorkspace &&
        jobId == other.jobId && sourceIds == other.sourceIds
    override fun hashCode(): Int = 31 * jobId.hashCode() + sourceIds.hashCode()
}

internal object RenderWorkspaceJson {
    fun encode(workspace: RenderWorkspace): String = encodeObject(workspace).toString()
    fun encodeObject(workspace: RenderWorkspace): JSONObject = JSONObject()
        .put("schemaVersion", workspace.version).put("jobId", workspace.jobId).put("sourceIds", JSONArray(workspace.sourceIds))
    fun decode(text: String): RenderWorkspace {
        require(text.toByteArray(Charsets.UTF_8).size <= 1024)
        return decode(JSONObject(text))
    }
    fun decode(json: JSONObject): RenderWorkspace {
        json.requireOnlyKeys("schemaVersion", "jobId", "sourceIds")
        val version = json.longValue("schemaVersion")
        require(version in 1L..4L)
        val sources = json.getJSONArray("sourceIds")
        require(sources.length() in 1..(when (version) { 1L -> 2; 2L -> 3; 3L -> 6; else -> 7 }))
        return RenderWorkspace(json.stringValue("jobId"), (0 until sources.length()).map {
            val id = sources.get(it)
            require(id is String)
            id
        }, version.toInt())
    }
}

internal object SequenceRenderSession {
    private val poisoned = AtomicBoolean()
    private val firstPoison = SequenceFirstPoisonRecorder()
    private val ownedJobs = java.util.concurrent.ConcurrentHashMap.newKeySet<String>()
    internal class Owner(
        val trace: SequenceRenderTrace?, var leases: Int = 0,
        var executingThread: Thread? = null, var executionDepth: Int = 0,
    ) {
        val retainedNativeResources = ArrayList<Any>(5)
    }
    private var active: Owner? = null
    private val executing = ThreadLocal<Owner>()

    internal class Lease internal constructor(private val owner: Owner) : Closeable {
        private var closed = false
        fun <T> withOwner(block: () -> T): T {
            val thread = Thread.currentThread()
            val previous = executing.get()
            synchronized(SequenceRenderSession) {
                check(!closed && active === owner && !poisoned.get()) { "Sequence owner is no longer admitted." }
                check(previous == null || previous === owner)
                check(owner.executingThread == null || owner.executingThread === thread) {
                    "An admitted sequence scope cannot execute concurrently."
                }
                owner.executingThread = thread
                owner.executionDepth++
            }
            executing.set(owner)
            try { return block() } finally {
                if (previous == null) executing.remove() else executing.set(previous)
                synchronized(SequenceRenderSession) {
                    if (--owner.executionDepth == 0) owner.executingThread = null
                }
            }
        }
        override fun close() = synchronized(SequenceRenderSession) {
            if (!closed) {
                closed = true
                if (!poisoned.get()) {
                    check(active === owner && owner.leases > 0)
                    if (--owner.leases == 0) {
                        active = null
                        owner.trace?.released("session")
                    }
                }
            }
        }
    }

    @Synchronized
    fun acquire(trace: SequenceRenderTrace? = null): Lease {
        check(!poisoned.get()) { "An unacknowledged sequence owner still holds resources." }
        val inherited = executing.get()
        val owner = if (inherited != null && inherited === active) {
            check(trace == null || inherited.trace === trace) { "Nested work must retain its admitted resource trace." }
            inherited
        } else {
            check(active == null) { "Only one sequence review, preview or export session may run." }
            Owner(trace).also {
                active = it
                trace?.acquired("session")
            }
        }
        owner.leases++
        return Lease(owner)
    }
    fun currentTrace(): SequenceRenderTrace? = executing.get()?.trace
    @Synchronized
    fun poison(error: Throwable? = null,
        context: SequenceOwnerFailureContext = SequenceOwnerFailureContext(SequenceOwnerPhase.UNSPECIFIED)) {
        poisoned.set(true)
        firstPoison.retain(error, context)?.let { snapshot ->
            android.util.Log.e("CortoNativeOwner", "FIRST_POISON ${snapshot.context.summary()} " +
                "thread=${snapshot.threadName}/${snapshot.threadId} nanoTime=${snapshot.nanoTime}")
            snapshot.cause.lineSequence().forEach { android.util.Log.e("CortoNativeOwner", it.take(1024)) }
            snapshot.failureStack.forEach { android.util.Log.e("CortoNativeOwner", "throwSite $it") }
            snapshot.origin.forEach { android.util.Log.e("CortoNativeOwner", "origin $it") }
        }
    }
    fun firstPoisonSnapshot(): SequenceFirstPoisonSnapshot? = firstPoison.snapshot()
    @Synchronized
    fun retainPoisonedResources(resources: List<Any>) {
        check(poisoned.get()) { "Only an unacknowledged poisoned owner may retain native resources." }
        val owner = checkNotNull(active) { "Native resources have no admitted owner." }
        val additions = resources.filter { resource -> owner.retainedNativeResources.none { it === resource } }
        check(owner.retainedNativeResources.size + additions.size <= 5) { "Unacknowledged preview retention exceeded its five-resource bound." }
        owner.retainedNativeResources.addAll(additions)
    }
    fun isPoisoned(): Boolean = poisoned.get()
    fun pin(jobId: String) { check(ownedJobs.add(jobId)) }
    fun unpin(jobId: String) { if (!poisoned.get()) ownedJobs.remove(jobId) }
    fun isPinned(jobId: String): Boolean = jobId in ownedJobs
}

internal class PreparedRenderSources(
    val directory: File,
    val files: Map<String, File>,
    val originalDescriptors: List<ParcelFileDescriptor>,
    private val trace: SequenceRenderTrace? = null,
) : Closeable {
    private val closed = BooleanArray(originalDescriptors.size)
    @Synchronized
    override fun close() {
        var failure: Throwable? = null
        originalDescriptors.forEachIndexed { index, descriptor ->
            if (closed[index]) return@forEachIndexed
            try {
                descriptor.close()
                closed[index] = true
                trace?.released("originalDescriptor")
            } catch (error: Throwable) {
                SequenceRenderSession.poison(error,
                    SequenceOwnerFailureContext(SequenceOwnerPhase.SOURCE_CLOSE, workspaceId = directory.name))
                if (failure == null) failure = error else failure!!.addSuppressed(error)
            }
        }
        failure?.let { throw it }
    }
}

internal class RenderWorkspaceFiles(
    private val context: Context, private val workspace: RenderWorkspace,
    private val rootName: String = "sequence-render-v1",
    internal val trace: SequenceRenderTrace? = SequenceRenderTrace.forJob(workspace.jobId)
        ?: SequenceRenderSession.currentTrace(),
) {
    init {
        require(rootName in setOf("sequence-render-v1", "sequence-audio-audition-v1"))
        trace?.bind(workspace.jobId)
    }
    val directory: File
        get() = File(File(context.cacheDir.canonicalFile, rootName), workspace.jobId)
    val stage: File get() = File(directory, "encoded.mp4")

    fun prepare(approval: RenderApproval, isCancelled: () -> Boolean): PreparedRenderSources {
        require(approval.confirmed) { "The temporary source copies and render profile require explicit approval." }
        return prepareForPreview(approval.plan, isCancelled)
    }

    internal fun prepareForPreview(plan: SequenceRenderPlan, isCancelled: () -> Boolean): PreparedRenderSources {
        require(workspace.sourceIds == plan.allRenderSources.map { it.sourceId }) { "Workspace source identities differ." }
        require(workspace.version != 4 || (plan.project.hasFourLaneAudio || plan.project.requiresLayeredVideoRender) &&
            plan.allSources.size <= 4 && plan.project.sequence.musicTracks.size <= 2 &&
            plan.sources.size <= (if (plan.project.requiresLayeredVideoRender) 3 else 2)) {
            "Four-media workspace capacity is reserved for the declared four-audio-lane profile."
        }
        if (plan.project.requiresPcmPreparation) require(plan.allRenderSources.sumOf { it.byteCount } <= SequenceAudioClock.AGGREGATE_SOURCE_BYTES) {
            "RENDER_SNAPSHOT_BYTES_CAP: Audio-edited sources exceed the 28 MiB aggregate budget."
        }
        checkExportCancellation(isCancelled)
        val root = requireNotNull(directory.parentFile)
        if (!root.exists() && !root.mkdir()) throw IOException("Cannot create private render root: $root")
        require(root.canonicalFile == root.absoluteFile) { "Private render root is a symbolic link: $root" }
        require(!renderPathExists(directory)) {
            "Workspace already exists; interrupted work must be cleaned, never resumed: $directory"
        }
        if (!directory.mkdir()) throw IOException("Cannot allocate owned workspace: $directory")
        val marker = RenderWorkspaceJson.encode(workspace).toByteArray(Charsets.UTF_8)
        val descriptors = mutableListOf<ParcelFileDescriptor>()
        try {
            FileOutputStream(File(directory, "owner.json")).useSequenceResource(trace, "workspaceFile") { stream ->
                checkGrowth(File(directory, "owner.json"), marker.size.toLong(), 1024)
                stream.write(marker)
                stream.fd.sync()
                trace?.measure(directory)
            }
            val files = linkedMapOf<String, File>()
            plan.allRenderSources.forEach { source ->
                checkExportCancellation(isCancelled)
                val uri = android.net.Uri.parse(source.uri)
                require(uri.scheme in setOf("content", "file")) { "Only authorized local source URIs are accepted." }
                if (source.isGraphic && !MediaAccess(context).hasReadGrant(uri)) {
                    throw SecurityException("PNG_GRANT: Graphic access is missing/revoked; the accepted node was not omitted.")
                }
                val descriptor = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")) {
                    "Cannot read original source: ${source.sourceId}"
                }
                descriptors += descriptor
                trace?.acquired("originalDescriptor")
                val partial = File(directory, "${source.sourceId}.partial")
                val copied = File(directory, "${source.sourceId}.${if (source.isGraphic) "png" else "mp4"}")
                val expectedSize = Os.fstat(descriptor.fileDescriptor).st_size
                require(expectedSize == source.byteCount) { "Original source byte size changed after approval." }
                val digest = MessageDigest.getInstance("SHA-256")
                val buffer = ByteArray(64 * 1024)
                var offset = 0L
                FileOutputStream(partial).useSequenceResource(trace, "workspaceFile") { output ->
                    while (true) {
                        checkExportCancellation(isCancelled)
                        val count = Os.pread(descriptor.fileDescriptor, buffer, 0, buffer.size, offset)
                        if (count == 0) break
                        require(count > 0 && offset + count <= source.byteCount) { "Source grew or exceeded its approved byte cap." }
                        checkGrowth(partial, offset + count, if (source.isGraphic) GraphicLimits.ENCODED_BYTES else SequenceRenderLimits.SOURCE_BYTES)
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)
                        offset += count
                        trace?.measure(directory)
                        trace?.checkpoint(SequenceRenderPhase.SOURCE_COPY)
                    }
                    output.fd.sync()
                }
                require(offset == source.byteCount && renderHex(digest.digest()) == source.sha256) {
                    "Source bytes changed after approval; no destination was accessed."
                }
                require(partial.renameTo(copied)) { "Cannot finalize private source copy: $partial" }
                ParcelFileDescriptor.open(copied, ParcelFileDescriptor.MODE_READ_ONLY)
                    .useSequenceResource(trace, "workspaceFile") { copy ->
                    if (source.isGraphic) {
                        val asset = plan.project.sequence.graphicAssets.single { it.id == source.sourceId }
                        verifiedGraphicRaster(copy.fileDescriptor, asset, plan.graphicProofs.single { it.assetId == asset.id }, isCancelled).close()
                    } else {
                        val projectSource = plan.project.sources.single { it.id == source.sourceId }
                        val expected = plan.allSources.single { it.sourceId == source.sourceId }
                        val actual = if (expected is SequenceMusicSourceSnapshot) SequenceMusicSourceProbe.inspect(
                            copy.fileDescriptor, projectSource, source.byteCount, source.sha256, isCancelled)
                        else SequenceSourceProbe.inspect(copy.fileDescriptor, projectSource, source.byteCount, source.sha256, isCancelled)
                        require(actual == expected) { "Copied source metadata differs from approved source proof." }
                    }
                }

                files[source.sourceId] = copied
            }
            trace?.measure(directory)
            return PreparedRenderSources(directory, Collections.unmodifiableMap(files), descriptors.toList(), trace)
        } catch (error: Throwable) {
            descriptors.forEach {
                try {
                    it.close()
                    trace?.released("originalDescriptor")
                } catch (close: Throwable) {
                    SequenceRenderSession.poison()
                    error.addSuppressed(close)
                }
            }
            throw error
        }
    }

    @Synchronized
    fun checkGrowth(file: File, newSize: Long, cap: Long) {
        require(file.parentFile == directory && file.canonicalFile == file.absoluteFile) { "Unexpected workspace output: $file" }
        if (newSize !in 0..cap) throw IOException("Owned file byte cap exceeded: $file ($newSize > $cap)")
        val entries = directory.listFiles() ?: throw IOException("Cannot inspect owned workspace: $directory")
        var total = 0L
        entries.forEach {
            if (!it.isFile || it.canonicalFile != it.absoluteFile) throw IOException("Unexpected workspace entry: $it")
            total += if (it == file) newSize else it.length()
        }
        if (entries.none { it == file }) total += newSize
        if (total > SequenceRenderLimits.WORKSPACE_BYTES) {
            throw IOException("64 MiB workspace byte cap exceeded: $directory")
        }
    }

    fun cleanup() {
        trace?.checkpoint(SequenceRenderPhase.CLEANUP)
        val path = directory.toPath()
        if (SequenceRenderSession.isPinned(workspace.jobId)) {
            throw IOException("Live or unacknowledged engine still owns workspace: $path")
        }
        val root = requireNotNull(directory.parentFile)
        if (root.exists() && root.canonicalFile != root.absoluteFile) {
            throw IOException("Refusing cleanup through a symbolic-link root: $root; owned path $path")
        }
        try {
            if (renderPathExists(directory)) {
                Files.walkFileTree(path, object : SimpleFileVisitor<Path>() {
                    override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                        Files.delete(file)
                        return FileVisitResult.CONTINUE
                    }
                    override fun postVisitDirectory(dir: Path, error: IOException?): FileVisitResult {
                        if (error != null) throw error
                        Files.delete(dir)
                        return FileVisitResult.CONTINUE
                    }
                })
            }
            if (renderPathExists(directory)) {
                throw IOException("Owned workspace still exists: $path")
            }
            trace?.measure(directory)
        } catch (error: Exception) {
            try { trace?.measure(directory) } catch (measure: Throwable) { error.addSuppressed(measure) }
            throw IOException("Workspace cleanup could not be verified; owned files may remain at $path: ${error.message}", error)
        }
    }
}

internal fun renderWorkspace(jobId: String, project: EditProject): RenderWorkspace = RenderWorkspace(
    jobId, project.renderSourceIds.toList(),
    if (project.hasFourLaneAudio || project.requiresLayeredVideoRender) 4 else if (project.hasGraphics) 3 else if (project.sources.size > 2) 2 else 1,
)

internal fun renderPathExists(file: File): Boolean = try {
    Os.lstat(file.path)
    true
} catch (error: ErrnoException) {
    if (error.errno == OsConstants.ENOENT) false else throw IOException("Cannot verify owned path absence: $file", error)
}
