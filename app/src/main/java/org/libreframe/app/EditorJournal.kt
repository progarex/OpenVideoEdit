package org.libreframe.app

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.util.UUID

internal enum class Picker { IMPORT, EXPORT, RECOVERY, RELINK, MUSIC, GRAPHIC, APPEND_VIDEO, SUBTITLE_IMPORT, SUBTITLE_EXPORT, VIDEO_OVERLAY }
internal enum class ExportState { RUNNING, COMPLETE, FAILED, CANCELLED, INTERRUPTED }
internal enum class MusicPickerPurpose { ADD, REPLACE, RELINK }
internal enum class GraphicPickerPurpose { ADD, REPLACE }

internal data class VideoAppendPickerContext(
    val projectId: String,
    val expectedRevision: Long,
    val requestId: String,
    val operationId: String,
    val sourceId: String,
    val clipId: String,
    val selectedClipId: String?,
) {
    init {
        listOf(projectId, requestId, operationId, sourceId, clipId).forEach(::requireEditorIdentity)
        selectedClipId?.let(::requireEditorIdentity)
        require(expectedRevision >= 0 && sourceId != clipId && clipId != selectedClipId)
    }
}

internal data class PendingVideoAppendSelection(
    val context: VideoAppendPickerContext,
    val uri: String,
    val offeredFlags: Int,
    val hadReadGrant: Boolean,
    val source: ProjectSource? = null,
) {
    init {
        require(uri.startsWith("content://")) { "Pending append requires a document-provider video URI." }
        require(offeredFlags and android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION != 0 &&
            offeredFlags and android.content.Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
            "Pending video lacks the offered persistent read-access flags."
        }
        require(source == null || source.id == context.sourceId && source.uri == uri) {
            "Pending video metadata belongs to another request or URI."
        }
    }
}

internal data class GraphicPickerContext(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val nodeId: String,
    val assetId: String,
    val purpose: GraphicPickerPurpose,
    val selectedClipId: String,
    val defaultStartUs: Long,
    val defaultEndUs: Long,
) {
    init {
        listOf(projectId, operationId, nodeId, assetId, selectedClipId).forEach(::requireEditorIdentity)
        require(expectedRevision >= 0 && nodeId != assetId) { "Invalid graphic request identity or revision." }
        require(defaultStartUs >= 0 && defaultEndUs > defaultStartUs) { "Invalid graphic request interval." }
    }
}

internal data class GraphicImportMetadata(
    val uri: String,
    val displayName: String,
    val width: Int,
    val height: Int,
    val encodedBytes: Long,
    val sha256: String,
) {
    init {
        require(uri.isNotBlank() && displayName.isNotBlank()) { "Graphic source identity is missing." }
        require(width in 1..1024 && height in 1..1024 && encodedBytes in 1..4L * 1024 * 1024) {
            "Graphic exceeds the supported PNG limits."
        }
        require(sha256.matches(Regex("[a-f0-9]{64}"))) { "Invalid graphic source fingerprint." }
    }

    fun confirmedAsset(id: String) = GraphicAsset(id, uri, displayName, width, height, encodedBytes, sha256, true)
}

internal data class PendingGraphicSelection(
    val context: GraphicPickerContext,
    val uri: String,
    val offeredFlags: Int,
    val hadReadGrant: Boolean,
    val source: GraphicImportMetadata? = null,
    val rightsConfirmed: Boolean = false,
) {
    init {
        require(uri.isNotBlank() && (source == null || source.uri == uri)) { "Graphic metadata belongs to another URI." }
    }
}

internal data class PendingGraphicEdit(
    val projectId: String,
    val expectedRevision: Long,
    val operationId: String,
    val selectedGraphicId: String?,
    val change: GraphicChange,
) {
    init {
        listOf(projectId, operationId).forEach(::requireEditorIdentity)
        selectedGraphicId?.let(::requireEditorIdentity)
        require(expectedRevision >= 0) { "Invalid graphic proposal revision." }
        require(selectedGraphicId == null || change.overlays.any { it.id == selectedGraphicId }) {
            "The selected graphic is not in this proposal."
        }
    }
}

internal data class MusicPickerContext(
    val projectId: String,
    val expectedRevision: Long,
    val requestId: String,
    val purpose: MusicPickerPurpose,
    val existingMusicId: String? = null,
    val slot: Int = 0,
) {
    init {
        requireEditorIdentity(projectId)
        requireEditorIdentity(requestId)
        require(expectedRevision >= 0) { "Invalid music-picker revision." }
        require(slot in 0..1) { "Music picker slot must be 0 or 1." }
        existingMusicId?.let(::requireEditorIdentity)
        require((purpose == MusicPickerPurpose.ADD) == (existingMusicId == null)) {
            "Music replacement or relink requires its existing track identity."
        }
    }
}

