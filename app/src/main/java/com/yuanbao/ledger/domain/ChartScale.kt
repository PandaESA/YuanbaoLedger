package com.yuanbao.ledger.domain

data class ChartScale(val minimumInFen: Long, val maximumInFen: Long) {
    fun fraction(value: Long): Float = ((value.toDouble() - minimumInFen.toDouble()) /
        (maximumInFen.toDouble() - minimumInFen.toDouble())).toFloat().coerceIn(0f, 1f)
}

/** Preserve a visible zero baseline for positive, negative and flat balances. */
fun chartScale(values: List<Long>): ChartScale {
    val minimum = minOf(0L, values.minOrNull() ?: 0L)
    val maximum = maxOf(0L, values.maxOrNull() ?: 0L)
    return if (minimum == maximum) ChartScale(0, 100) else ChartScale(minimum, maximum)
}

private val accountAmount = Regex("[0-9]+(?:\\.[0-9]{1,2})?")

fun parseAccountAmount(text: String): Long? {
    val input = text.trim().replace(',', '.')
    if (!accountAmount.matches(input)) return null
    return try { input.toBigDecimal().movePointRight(STORED_AMOUNT_SCALE).longValueExact() } catch (_: ArithmeticException) { null }
}
