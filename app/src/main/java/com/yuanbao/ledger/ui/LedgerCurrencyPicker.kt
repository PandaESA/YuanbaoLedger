package com.yuanbao.ledger.ui

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.yuanbao.ledger.domain.LEDGER_CURRENCIES
import com.yuanbao.ledger.domain.ledgerCurrency

@Composable
internal fun LedgerCurrencyPicker(code: String, enabled: Boolean = true, onSelect: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    val scrollState = rememberScrollState()
    val indicatorColor = MaterialTheme.colorScheme.onSurface
    Box {
        OutlinedButton(onClick = { expanded = true }, enabled = enabled,
            colors = ButtonDefaults.outlinedButtonColors(contentColor = indicatorColor)) {
            Text("币种 ${ledgerCurrency(code).label}")
        }
        DropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            modifier = Modifier.heightIn(max = 360.dp).currencyScrollIndicator(scrollState, indicatorColor),
            scrollState = scrollState
        ) {
            LEDGER_CURRENCIES.values.forEach { option ->
                DropdownMenuItem(text = { Text(option.label) }, onClick = {
                    expanded = false
                    onSelect(option.code)
                })
            }
        }
    }
}

private fun Modifier.currencyScrollIndicator(scroll: ScrollState, color: Color) = drawWithContent {
    drawContent()
    val maxScroll = scroll.maxValue
    val viewport = scroll.viewportSize.toFloat()
    val inset = 8.dp.toPx()
    val trackHeight = size.height - 2 * inset
    if (maxScroll <= 0 || maxScroll == Int.MAX_VALUE || viewport <= 0 || trackHeight <= 0) return@drawWithContent

    val thumbHeight = (trackHeight * viewport / (viewport + maxScroll))
        .coerceIn(24.dp.toPx().coerceAtMost(trackHeight), trackHeight)
    val thumbTop = inset + (trackHeight - thumbHeight) * (scroll.value.toFloat() / maxScroll).coerceIn(0f, 1f)
    val width = 4.dp.toPx()
    val left = size.width - width - 5.dp.toPx()
    val corners = CornerRadius(width / 2)
    drawRoundRect(color.copy(alpha = 0.08f), Offset(left, inset), Size(width, trackHeight), corners)
    drawRoundRect(color.copy(alpha = 0.38f), Offset(left, thumbTop), Size(width, thumbHeight), corners)
}