internal data class PendingMusicSelection(
    val context: MusicPickerContext,
    val sourceId: String,
    val trackId: String,
    val uri: String,
    val offeredFlags: Int,
    val hadReadGrant: Boolean,
    val source: SourceMedia? = null,
) {
    init {
        requireEditorIdentity(sourceId)
        requireEditorIdentity(trackId)
        require(sourceId != trackId && uri.isNotBlank()) { "Invalid pending music identity or URI." }
        require(context.existingMusicId == null || context.existingMusicId == trackId) {
            "Pending music belongs to a different track."
        }
        require(source == null || source.uri == uri) { "Pending music metadata belongs to a different URI." }
    }
}

private fun requireEditorIdentity(value: String) {
    require(UUID.fromString(value).toString() == value) { "Editor identities must be canonical UUIDs." }
}

internal data class PendingSegmentSplit(
    val projectId: String,
    val expectedRevision: Long,
    val selectedClipId: String,
    val operationId: String,
    val rightClipId: String,
    val rawProjectTimeUs: String,
) {
    init {
        listOf(projectId, selectedClipId, operationId, rightClipId).forEach(::requireEditorIdentity)
        require(expectedRevision >= 0) { "Invalid pending split revision." }
        require(selectedClipId != rightClipId) { "A split must allocate a distinct right segment identity." }
        require(rawProjectTimeUs.length <= 128) { "Pending split input exceeds the recovery limit." }
    }
}

internal data class PendingSegmentSpeed(
    val projectId: String,
    val expectedRevision: Long,
    val selectedClipId: String,
    val operationId: String,
    val speed: ClipSpeed,
) {
    init {
        listOf(projectId, selectedClipId, operationId).forEach(::requireEditorIdentity)
        require(expectedRevision >= 0) { "Invalid pending speed revision." }
    }
}

internal data class ExportRecord(
    val projectId: String,
    val destination: String,
    val state: ExportState,
    val message: String,
)

