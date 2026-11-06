package org.libreframe.app

import android.content.Context
import android.view.View
import android.widget.LinearLayout

internal enum class OutputDeliveryPhase { COMPLETE, PREPARING, CHOOSER_OPENED, UNAVAILABLE }

internal data class OutputDeliveryUiState(
    val visible: Boolean = false,
    val jobId: String? = null,
    val phase: OutputDeliveryPhase = OutputDeliveryPhase.COMPLETE,
    val message: String = "",
    val canShare: Boolean = false,
    val working: Boolean = false,
    val canRetry: Boolean = false,
)

internal class OutputDeliveryTrayView(context: Context) : LinearLayout(context) {
    private val status = context.editorText("").apply {
        id = R.id.delivery_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        isSaveEnabled = false
    }
    private val share = context.editorButton(context.getString(R.string.delivery_share), primary = true).apply {
        id = R.id.delivery_share
        isSaveEnabled = false
        setOnClickListener { if (isEnabled) onShare?.invoke() }
    }
    private val cancel = context.editorButton(context.getString(R.string.delivery_cancel)).apply {
        id = R.id.delivery_cancel
        isSaveEnabled = false
        setOnClickListener { onCancel?.invoke() }
    }
    private val retry = context.editorButton(context.getString(R.string.delivery_retry)).apply {
        id = R.id.delivery_retry
        isSaveEnabled = false
        setOnClickListener { onRetry?.invoke() }
    }
    private val wait = context.editorText(context.getString(R.string.delivery_wait))
    private val galleryGroup = LinearLayout(context).apply {
        orientation = VERTICAL
        isSaveEnabled = false
    }
    private val galleryStatus = context.editorText("").apply {
        id = R.id.delivery_gallery_status
        accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        isSaveEnabled = false
    }
    private val gallerySave = context.editorButton(context.getString(R.string.delivery_gallery_save), primary = true).apply {
        id = R.id.delivery_gallery_save
        isSaveEnabled = false
        setOnClickListener { if (isEnabled) onGallerySave?.invoke() }
    }
    private val galleryCancel = context.editorButton(context.getString(R.string.delivery_gallery_cancel)).apply {
        id = R.id.delivery_gallery_cancel
        isSaveEnabled = false
        setOnClickListener { if (isEnabled) onGalleryCancel?.invoke() }
    }
    private val galleryRetry = context.editorButton(context.getString(R.string.delivery_gallery_retry)).apply {
        id = R.id.delivery_gallery_retry
        isSaveEnabled = false
        setOnClickListener { if (isEnabled) onGalleryRetry?.invoke() }
    }
    var onShare: (() -> Unit)? = null
    var onCancel: (() -> Unit)? = null
    var onRetry: (() -> Unit)? = null
    var onGallerySave: (() -> Unit)? = null
    var onGalleryCancel: (() -> Unit)? = null
    var onGalleryRetry: (() -> Unit)? = null

    init {
        id = R.id.delivery_tray
        orientation = VERTICAL
        isSaveEnabled = false
        addView(context.editorText(context.getString(R.string.delivery_heading), heading = true))
        addView(status)
        addView(context.editorText(context.getString(R.string.delivery_privacy)))
        addView(wait)
        addView(share)
        addView(cancel)
        addView(retry)
        galleryGroup.addView(context.editorText(context.getString(R.string.delivery_gallery_heading), heading = true))
        galleryGroup.addView(galleryStatus)
        galleryGroup.addView(context.editorText(context.getString(R.string.delivery_gallery_policy)))
        galleryGroup.addView(gallerySave)
        galleryGroup.addView(galleryCancel)
        galleryGroup.addView(galleryRetry)
        addView(galleryGroup)
    }

    fun bind(
        state: OutputDeliveryUiState,
        externallyBusy: Boolean = false,
        gallery: GalleryDeliveryUiState = GalleryDeliveryUiState(),
        galleryExternallyBusy: Boolean = externallyBusy,
    ) {
        editorVisible(state.visible || gallery.visible)
        val heading = context.getString(when (state.phase) {
            OutputDeliveryPhase.COMPLETE -> R.string.delivery_complete
            OutputDeliveryPhase.PREPARING -> R.string.delivery_preparing
            OutputDeliveryPhase.CHOOSER_OPENED -> R.string.delivery_opened
            OutputDeliveryPhase.UNAVAILABLE -> R.string.delivery_unavailable
        })
        val text = "$heading\n${state.message}"
        if (status.text.toString() != text) status.text = text
        share.isEnabled = state.canShare && !externallyBusy
        cancel.editorVisible(state.working && state.phase == OutputDeliveryPhase.PREPARING)
        retry.editorVisible(state.canRetry)
        retry.isEnabled = !state.working
        wait.editorVisible(state.canShare && externallyBusy)
        galleryGroup.editorVisible(gallery.visible)
        val galleryHeading = context.getString(when (gallery.phase) {
            GalleryDeliveryUiPhase.COMPLETE -> R.string.delivery_gallery_complete
            GalleryDeliveryUiPhase.CHECKING -> R.string.delivery_gallery_checking
            GalleryDeliveryUiPhase.SAVING -> R.string.delivery_gallery_saving
            GalleryDeliveryUiPhase.CANCELLING -> R.string.delivery_gallery_cancelling
            GalleryDeliveryUiPhase.SAVED -> R.string.delivery_gallery_saved
            GalleryDeliveryUiPhase.INTERRUPTED -> R.string.delivery_gallery_interrupted
            GalleryDeliveryUiPhase.CLEANUP_REQUIRED -> R.string.delivery_gallery_cleanup
            GalleryDeliveryUiPhase.UNAVAILABLE -> R.string.delivery_gallery_unavailable
            GalleryDeliveryUiPhase.CANCELLED -> R.string.delivery_gallery_cancelled
            GalleryDeliveryUiPhase.FAILED -> R.string.delivery_gallery_failed
        })
        val galleryText = "$galleryHeading\n${gallery.message}"
        if (galleryStatus.text.toString() != galleryText) galleryStatus.text = galleryText
        gallerySave.setText(if (gallery.phase == GalleryDeliveryUiPhase.SAVED)
            R.string.delivery_gallery_recheck else R.string.delivery_gallery_save)
        gallerySave.isEnabled = gallery.canSave && !galleryExternallyBusy
        galleryCancel.editorVisible(gallery.canCancel)
        galleryCancel.isEnabled = gallery.canCancel
        galleryRetry.editorVisible(gallery.canRetry)
        galleryRetry.setText(if (gallery.retryReading) R.string.delivery_gallery_retry_reading
            else R.string.delivery_gallery_retry)
        galleryRetry.isEnabled = gallery.canRetry && !gallery.working && !galleryExternallyBusy
    }
}
