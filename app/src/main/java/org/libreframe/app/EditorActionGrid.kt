package org.libreframe.app

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/** Reflows real controls without changing their IDs, focus order or listeners. */
internal class EditorActionGrid(
    context: Context,
    private val maximumColumns: Int = 2,
    private val minimumCellDp: Int = 132,
) : ViewGroup(context) {
    var columnCount: Int = 1
        private set
    var singleSelection: Boolean = false
    private val rowHeights = mutableListOf<Int>()
    private var cellWidth = 0
    private val gap get() = context.editorDp(8)

    override fun generateDefaultLayoutParams() =
        LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val width = if (MeasureSpec.getMode(widthMeasureSpec) == MeasureSpec.UNSPECIFIED) context.editorDp(360)
            else MeasureSpec.getSize(widthMeasureSpec)
        val available = (width - paddingLeft - paddingRight).coerceAtLeast(0)
        val minimum = (context.editorDp(minimumCellDp) * resources.configuration.fontScale.coerceAtLeast(1f)).roundToInt()
        val visible = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }
        columnCount = min(maximumColumns, max(1, (available + gap) / (minimum + gap)))
        cellWidth = ((available - gap * (columnCount - 1)) / columnCount).coerceAtLeast(0)
        rowHeights.clear()
        visible.forEachIndexed { index, child ->
            child.measure(MeasureSpec.makeMeasureSpec(cellWidth, MeasureSpec.EXACTLY),
                MeasureSpec.makeMeasureSpec(0, MeasureSpec.UNSPECIFIED))
            val row = index / columnCount
            if (row == rowHeights.size) rowHeights.add(0)
            rowHeights[row] = max(rowHeights[row], child.measuredHeight)
        }
        val height = paddingTop + paddingBottom + rowHeights.sum() + gap * (rowHeights.size - 1).coerceAtLeast(0)
        setMeasuredDimension(resolveSize(width, widthMeasureSpec), resolveSize(height, heightMeasureSpec))
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val visible = (0 until childCount).map(::getChildAt).filter { it.visibility != GONE }
        var y = paddingTop
        visible.forEachIndexed { index, child ->
            val column = index % columnCount
            if (column == 0 && index > 0) y += rowHeights[index / columnCount - 1] + gap
            val x = if (layoutDirection == View.LAYOUT_DIRECTION_RTL)
                width - paddingRight - cellWidth - column * (cellWidth + gap)
            else paddingLeft + column * (cellWidth + gap)
            child.layout(x, y, x + cellWidth, y + child.measuredHeight)
        }
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        if (singleSelection) {
            val count = (0 until childCount).count { getChildAt(it).visibility != GONE }
            info.collectionInfo = AccessibilityNodeInfo.CollectionInfo.obtain(
                (count + columnCount - 1) / columnCount, columnCount, false,
                AccessibilityNodeInfo.CollectionInfo.SELECTION_MODE_SINGLE,
            )
        }
    }
}

internal fun Context.editorActionGrid(vararg controls: View, maximumColumns: Int = 2, minimumCellDp: Int = 132) =
    EditorActionGrid(this, maximumColumns, minimumCellDp).apply { controls.forEach { addView(it) } }