internal data class EditorSession(
    val projectId: String? = null,
    val picker: Picker? = null,
    val pendingProjectId: String? = null,
    val recoveryFile: String? = null,
    val export: ExportRecord? = null,
    val relink: PendingRelink? = null,
    val exportApproval: ExportApproval? = null,
    val renderApproval: RenderApproval? = null,
    val musicPicker: MusicPickerContext? = null,
    val pendingMusic: PendingMusicSelection? = null,
    val pendingSegmentSplit: PendingSegmentSplit? = null,
    val pendingSegmentSpeed: PendingSegmentSpeed? = null,
    val graphicPicker: GraphicPickerContext? = null,
    val pendingGraphicSelection: PendingGraphicSelection? = null,
    val pendingGraphicEdit: PendingGraphicEdit? = null,
    val videoAppendPicker: VideoAppendPickerContext? = null,
    val pendingVideoAppend: PendingVideoAppendSelection? = null,
    val subtitlePicker: SubtitlePickerContext? = null,
    val pendingSubtitleImport: PendingSubtitleImport? = null,
    val subtitleApproval: SubtitleApproval? = null,
    val subtitleExportRequestId: String? = null,
    val videoOverlayPicker: VideoOverlayPickerContext? = null,
    val pendingVideoOverlaySelection: PendingVideoOverlaySelection? = null,
    val pendingVideoOverlayEdit: PendingVideoOverlayEdit? = null,
) {
    val hasVideoOverlayWork: Boolean get() = videoOverlayPicker != null ||
        pendingVideoOverlaySelection != null || pendingVideoOverlayEdit != null
    val hasGraphicWork: Boolean get() = graphicPicker != null || pendingGraphicSelection != null || pendingGraphicEdit != null
    val hasVideoAppendWork: Boolean get() = videoAppendPicker != null || pendingVideoAppend != null
    val hasSubtitleWork: Boolean get() = subtitlePicker != null || pendingSubtitleImport != null
    init {
        require((picker == Picker.VIDEO_OVERLAY) == (videoOverlayPicker != null)) { "PiP picker context is missing or orphaned." }
        require(videoOverlayPicker == null || pendingProjectId == videoOverlayPicker.projectId)
        require(videoOverlayPicker == null || pendingVideoOverlaySelection == null && pendingVideoOverlayEdit == null)
        require(!hasVideoOverlayWork || (relink == null && musicPicker == null && pendingMusic == null &&
            pendingSegmentSplit == null && pendingSegmentSpeed == null && !hasGraphicWork && !hasVideoAppendWork &&
            !hasSubtitleWork && exportApproval == null && renderApproval == null && subtitleApproval == null &&
            (picker == null || picker == Picker.VIDEO_OVERLAY))) { "Finish the pending PiP work before another edit or export." }
        listOfNotNull(videoOverlayPicker?.projectId, pendingVideoOverlaySelection?.context?.projectId,
            pendingVideoOverlayEdit?.projectId).forEach { require(it == projectId) { "PiP work belongs to another project." } }
        val overlaySelection = pendingVideoOverlaySelection
        val overlayEdit = pendingVideoOverlayEdit
        require(overlaySelection == null || overlayEdit == null ||
            overlaySelection.context.expectedRevision == overlayEdit.expectedRevision &&
            overlaySelection.context.operationId == overlayEdit.operationId &&
            overlaySelection.context.nodeId == overlayEdit.change.overlay?.id &&
            overlaySelection.context.sourceId == overlayEdit.change.overlay?.sourceId &&
            overlaySelection.source == overlayEdit.change.source) { "PiP selection and proposal identities differ." }
        require(listOfNotNull(exportApproval, renderApproval, subtitleApproval).size <= 1) {
            "Only one immutable export approval may be pending."
        }
        require((picker == Picker.SUBTITLE_IMPORT) == (subtitlePicker != null))
        require(subtitlePicker == null || pendingSubtitleImport == null && pendingProjectId == subtitlePicker.projectId)
        require(!hasSubtitleWork || (relink == null && musicPicker == null && pendingMusic == null &&
            pendingSegmentSplit == null && pendingSegmentSpeed == null && !hasGraphicWork && !hasVideoAppendWork &&
            exportApproval == null && renderApproval == null && subtitleApproval == null &&
            (picker == null || picker == Picker.SUBTITLE_IMPORT))) { "Finish the pending subtitle import first." }
        listOfNotNull(subtitlePicker?.projectId, pendingSubtitleImport?.context?.projectId).forEach {
            require(it == projectId) { "Subtitle import belongs to another project." }
        }
        require(subtitleApproval == null || (!hasGraphicWork && !hasVideoAppendWork && relink == null &&
            pendingMusic == null && musicPicker == null && pendingSegmentSplit == null && pendingSegmentSpeed == null &&
            (picker == null || picker == Picker.SUBTITLE_EXPORT) && projectId == subtitleApproval.project.id)) {
            "Finish the separate subtitle export review first."
        }
        require(picker != Picker.SUBTITLE_EXPORT || subtitleApproval?.confirmed == true &&
            pendingProjectId == subtitleApproval.project.id) { "Subtitle destination requires one confirmed approval." }
        require((picker == Picker.SUBTITLE_EXPORT) == (subtitleExportRequestId != null))
        subtitleExportRequestId?.let(::requireEditorIdentity)
        require((picker == Picker.APPEND_VIDEO) == (videoAppendPicker != null)) { "Append video picker context is missing or orphaned." }
        require(videoAppendPicker == null || pendingProjectId == videoAppendPicker.projectId)
        require(!hasVideoAppendWork || (relink == null && musicPicker == null && pendingMusic == null &&
            pendingSegmentSplit == null && pendingSegmentSpeed == null && !hasGraphicWork &&
            exportApproval == null && renderApproval == null &&
            (picker == null || picker == Picker.APPEND_VIDEO))) { "Finish the pending video append before another operation." }
        require(videoAppendPicker == null || pendingVideoAppend == null) { "A video picker cannot overlap a retained append proposal." }
        listOfNotNull(videoAppendPicker?.projectId, pendingVideoAppend?.context?.projectId).forEach {
            require(it == projectId) { "Video append belongs to another editor project." }
        }
        require(exportApproval == null || renderApproval == null) { "Only one export review may be pending." }
        require((picker == Picker.MUSIC) == (musicPicker != null)) { "Music picker context is missing or orphaned." }
        require(musicPicker == null || pendingProjectId == musicPicker.projectId) {
            "Music picker belongs to a different pending project."
        }
        require(musicPicker == null || relink == null) { "Finish video relinking before selecting music." }
        require(pendingMusic == null || (picker == null && musicPicker == null && relink == null)) {
            "Finish the pending music selection before another document operation."
        }
        require((musicPicker == null && pendingMusic == null) || (exportApproval == null && renderApproval == null)) {
            "Music selection and export review cannot be pending together."
        }
        require(pendingSegmentSplit == null || (picker == null && relink == null &&
            musicPicker == null && pendingMusic == null && exportApproval == null && renderApproval == null)) {
            "Finish the pending segment split before another document or export operation."
        }
        require(pendingSegmentSplit == null || projectId == pendingSegmentSplit.projectId) {
            "Pending split belongs to a different editor project."
        }
        require(pendingSegmentSpeed == null || (picker == null && relink == null &&
            musicPicker == null && pendingMusic == null && pendingSegmentSplit == null &&
            exportApproval == null && renderApproval == null)) {
            "Finish the pending segment speed change before another edit, document or export operation."
        }
        require(pendingSegmentSpeed == null || projectId == pendingSegmentSpeed.projectId) {
            "Pending speed change belongs to a different editor project."
        }
        require((picker == Picker.GRAPHIC) == (graphicPicker != null)) { "Graphic picker context is missing or orphaned." }
        require(graphicPicker == null || pendingProjectId == graphicPicker.projectId) {
            "Graphic picker belongs to another pending project."
        }
        require(!hasGraphicWork || (relink == null && musicPicker == null && pendingMusic == null &&
            pendingSegmentSplit == null && pendingSegmentSpeed == null && exportApproval == null && renderApproval == null &&
            (picker == null || picker == Picker.GRAPHIC))) { "Finish the pending graphic work before another edit or export." }
        require(graphicPicker == null || pendingGraphicSelection == null && pendingGraphicEdit == null) {
            "A graphic picker cannot overlap a retained graphic proposal."
        }
        listOfNotNull(graphicPicker?.projectId, pendingGraphicSelection?.context?.projectId, pendingGraphicEdit?.projectId)
            .forEach { require(it == projectId) { "Graphic work belongs to another editor project." } }
        val selected = pendingGraphicSelection
        val edit = pendingGraphicEdit
        require(selected == null || edit == null || (selected.context.expectedRevision == edit.expectedRevision &&
            selected.context.operationId == edit.operationId)) { "Graphic selection and proposal identities differ." }
    }
}

