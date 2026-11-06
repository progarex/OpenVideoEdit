package org.libreframe.app

enum class TitleAlignment { START, CENTER, END }

data class TitleBox(
    val left: Double = .10,
    val top: Double = .70,
    val width: Double = .80,
    val height: Double = .20,
) {
    init {
        require(listOf(left, top, width, height).all { it.isFinite() }) { "Title box values must be finite." }
        require(left >= 0 && top >= 0 && width > 0 && height > 0 &&
            left + width <= 1 && top + height <= 1) { "Title box must fit entirely inside the canvas." }
    }

    internal fun canonical() = copy(left = titleZero(left), top = titleZero(top))
}

/** Project-clock text; size is a fraction of canvas height and RGB is opaque sRGB. */
data class StaticTitle(
    val id: String,
    val text: String,
    val startUs: Long,
    val endUs: Long,
    val fontSize: Double = .06,
    val bold: Boolean = false,
    val rgb: Int = 0xffffff,
    val alignment: TitleAlignment = TitleAlignment.CENTER,
    val box: TitleBox = TitleBox(),
) {
    init {
        requireStableId(id)
        require(text.length <= MAX_TEXT_UNITS) { "Title text exceeds 4096 UTF-16 units. Text was not shortened." }
        require(startUs >= 0 && endUs > startUs) { "Title needs a positive end-exclusive project-microsecond interval." }
        require(fontSize.isFinite() && fontSize in .02.. .12) { "Title font size must be .02–.12 of canvas height." }
        require(rgb in 0..0xffffff) { "Title color must be opaque 24-bit sRGB." }
    }

    internal fun canonical() = copy(box = box.canonical())
    internal fun visibleAt(projectTimeUs: Long): Boolean = projectTimeUs >= startUs && projectTimeUs < endUs

    companion object { const val MAX_TEXT_UNITS = 4096 }
}

data class TitleChange(val title: StaticTitle?, val adoptCanvas: CanvasVisual? = null)

internal fun titleProject(before: EditProject, change: TitleChange): EditProject {
    val sequence = before.sequence
    require(change.title == change.title?.canonical()) {
        "Title coordinates must use canonical zero. Review the retained numeric proposal before saving."
    }
    require(change.title == null || sequence.staticTitle == null || change.title.id == sequence.staticTitle.id) {
        "Editing a title must retain its stable identity."
    }
    val canvas = if (change.title == null) {
        require(change.adoptCanvas == null) { "Removing a title cannot adopt or replace the canvas." }
        sequence.canvas
    } else if (sequence.canvas == null) {
        requireNotNull(change.adoptCanvas) { "Review and explicitly adopt the landscape canvas before adding a title." }.also {
            require(it == CanvasVisual()) { "Legacy title adoption must explicitly use the default landscape canvas." }
        }
    } else {
        require(change.adoptCanvas == null || change.adoptCanvas == sequence.canvas) {
            "Title edits cannot replace the accepted canvas."
        }
        sequence.canvas
    }
    return before.copy(sequence = EditSequence(
        sequence.id, sequence.sources, sequence.clips, canvas, change.title?.canonical(), sequence.musicTrack,
        sequence.graphicAssets, sequence.graphicOverlays, sequence.captionTrack, sequence.crossDissolve, sequence.videoOverlay, sequence.secondMusicTrack,
    ))
}

private fun titleZero(value: Double): Double = if (value == 0.0) 0.0 else value
