package com.yuanbao.ledger.domain

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Currency

// Room stores every currency in hundredths of a major unit, including historical JPY amounts.
internal const val STORED_AMOUNT_SCALE = 2

internal class LedgerCurrency(
    val code: String,
    val displayName: String,
    private val symbol: String,
    val fractionDigits: Int = Currency.getInstance(code).defaultFractionDigits
) {
    val label get() = "$displayName（$code）"
    private val storedUnitsPerMinorUnit = BigDecimal.TEN.pow(STORED_AMOUNT_SCALE - fractionDigits).longValueExact()
    val precisionHint get() = if (fractionDigits == 0) "${displayName}金额须为整数" else "最多两位小数"

    fun accepts(storedAmount: Long): Boolean = storedAmount % storedUnitsPerMinorUnit == 0L

    fun number(storedAmount: Long): String = number(BigDecimal.valueOf(storedAmount, STORED_AMOUNT_SCALE))

    fun number(amount: BigDecimal): String {
        // A pre-existing fractional amount must remain visible at its full precision.
        val scale = if (amount.scale() > fractionDigits && amount.stripTrailingZeros().scale() > fractionDigits) {
            amount.scale()
        } else {
            fractionDigits
        }
        return amount.setScale(scale).toPlainString()
    }

    fun format(storedAmount: Long): String = symbol + number(storedAmount)

    fun average(total: Long, count: Long): Long = BigDecimal.valueOf(total, STORED_AMOUNT_SCALE)
        .divide(BigDecimal.valueOf(count), fractionDigits, RoundingMode.HALF_UP)
        .movePointRight(STORED_AMOUNT_SCALE).longValueExact()
}

internal val LEDGER_CURRENCIES = listOf(
    LedgerCurrency("CNY", "人民币", "¥"),
    LedgerCurrency("USD", "美元", "$"),
    LedgerCurrency("EUR", "欧元", "€"),
    LedgerCurrency("JPY", "日元", "JP¥"),
    LedgerCurrency("HKD", "港币", "HK$"),
    LedgerCurrency("GBP", "英镑", "£"),
    LedgerCurrency("SGD", "新加坡元", "S$"),
    LedgerCurrency("TWD", "新台币", "NT$"),
    LedgerCurrency("AUD", "澳大利亚元", "A$"),
    LedgerCurrency("CAD", "加拿大元", "CA$"),
    LedgerCurrency("KRW", "韩元", "₩"),
    LedgerCurrency("CHF", "瑞士法郎", "CHF "),
    LedgerCurrency("MOP", "澳门元", "MOP$"),
    LedgerCurrency("THB", "泰铢", "฿"),
    LedgerCurrency("MYR", "马来西亚林吉特", "RM "),
    LedgerCurrency("NZD", "新西兰元", "NZ$"),
    LedgerCurrency("VND", "越南盾", "₫")
).associateBy { it.code }

internal fun ledgerCurrency(code: String): LedgerCurrency =
    LEDGER_CURRENCIES[code] ?: LedgerCurrency(code, code, "$code ", STORED_AMOUNT_SCALE)