internal data class PendingRelink(val projectId: String, val source: SourceMedia)

internal class EditorJournal(context: Context) {
    private val file = AtomicTextFile(File(context.filesDir, "editor-session.json"))

    fun load(): EditorSession {
        val text = file.read() ?: return EditorSession()
        return decode(JSONObject(text))
    }

    private fun decode(json: JSONObject): EditorSession {
        json.requireOnlyKeys("schemaVersion", "projectId", "picker", "pendingProjectId", "recoveryFile",
            "export", "relink", "exportApproval", "renderApproval", "musicPicker", "pendingMusic", "pendingSegmentSplit",
            "pendingSegmentSpeed", "graphicPicker", "pendingGraphicSelection", "pendingGraphicEdit",
            "videoAppendPicker", "pendingVideoAppend", "subtitlePicker", "pendingSubtitleImport", "subtitleApproval",
            "subtitleExportRequestId", "videoOverlayPicker", "pendingVideoOverlaySelection", "pendingVideoOverlayEdit")
        val version = json.longValue("schemaVersion")
        require(version in 1..12) { "Unsupported editor session schema. Projects are unchanged." }
        for (key in listOf("videoOverlayPicker", "pendingVideoOverlaySelection", "pendingVideoOverlayEdit")) {
            require(version < 11 || json.has(key)) { "Editor session is missing PiP recovery state." }
            require(version >= 11 || !json.has(key) || json.isNull(key)) { "Legacy editor session contains unsupported PiP state." }
        }
        require(version >= 11 || json.nullableString("picker") != Picker.VIDEO_OVERLAY.name) {
            "Legacy editor session contains a PiP picker."
        }
        require(json.has("export")) { "Editor session is missing export recovery state." }
        val export = if (json.isNull("export")) null else json.getJSONObject("export").let {
            it.requireOnlyKeys("projectId", "destination", "state", "message")
            ExportRecord(
                it.stringValue("projectId"), it.stringValue("destination"),
                ExportState.valueOf(it.stringValue("state")), it.stringValue("message"),
            )
        }
        val picker = json.nullableString("picker")?.let(Picker::valueOf)
        require(version == 1L || json.has("relink")) { "Editor session is missing replacement state." }
        require(version != 1L || !json.has("relink") || json.isNull("relink")) {
            "Legacy editor session contains unsupported replacement state."
        }
        val relink = if (version == 1L || json.isNull("relink")) null else json.getJSONObject("relink").let {
            it.requireOnlyKeys("projectId", "uri", "displayName", "durationUs", "sizeBytes")
            PendingRelink(
                it.stringValue("projectId"),
                SourceMedia(
                    it.stringValue("uri"), it.stringValue("displayName"), it.longValue("durationUs"),
                    if (it.isNull("sizeBytes")) null else it.longValue("sizeBytes"),
                ),
            )
        }
        require(version < 3 || json.has("exportApproval")) { "Editor session is missing export approval state." }
        require(version >= 3 || !json.has("exportApproval") || json.isNull("exportApproval")) {
            "Legacy editor session contains unsupported export approval state."
        }
        val approval = if (version < 3 || json.isNull("exportApproval")) null else {
            ExportApprovalJson.decode(json.getJSONObject("exportApproval"))
        }
        require(version < 4 || json.has("renderApproval")) { "Editor session is missing render approval state." }
        require(version >= 4 || !json.has("renderApproval") || json.isNull("renderApproval")) {
            "Legacy editor session contains unsupported render approval state."
        }
        val renderApproval = if (version < 4 || json.isNull("renderApproval")) null else {
            RenderApprovalJson.decode(json.getJSONObject("renderApproval"))
        }
        for (key in listOf("musicPicker", "pendingMusic")) {
            require(version < 5 || json.has(key)) { "Editor session is missing music recovery state." }
            require(version >= 5 || !json.has(key) || json.isNull(key)) {
                "Legacy editor session contains unsupported music state."
            }
        }
        val musicPicker = if (version < 5 || json.isNull("musicPicker")) null
            else decodeMusicPicker(json.getJSONObject("musicPicker"), version)
        val pendingMusic = if (version < 5 || json.isNull("pendingMusic")) null else {
            val music = json.getJSONObject("pendingMusic")
            music.requireOnlyKeys("context", "sourceId", "trackId", "uri", "offeredFlags", "hadReadGrant", "source")
            require(music.has("source")) { "Pending music is missing its metadata-check state." }
            val hadReadGrant = music.get("hadReadGrant")
            require(hadReadGrant is Boolean) { "Invalid pending music grant ownership." }
            val flags = music.longValue("offeredFlags")
            require(flags in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "Invalid offered music grant flags." }
            val source = if (music.isNull("source")) null else music.getJSONObject("source").let {
                it.requireOnlyKeys("uri", "displayName", "durationUs", "sizeBytes")
                SourceMedia(
                    it.stringValue("uri"), it.stringValue("displayName"), it.longValue("durationUs"),
                    if (it.isNull("sizeBytes")) null else it.longValue("sizeBytes"),
                )
            }
            PendingMusicSelection(
                decodeMusicPicker(music.getJSONObject("context"), version), music.stringValue("sourceId"),
                music.stringValue("trackId"), music.stringValue("uri"), flags.toInt(), hadReadGrant, source,
            )
        }
        require(version < 6 || json.has("pendingSegmentSplit")) { "Editor session is missing segment-split recovery state." }
        require(version >= 6 || !json.has("pendingSegmentSplit") || json.isNull("pendingSegmentSplit")) {
            "Legacy editor session contains unsupported segment-split state."
        }
        val pendingSplit = if (version < 6 || json.isNull("pendingSegmentSplit")) null else {
            val split = json.getJSONObject("pendingSegmentSplit")
            split.requireOnlyKeys("projectId", "expectedRevision", "selectedClipId", "operationId", "rightClipId", "rawProjectTimeUs")
            val raw = split.get("rawProjectTimeUs")
            require(raw is String) { "Invalid raw split input." }
            PendingSegmentSplit(
                split.stringValue("projectId"), split.longValue("expectedRevision"),
                split.stringValue("selectedClipId"), split.stringValue("operationId"),
                split.stringValue("rightClipId"), raw,
            )
        }
        require(version < 7 || json.has("pendingSegmentSpeed")) { "Editor session is missing segment-speed recovery state." }
        require(version >= 7 || !json.has("pendingSegmentSpeed") || json.isNull("pendingSegmentSpeed")) {
            "Legacy editor session contains unsupported segment-speed state."
        }
        val pendingSpeed = if (version < 7 || json.isNull("pendingSegmentSpeed")) null else {
            val speed = json.getJSONObject("pendingSegmentSpeed")
            speed.requireOnlyKeys("projectId", "expectedRevision", "selectedClipId", "operationId", "speed")
            PendingSegmentSpeed(
                speed.stringValue("projectId"), speed.longValue("expectedRevision"),
                speed.stringValue("selectedClipId"), speed.stringValue("operationId"),
                ClipSpeed.valueOf(speed.stringValue("speed")),
            )
        }
        for (key in listOf("graphicPicker", "pendingGraphicSelection", "pendingGraphicEdit")) {
            require(version < 8 || json.has(key)) { "Editor session is missing graphic recovery state." }
            require(version >= 8 || !json.has(key) || json.isNull(key)) { "Legacy session contains unsupported graphic state." }
        }
        val graphicPicker = if (version < 8 || json.isNull("graphicPicker")) null
            else decodeGraphicPicker(json.getJSONObject("graphicPicker"))
        val graphicSelection = if (version < 8 || json.isNull("pendingGraphicSelection")) null else {
            val item = json.getJSONObject("pendingGraphicSelection")
            item.requireOnlyKeys("context", "uri", "offeredFlags", "hadReadGrant", "source", "rightsConfirmed")
            require(item.has("source")) { "Pending PNG is missing its metadata-check state." }
            val offered = item.longValue("offeredFlags")
            require(offered in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "Invalid graphic grant flags." }
            val previous = item.get("hadReadGrant")
            val confirmed = item.get("rightsConfirmed")
            require(previous is Boolean && confirmed is Boolean) { "Invalid graphic grant or permission confirmation." }
            val source = if (item.isNull("source")) null else item.getJSONObject("source").let {
                it.requireOnlyKeys("uri", "displayName", "width", "height", "encodedBytes", "sha256")
                val width = it.longValue("width")
                val height = it.longValue("height")
                require(width in 1..1024 && height in 1..1024) { "Invalid graphic dimensions." }
                GraphicImportMetadata(it.stringValue("uri"), it.stringValue("displayName"),
                    width.toInt(), height.toInt(), it.longValue("encodedBytes"), it.stringValue("sha256"))
            }
            PendingGraphicSelection(decodeGraphicPicker(item.getJSONObject("context")), item.stringValue("uri"),
                offered.toInt(), previous, source, confirmed)
        }
        val graphicEdit = if (version < 8 || json.isNull("pendingGraphicEdit")) null else {
            val item = json.getJSONObject("pendingGraphicEdit")
            item.requireOnlyKeys("projectId", "expectedRevision", "operationId", "selectedGraphicId", "change")
            PendingGraphicEdit(item.stringValue("projectId"), item.longValue("expectedRevision"),
                item.stringValue("operationId"), item.nullableString("selectedGraphicId"),
                GraphicJson.decodeChange(item.getJSONObject("change")))
        }
        for (key in listOf("videoAppendPicker", "pendingVideoAppend")) {
            require(version < 9 || json.has(key)) { "Editor session is missing video-append recovery state." }
            require(version >= 9 || !json.has(key) || json.isNull(key)) { "Legacy session contains unsupported video-append state." }
        }
        val videoPicker = if (version < 9 || json.isNull("videoAppendPicker")) null
            else decodeVideoAppendPicker(json.getJSONObject("videoAppendPicker"))
        val videoSelection = if (version < 9 || json.isNull("pendingVideoAppend")) null else {
            val item = json.getJSONObject("pendingVideoAppend")
            item.requireOnlyKeys("context", "uri", "offeredFlags", "hadReadGrant", "source")
            require(item.has("source")) { "Pending video is missing metadata-check state." }
            val offered = item.longValue("offeredFlags")
            require(offered in Int.MIN_VALUE.toLong()..Int.MAX_VALUE.toLong()) { "Invalid video grant flags." }
            val previous = item.get("hadReadGrant")
            require(previous is Boolean) { "Invalid video grant ownership." }
            val source = if (item.isNull("source")) null else item.getJSONObject("source").let {
                it.requireOnlyKeys("id", "uri", "displayName", "durationUs")
                ProjectSource(it.stringValue("id"), it.stringValue("uri"), it.stringValue("displayName"), it.longValue("durationUs"))
            }
            PendingVideoAppendSelection(decodeVideoAppendPicker(item.getJSONObject("context")), item.stringValue("uri"),
                offered.toInt(), previous, source)
        }
        for (key in listOf("subtitlePicker", "pendingSubtitleImport", "subtitleApproval", "subtitleExportRequestId")) {
            require(version < 10 || json.has(key)) { "Editor session is missing subtitle exchange recovery state." }
            require(version >= 10 || !json.has(key) || json.isNull(key)) {
                "Legacy editor session contains unsupported subtitle state."
            }
        }
        val subtitlePicker = if (version < 10 || json.isNull("subtitlePicker")) null
            else SubtitleImportJson.context(json.getJSONObject("subtitlePicker"))
        val subtitleImport = if (version < 10 || json.isNull("pendingSubtitleImport")) null
            else SubtitleImportJson.decode(json.getJSONObject("pendingSubtitleImport"))
        val subtitleApproval = if (version < 10 || json.isNull("subtitleApproval")) null
            else SubtitleApprovalJson.decode(json.getJSONObject("subtitleApproval"))
        val session = EditorSession(
            json.nullableString("projectId"), picker, json.nullableString("pendingProjectId"),
            json.nullableString("recoveryFile"), export, relink, approval, renderApproval, musicPicker, pendingMusic, pendingSplit,
            pendingSpeed, graphicPicker, graphicSelection, graphicEdit, videoPicker, videoSelection,
            subtitlePicker, subtitleImport, subtitleApproval,
            if (version < 10) null else json.nullableString("subtitleExportRequestId"),
            if (version < 11 || json.isNull("videoOverlayPicker")) null else VideoOverlayJournalJson.context(json.getJSONObject("videoOverlayPicker"), version),
            if (version < 11 || json.isNull("pendingVideoOverlaySelection")) null else VideoOverlayJournalJson.selection(json.getJSONObject("pendingVideoOverlaySelection"), version),
            if (version < 11 || json.isNull("pendingVideoOverlayEdit")) null else VideoOverlayJournalJson.edit(json.getJSONObject("pendingVideoOverlayEdit"), version),
        )
        require(picker != Picker.EXPORT || session.pendingProjectId != null) { "Export picker is missing its project." }
        require(picker != Picker.RELINK || session.pendingProjectId != null) { "Relink picker is missing its project." }
        require(picker != Picker.RECOVERY || session.recoveryFile != null) { "Recovery picker is missing its original file." }
        return session
    }

