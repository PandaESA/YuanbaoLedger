package com.yuanbao.ledger.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.yuanbao.ledger.BuildConfig
import com.yuanbao.ledger.FullScreenPage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

private enum class AboutSection(val title: String, val asset: String? = null) {
    ABOUT("关于"),
    OPEN_SOURCE("开源许可"),
    LICENSE("Apache-2.0 许可全文", "LICENSE"),
    NOTICES("第三方许可证与版权声明", "THIRD_PARTY_NOTICES.md"),
}

@Composable
internal fun AboutPage(onClose: () -> Unit) {
    var section by rememberSaveable { mutableStateOf(AboutSection.ABOUT) }
    val backDescription = when (section) {
        AboutSection.ABOUT -> "返回设置"
        AboutSection.OPEN_SOURCE -> "返回关于"
        AboutSection.LICENSE, AboutSection.NOTICES -> "返回开源许可"
    }
    FullScreenPage(
        onDismissRequest = {
            when (section) {
                AboutSection.ABOUT -> onClose()
                AboutSection.OPEN_SOURCE -> section = AboutSection.ABOUT
                AboutSection.LICENSE, AboutSection.NOTICES -> section = AboutSection.OPEN_SOURCE
            }
        },
        title = { Text(section.title, style = MaterialTheme.typography.titleMedium) },
        text = {},
        confirmButton = {},
        dismissButton = {},
        backDescription = backDescription,
        bodyContent = { body ->
            val asset = section.asset
            if (asset != null) {
                key(asset) { LicenseText(body, asset) }
            } else {
                Column(body.verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                    if (section == AboutSection.ABOUT) {
                        Text(
                            "元宝记账",
                            Modifier.padding(horizontal = 16.dp).semantics { heading() },
                            style = MaterialTheme.typography.headlineSmall,
                        )
                        Text("版本 ${BuildConfig.VERSION_NAME}", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        AboutLink(AboutSection.OPEN_SOURCE.title) { section = AboutSection.OPEN_SOURCE }
                    } else {
                        Text("Copyright 2026 PandaESA", Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
                        Text(
                            "Apache-2.0 适用于 PandaESA 有权授权的代码、构建脚本和文档。图标、开屏视觉素材和参考截图的授权另行确认。",
                            Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
                        )
                        AboutLink(AboutSection.LICENSE.title) { section = AboutSection.LICENSE }
                        AboutLink(AboutSection.NOTICES.title) { section = AboutSection.NOTICES }
                    }
                }
            }
        },
    )
}

@Composable
private fun AboutLink(title: String, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick),
    )
}

@Composable
private fun LicenseText(modifier: Modifier, asset: String) {
    val assets = LocalContext.current.assets
    var sections by remember(assets, asset) { mutableStateOf<Result<List<String>>?>(null) }
    LaunchedEffect(assets, asset) {
        sections = withContext(Dispatchers.IO) {
            try {
                val content = assets.open("licenses/$asset").bufferedReader().useLines { lines ->
                    // Fences in the bundled Markdown only delimit verbatim upstream notices.
                    lines.filterNot { it == "```text" || it == "```" }.joinToString("\n")
                }
                Result.success(content.trim().split(Regex("\\r?\\n[ \\t]*\\r?\\n")))
            } catch (error: IOException) {
                Result.failure(error)
            }
        }
    }
    val result = sections
    if (result == null || result.isFailure) {
        Text(
            if (result == null) "正在读取许可文本…" else "无法读取许可文本",
            modifier.padding(20.dp),
        )
        return
    }
    LazyColumn(
        modifier.semantics { contentDescription = "许可文本" },
        contentPadding = PaddingValues(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        items(result.getOrThrow()) { part ->
            if (part.startsWith("#") && '\n' !in part) {
                Text(
                    part.trimStart('#', ' '),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleMedium,
                )
            } else {
                SelectionContainer {
                    Text(part.trim(), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}
