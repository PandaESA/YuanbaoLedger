package com.yuanbao.ledger.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.material3.Surface
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.yuanbao.ledger.domain.TrendPoint
import com.yuanbao.ledger.domain.TrendRange
import com.yuanbao.ledger.domain.chartScale
import com.yuanbao.ledger.domain.nearestTrendPoint
import com.yuanbao.ledger.domain.ledgerCurrency
import com.yuanbao.ledger.contrastAgainst
import com.yuanbao.ledger.ledgerTextButtonColors
import com.yuanbao.ledger.themeForeground

@Composable
internal fun ReferenceTabs(
    labels: List<String>, selected: Int, description: String,
    selectedTextColor: Color = if (MaterialTheme.colorScheme.primary.luminance() > 0.5f) MaterialTheme.colorScheme.primary else Color.White,
    background: Color = Color.White,
    onSelect: (Int) -> Unit,
) {
    val ink = Color(0xFF262626)
    val foreground = themeForeground(background)
    val outlinedSelection = ink.contrastAgainst(background) < 3f
    val shape = RoundedCornerShape(7.dp)
    Row(Modifier.fillMaxWidth().border(1.dp, foreground, RoundedCornerShape(8.dp))) {
        labels.forEachIndexed { index, label ->
            Box(Modifier.weight(1f).heightIn(min = 40.dp)
                .background(if (selected == index) ink else Color.Transparent, shape)
                .then(if (selected == index && outlinedSelection) Modifier.border(1.dp, selectedTextColor, shape) else Modifier)
                .semantics { contentDescription = "$description $label"; this.selected = selected == index; role = Role.Tab }.clickable { onSelect(index) }.padding(vertical = 10.dp), contentAlignment = Alignment.Center) {
                Text(label, fontWeight = FontWeight.SemiBold, color = if (selected == index) selectedTextColor else foreground)
            }
        }
    }
}