    private fun decodeVideoAppendPicker(json: JSONObject): VideoAppendPickerContext {
        json.requireOnlyKeys("projectId", "expectedRevision", "requestId", "operationId", "sourceId", "clipId", "selectedClipId")
        return VideoAppendPickerContext(json.stringValue("projectId"), json.longValue("expectedRevision"),
            json.stringValue("requestId"), json.stringValue("operationId"), json.stringValue("sourceId"),
            json.stringValue("clipId"), json.nullableString("selectedClipId"))
    }

    private fun encodeVideoAppendPicker(value: VideoAppendPickerContext) = JSONObject()
        .put("projectId", value.projectId).put("expectedRevision", value.expectedRevision)
        .put("requestId", value.requestId).put("operationId", value.operationId).put("sourceId", value.sourceId)
        .put("clipId", value.clipId).put("selectedClipId", value.selectedClipId ?: JSONObject.NULL)

    private fun decodeGraphicPicker(json: JSONObject): GraphicPickerContext {
        json.requireOnlyKeys("projectId", "expectedRevision", "operationId", "nodeId", "assetId", "purpose",
            "selectedClipId", "defaultStartUs", "defaultEndUs")
        return GraphicPickerContext(json.stringValue("projectId"), json.longValue("expectedRevision"),
            json.stringValue("operationId"), json.stringValue("nodeId"), json.stringValue("assetId"),
            GraphicPickerPurpose.valueOf(json.stringValue("purpose")), json.stringValue("selectedClipId"),
            json.longValue("defaultStartUs"), json.longValue("defaultEndUs"))
    }

