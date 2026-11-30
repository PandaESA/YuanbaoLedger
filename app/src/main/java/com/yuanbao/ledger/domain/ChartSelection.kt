package com.yuanbao.ledger.domain

import kotlin.math.atan2
import kotlin.math.hypot
import kotlin.math.roundToInt

/** Use the same inset and spacing as the rendered line, including the end points. */
fun nearestTrendPoint(x: Float, width: Float, inset: Float, count: Int): Int? {
    if (count == 0 || width <= 0f) return null
    if (count == 1 || width <= inset * 2) return 0
    return (((x - inset) / (width - inset * 2)).coerceIn(0f, 1f) * (count - 1)).roundToInt()
}

/** Match a clockwise ring starting at twelve o'clock. The hole has no category. */
fun ringSliceAt(x: Float, y: Float, size: Float, stroke: Float, amounts: List<Long>): Int? {
    val dx = x - size / 2
    val dy = y - size / 2
    val radius = hypot(dx, dy)
    if (radius > size / 2 || radius < size / 2 - stroke) return null
    val total = amounts.sumOf { it.coerceAtLeast(0).toDouble() }
    if (total <= 0) return null
    val angle = (Math.toDegrees(atan2(dy.toDouble(), dx.toDouble())) + 450) % 360
    var accumulated = 0.0
    return amounts.indices.firstOrNull { index ->
        accumulated += amounts[index].coerceAtLeast(0).toDouble() / total * 360
        angle < accumulated
    }
}