@Composable
internal fun ReferenceTrendChart(points: List<TrendPoint>, range: TrendRange, currency: String, description: String,
                                 dateLabels: List<String> = points.map { it.label }) {
    val scale = chartScale(points.map { it.amountInFen })
    val mid = (scale.minimumInFen + scale.maximumInFen) / 2
    val unit = ledgerCurrency(currency)
    val money = unit::format
    val primary = MaterialTheme.colorScheme.primary
    val muted = MaterialTheme.colorScheme.outline
    val largeFont = LocalDensity.current.fontScale > 1.2f
    var selectedIndex by remember(points, range, currency, description, dateLabels) { mutableStateOf<Int?>(null) }
    var showReadings by remember(points, range, currency, description, dateLabels) { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth()) {
        if (largeFont || listOf(scale.minimumInFen, scale.maximumInFen).any { money(it).length > 9 }) Text("刻度范围：${money(scale.minimumInFen)} ～ ${money(scale.maximumInFen)}", modifier = Modifier.padding(top = 8.dp), style = MaterialTheme.typography.bodySmall, color = muted)
        Row(Modifier.fillMaxWidth().padding(top = 12.dp)) {
            Column(Modifier.width(72.dp).height(150.dp).padding(horizontal = 2.dp), verticalArrangement = Arrangement.SpaceBetween) {
                listOf(money(scale.maximumInFen), if (unit.accepts(mid)) money(mid) else "", money(scale.minimumInFen)).forEach { label ->
                    Text(label, color = muted, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
            Column(Modifier.weight(1f)) {
                Canvas(Modifier.fillMaxWidth().height(150.dp)
                    .semantics {
                        contentDescription = "$description 可长按图表"
                        if (points.isNotEmpty()) {
                            role = Role.Button
                            onClick(label = "查看图表数据") {
                                showReadings = true
                                true
                            }
                        }
                    }
                    .pointerInput(points, range, currency, description, dateLabels) {
                        fun select(position: Offset) {
                            selectedIndex = nearestTrendPoint(position.x, size.width.toFloat(), 3.dp.toPx(), points.size)
                        }
                        detectDragGesturesAfterLongPress(onDragStart = { select(it) }, onDrag = { change, _ ->
                            change.consume()
                            select(change.position)
                        })
                    }) {
                    val top = 6.dp.toPx()
                    val bottom = size.height - 6.dp.toPx()
                    val side = 3.dp.toPx()
                    fun y(value: Long) = bottom - scale.fraction(value) * (bottom - top)
                    listOf(scale.minimumInFen, mid, scale.maximumInFen).forEach { amount ->
                        drawLine(Color(0xFFE3E4E7), Offset(side, y(amount)), Offset(size.width - side, y(amount)), 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(6.dp.toPx(), 4.dp.toPx())))
                    }
                    drawLine(Color(0xFF9B9DA0), Offset(side, y(0)), Offset(size.width - side, y(0)), 1.dp.toPx())
                    val positions = points.mapIndexed { index, point ->
                        Offset(side + if (points.size <= 1) 0f else (size.width - side * 2) * index / (points.size - 1), y(point.amountInFen))
                    }
                    val path = Path().apply { positions.forEachIndexed { index, point -> if (index == 0) moveTo(point.x, point.y) else lineTo(point.x, point.y) } }
                    if (positions.isNotEmpty()) drawPath(path, Color(0xFF55575B), style = Stroke(1.dp.toPx()))
                    positions.forEachIndexed { index, point ->
                        drawCircle(if (points[index].amountInFen > 0) primary else if (points[index].amountInFen < 0) Color(0xFFB8BBC0) else Color.White, 2.8.dp.toPx(), point)
                        drawCircle(Color(0xFF55575B), 2.8.dp.toPx(), point, style = Stroke(0.8.dp.toPx()))
                    }
                    selectedIndex?.let { index -> positions.getOrNull(index)?.let { point ->
                        drawLine(Color(0xFF676A70), Offset(point.x, top), Offset(point.x, bottom), 1.dp.toPx(),
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 3.dp.toPx())))
                        drawCircle(Color.White, 5.dp.toPx(), point)
                        drawCircle(Color(0xFF292929), 5.dp.toPx(), point, style = Stroke(1.5.dp.toPx()))
                    } }
                }
                val indexes = when (range) {
                    TrendRange.WEEK -> if (largeFont) (0..3).map { (points.lastIndex.coerceAtLeast(0) * it / 3f).toInt() }.distinct() else points.indices.toList()
                    TrendRange.YEAR -> if (largeFont) (0..5).map { (points.lastIndex.coerceAtLeast(0) * it / 5f).toInt() }.distinct() else points.indices.toList()
                    TrendRange.MONTH -> (0..6).map { (points.lastIndex.coerceAtLeast(0) * it / 6f).toInt() }.distinct()
                }
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    indexes.filter { it in points.indices }.forEach { index ->
                        Text(points[index].label.removeSuffix("月"), color = muted, fontSize = if (range == TrendRange.YEAR) 9.sp else 10.sp, lineHeight = 14.sp)
                    }
                }
            }
        }
        selectedIndex?.let { index ->
            Surface(color = Color(0xFF292929), contentColor = Color.White, shape = RoundedCornerShape(8.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp).semantics(mergeDescendants = true) { contentDescription = "$description 数据提示" }) {
                Text("${dateLabels.getOrElse(index) { points[index].label }}  ${money(points[index].amountInFen)}",
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Text("长按图表查看数据，按住滑动切换", modifier = Modifier.padding(top = 4.dp), color = muted, style = MaterialTheme.typography.labelSmall)
    }
    if (showReadings) {
        AlertDialog(
            onDismissRequest = { showReadings = false },
            title = { Text("$description 数据") },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                    state = rememberLazyListState(initialFirstVisibleItemIndex = selectedIndex ?: 0),
                ) {
                    items(points.size) { index ->
                        val point = points[index]
                        val date = dateLabels.getOrElse(index) { point.label }
                        Text("$date：${money(point.amountInFen)}", modifier = Modifier.padding(vertical = 8.dp))
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showReadings = false }, colors = ledgerTextButtonColors()) { Text("关闭图表数据") }
            },
        )
    }
}