    private fun encodeGraphicPicker(value: GraphicPickerContext): JSONObject = JSONObject()
        .put("projectId", value.projectId).put("expectedRevision", value.expectedRevision)
        .put("operationId", value.operationId).put("nodeId", value.nodeId).put("assetId", value.assetId)
        .put("purpose", value.purpose.name).put("selectedClipId", value.selectedClipId)
        .put("defaultStartUs", value.defaultStartUs).put("defaultEndUs", value.defaultEndUs)

    private fun decodeMusicPicker(json: JSONObject, version: Long): MusicPickerContext {
        if (version < 12) json.requireOnlyKeys("projectId", "expectedRevision", "requestId", "purpose", "existingMusicId")
        else json.requireOnlyKeys("projectId", "expectedRevision", "requestId", "purpose", "existingMusicId", "slot")
        return MusicPickerContext(
            json.stringValue("projectId"), json.longValue("expectedRevision"), json.stringValue("requestId"),
            MusicPickerPurpose.valueOf(json.stringValue("purpose")), json.nullableString("existingMusicId"),
            if (version < 12) 0 else json.longValue("slot").also { require(it in 0L..1L) }.toInt(),
        )
    }

    private fun encodeMusicPicker(value: MusicPickerContext): JSONObject = JSONObject()
        .put("projectId", value.projectId)
        .put("expectedRevision", value.expectedRevision)
        .put("requestId", value.requestId)
        .put("purpose", value.purpose.name)
        .put("existingMusicId", value.existingMusicId ?: JSONObject.NULL)
        .put("slot", value.slot)

