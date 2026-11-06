package org.libreframe.app

import android.content.Context
import java.io.File

/** Existing dissolve contract, using the same bounded native owner as independent PiP. */
internal class PlatformDissolveRenderer(context: Context) {
    private val driver = BoundedTwoInputRenderer(context)
    fun resourceSnapshot(): PlatformDissolveResourceSnapshot = driver.resourceSnapshot()
    fun captureFrames(
        plan: PlatformDissolvePlan, isCancelled: () -> Boolean, onFrame: (PlatformDissolvePreview) -> Unit,
    ): SequencePreviewReceipt = driver.captureFrames(DissolveTwoInputPlan(plan), isCancelled, onFrame)
    fun captureFrame(
        plan: PlatformDissolvePlan, index: Int, isCancelled: () -> Boolean = { false },
    ): PlatformDissolvePreview = driver.captureFrame(DissolveTwoInputPlan(plan), index, isCancelled)
    fun export(
        plan: PlatformDissolvePlan, output: File, isCancelled: () -> Boolean = { false },
    ): PlatformDissolveReceipt = driver.export(DissolveTwoInputPlan(plan), output, isCancelled)
    fun exportServiceStage(
        plan: PlatformDissolvePlan, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): PlatformDissolveReceipt = driver.exportServiceStage(DissolveTwoInputPlan(plan), workspace, isCancelled)
}

internal class PlatformVideoOverlayRenderer(context: Context) {
    private val driver = BoundedTwoInputRenderer(context)
    fun resourceSnapshot(): PlatformDissolveResourceSnapshot = driver.resourceSnapshot()
    fun captureFrames(
        plan: PlatformVideoOverlayPlan, isCancelled: () -> Boolean, onFrame: (PlatformDissolvePreview) -> Unit,
    ): SequencePreviewReceipt = driver.captureFrames(plan, isCancelled, onFrame)
    fun captureFrame(
        plan: PlatformVideoOverlayPlan, index: Int, isCancelled: () -> Boolean = { false },
    ): PlatformDissolvePreview = driver.captureFrame(plan, index, isCancelled)
    fun export(
        plan: PlatformVideoOverlayPlan, output: File, isCancelled: () -> Boolean = { false },
    ): PlatformDissolveReceipt = driver.export(plan, output, isCancelled)
    fun exportServiceStage(
        plan: PlatformVideoOverlayPlan, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): PlatformDissolveReceipt = driver.exportServiceStage(plan, workspace, isCancelled)
}

internal class PlatformLayeredVideoRenderer(context: Context) {
    private val driver = BoundedTwoInputRenderer(context)
    fun resourceSnapshot(): PlatformDissolveResourceSnapshot = driver.resourceSnapshot()
    fun captureFrames(
        plan: PlatformLayeredVideoPlan, isCancelled: () -> Boolean, onFrame: (PlatformDissolvePreview) -> Unit,
    ): SequencePreviewReceipt = driver.captureFrames(plan, isCancelled, onFrame)
    fun captureFrame(
        plan: PlatformLayeredVideoPlan, index: Int, isCancelled: () -> Boolean = { false },
    ): PlatformDissolvePreview = driver.captureFrame(plan, index, isCancelled)
    fun export(
        plan: PlatformLayeredVideoPlan, output: File, isCancelled: () -> Boolean = { false },
    ): PlatformDissolveReceipt = driver.export(plan, output, isCancelled)
    fun exportServiceStage(
        plan: PlatformLayeredVideoPlan, workspace: RenderWorkspace, isCancelled: () -> Boolean,
    ): PlatformDissolveReceipt = driver.exportServiceStage(plan, workspace, isCancelled)
}