    fun save(session: EditorSession) {
        val original = file.readBytes()
        if (original != null) {
            val json = JSONObject(Charsets.UTF_8.newDecoder().decode(java.nio.ByteBuffer.wrap(original)).toString())
            decode(json)
            val version = json.longValue("schemaVersion")
            if (version < 12) preserveJournalMigration(file, version, original)
        }
        write(session)
    }

    private fun write(session: EditorSession) {
        val export = session.export?.let {
            JSONObject().put("projectId", it.projectId).put("destination", it.destination)
                .put("state", it.state.name).put("message", it.message)
        }
        val relink = session.relink?.let {
            JSONObject().put("projectId", it.projectId).put("uri", it.source.uri)
                .put("displayName", it.source.displayName).put("durationUs", it.source.durationUs)
                .put("sizeBytes", it.source.sizeBytes ?: JSONObject.NULL)
        }
        val music = session.pendingMusic?.let { pending ->
            JSONObject()
                .put("context", encodeMusicPicker(pending.context))
                .put("sourceId", pending.sourceId)
                .put("trackId", pending.trackId)
                .put("uri", pending.uri)
                .put("offeredFlags", pending.offeredFlags)
                .put("hadReadGrant", pending.hadReadGrant)
                .put("source", pending.source?.let {
                    JSONObject().put("uri", it.uri).put("displayName", it.displayName)
                        .put("durationUs", it.durationUs).put("sizeBytes", it.sizeBytes ?: JSONObject.NULL)
                } ?: JSONObject.NULL)
        }
        val split = session.pendingSegmentSplit?.let {
            JSONObject().put("projectId", it.projectId).put("expectedRevision", it.expectedRevision)
                .put("selectedClipId", it.selectedClipId).put("operationId", it.operationId)
                .put("rightClipId", it.rightClipId).put("rawProjectTimeUs", it.rawProjectTimeUs)
        }
        val speed = session.pendingSegmentSpeed?.let {
            JSONObject().put("projectId", it.projectId).put("expectedRevision", it.expectedRevision)
                .put("selectedClipId", it.selectedClipId).put("operationId", it.operationId).put("speed", it.speed.name)
        }
        val graphicSelection = session.pendingGraphicSelection?.let {
            JSONObject().put("context", encodeGraphicPicker(it.context)).put("uri", it.uri)
                .put("offeredFlags", it.offeredFlags).put("hadReadGrant", it.hadReadGrant)
                .put("rightsConfirmed", it.rightsConfirmed).put("source", it.source?.let { source ->
                    JSONObject().put("uri", source.uri).put("displayName", source.displayName)
                        .put("width", source.width).put("height", source.height)
                        .put("encodedBytes", source.encodedBytes).put("sha256", source.sha256)
                } ?: JSONObject.NULL)
        }
        val graphicEdit = session.pendingGraphicEdit?.let {
            JSONObject().put("projectId", it.projectId).put("expectedRevision", it.expectedRevision)
                .put("operationId", it.operationId).put("selectedGraphicId", it.selectedGraphicId ?: JSONObject.NULL)
                .put("change", GraphicJson.encodeChange(it.change))
        }
        val videoSelection = session.pendingVideoAppend?.let {
            JSONObject().put("context", encodeVideoAppendPicker(it.context)).put("uri", it.uri)
                .put("offeredFlags", it.offeredFlags).put("hadReadGrant", it.hadReadGrant)
                .put("source", it.source?.let { source ->
                    JSONObject().put("id", source.id).put("uri", source.uri).put("displayName", source.displayName)
                        .put("durationUs", source.durationUs)
                } ?: JSONObject.NULL)
        }
        val encoded = JSONObject().put("schemaVersion", 12)
                .put("projectId", session.projectId ?: JSONObject.NULL)
                .put("picker", session.picker?.name ?: JSONObject.NULL)
                .put("pendingProjectId", session.pendingProjectId ?: JSONObject.NULL)
                .put("recoveryFile", session.recoveryFile ?: JSONObject.NULL)
                .put("export", export ?: JSONObject.NULL)
                .put("relink", relink ?: JSONObject.NULL)
                .put("exportApproval", session.exportApproval?.let(ExportApprovalJson::encode) ?: JSONObject.NULL)
                .put("renderApproval", session.renderApproval?.let { JSONObject(RenderApprovalJson.encode(it)) } ?: JSONObject.NULL)
                .put("musicPicker", session.musicPicker?.let(::encodeMusicPicker) ?: JSONObject.NULL)
                .put("pendingMusic", music ?: JSONObject.NULL)
                .put("pendingSegmentSplit", split ?: JSONObject.NULL)
                .put("pendingSegmentSpeed", speed ?: JSONObject.NULL)
                .put("graphicPicker", session.graphicPicker?.let(::encodeGraphicPicker) ?: JSONObject.NULL)
                .put("pendingGraphicSelection", graphicSelection ?: JSONObject.NULL)
                .put("pendingGraphicEdit", graphicEdit ?: JSONObject.NULL)
                .put("videoAppendPicker", session.videoAppendPicker?.let(::encodeVideoAppendPicker) ?: JSONObject.NULL)
                .put("pendingVideoAppend", videoSelection ?: JSONObject.NULL)
                .put("subtitlePicker", session.subtitlePicker?.let(SubtitleImportJson::context) ?: JSONObject.NULL)
                .put("pendingSubtitleImport", session.pendingSubtitleImport?.let(SubtitleImportJson::encode) ?: JSONObject.NULL)
                .put("subtitleApproval", session.subtitleApproval?.let { JSONObject(SubtitleApprovalJson.encode(it)) } ?: JSONObject.NULL)
                .put("subtitleExportRequestId", session.subtitleExportRequestId ?: JSONObject.NULL)
                .put("videoOverlayPicker", session.videoOverlayPicker?.let(VideoOverlayJournalJson::context) ?: JSONObject.NULL)
                .put("pendingVideoOverlaySelection", session.pendingVideoOverlaySelection?.let(VideoOverlayJournalJson::selection) ?: JSONObject.NULL)
                .put("pendingVideoOverlayEdit", session.pendingVideoOverlayEdit?.let(VideoOverlayJournalJson::edit) ?: JSONObject.NULL)
        decode(encoded)
        file.write(encoded.toString())
    }

    fun resetKeepingCopy() {
        file.readBytes()?.let {
            AtomicTextFile(File(file.file.parentFile, "editor-session-${UUID.randomUUID()}.recovery.json")).writeBytes(it)
        }
        write(EditorSession())
    }

    private fun JSONObject.nullableString(key: String): String? {
        require(has(key)) { "Editor session is missing $key." }
        return if (isNull(key)) null else stringValue(key)
    }
}
