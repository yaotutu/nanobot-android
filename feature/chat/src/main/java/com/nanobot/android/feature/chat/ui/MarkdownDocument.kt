package com.nanobot.android.feature.chat.ui

import com.nanobot.android.core.designsystem.NanobotMotion
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.feature.chat.R
import com.nanobot.android.feature.chat.media.MessageReader
import com.nanobot.android.feature.chat.timeline.MessageAction
import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckBox
import androidx.compose.material.icons.rounded.CheckBoxOutlineBlank
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import coil.compose.AsyncImage
import kotlinx.coroutines.delay

/** 受控的 Markdown 块模型；只覆盖聊天正文已确认的首阶段能力，不执行 HTML 或脚本。 */
internal sealed interface MarkdownBlock {
    data class Heading(val level: Int, val text: String) : MarkdownBlock
    data class Paragraph(val text: String) : MarkdownBlock
    data class Quote(val text: String) : MarkdownBlock
    data class ListItem(
        val text: String,
        val orderedIndex: Int? = null,
        val checked: Boolean? = null,
    ) : MarkdownBlock
    data class Code(val language: String?, val content: String, val closed: Boolean) : MarkdownBlock
    data class Table(val headers: List<String>, val rows: List<List<String>>) : MarkdownBlock
    data class Image(val alt: String, val url: String) : MarkdownBlock
    data object Divider : MarkdownBlock
}

/**
 * 行级解析器故意保持纯函数：流式正文可能停在未闭合代码围栏、链接或强调符号中，解析失败时必须
 * 把原文降级成普通文本，而不是抛异常或让整个 Assistant 正文空白。
 */
internal fun parseMarkdownBlocks(markdown: String): List<MarkdownBlock> {
    if (markdown.isBlank()) return emptyList()
    val lines = markdown.replace("\r\n", "\n").replace('\r', '\n').split('\n')
    val result = mutableListOf<MarkdownBlock>()
    var index = 0

    while (index < lines.size) {
        val line = lines[index]
        if (line.isBlank()) {
            index += 1
            continue
        }

        val fence = Regex("^\\s*```\\s*([A-Za-z0-9_+.#-]*)\\s*$").matchEntire(line)
        if (fence != null) {
            val language = fence.groupValues[1].ifBlank { null }
            val code = mutableListOf<String>()
            index += 1
            var closed = false
            while (index < lines.size) {
                if (Regex("^\\s*```\\s*$").matches(lines[index])) {
                    closed = true
                    index += 1
                    break
                }
                code += lines[index]
                index += 1
            }
            result += MarkdownBlock.Code(language, code.joinToString("\n"), closed)
            continue
        }

        val image = Regex("^\\s*!\\[([^]]*)]\\(([^)\\s]+)(?:\\s+\"[^\"]*\")?\\)\\s*$").matchEntire(line)
        if (image != null) {
            result += MarkdownBlock.Image(image.groupValues[1], image.groupValues[2])
            index += 1
            continue
        }

        val heading = Regex("^(#{1,6})\\s+(.+)$").matchEntire(line)
        if (heading != null) {
            result += MarkdownBlock.Heading(heading.groupValues[1].length, heading.groupValues[2].trim())
            index += 1
            continue
        }

        if (Regex("^\\s*(?:---+|___+|\\*\\*\\*+)\\s*$").matches(line)) {
            result += MarkdownBlock.Divider
            index += 1
            continue
        }

        if (line.trimStart().startsWith(">")) {
            val quoteLines = mutableListOf<String>()
            while (index < lines.size && lines[index].trimStart().startsWith(">")) {
                quoteLines += lines[index].trimStart().removePrefix(">").removePrefix(" ")
                index += 1
            }
            result += MarkdownBlock.Quote(quoteLines.joinToString("\n"))
            continue
        }

        if (index + 1 < lines.size && isTableSeparator(lines[index + 1]) && line.contains('|')) {
            val headers = splitTableRow(line)
            val rows = mutableListOf<List<String>>()
            index += 2
            while (index < lines.size && lines[index].contains('|') && lines[index].isNotBlank()) {
                rows += splitTableRow(lines[index])
                index += 1
            }
            result += MarkdownBlock.Table(headers, rows)
            continue
        }

        val list = parseListLine(line)
        if (list != null) {
            result += list
            index += 1
            continue
        }

        val paragraph = mutableListOf(line)
        index += 1
        while (index < lines.size && lines[index].isNotBlank() && !startsMarkdownBlock(lines, index)) {
            paragraph += lines[index]
            index += 1
        }
        result += MarkdownBlock.Paragraph(paragraph.joinToString("\n"))
    }
    return result
}

private fun startsMarkdownBlock(lines: List<String>, index: Int): Boolean {
    val line = lines[index]
    return Regex("^\\s*```").containsMatchIn(line) ||
        Regex("^(#{1,6})\\s+").containsMatchIn(line) ||
        line.trimStart().startsWith(">") ||
        parseListLine(line) != null ||
        Regex("^\\s*!\\[[^]]*]\\([^)]+\\)\\s*$").matches(line) ||
        Regex("^\\s*(?:---+|___+|\\*\\*\\*+)\\s*$").matches(line) ||
        (index + 1 < lines.size && line.contains('|') && isTableSeparator(lines[index + 1]))
}

private fun parseListLine(line: String): MarkdownBlock.ListItem? {
    val match = Regex("^\\s*(?:(\\d+)\\.|[-+*])\\s+(.+)$").matchEntire(line) ?: return null
    var text = match.groupValues[2]
    val task = Regex("^\\[([ xX])]\\s*(.*)$").matchEntire(text)
    val checked = task?.groupValues?.get(1)?.equals("x", ignoreCase = true)
    if (task != null) text = task.groupValues[2]
    return MarkdownBlock.ListItem(
        text = text,
        orderedIndex = match.groupValues[1].toIntOrNull(),
        checked = if (task == null) null else checked,
    )
}

private fun isTableSeparator(line: String): Boolean {
    val cells = splitTableRow(line)
    return cells.isNotEmpty() && cells.all { Regex("^:?-{3,}:?$").matches(it.trim()) }
}

private fun splitTableRow(line: String): List<String> =
    line.trim().removePrefix("|").removeSuffix("|").split('|').map(String::trim)

/** Assistant 正文的文档式渲染入口。 */
@Composable
internal fun MarkdownDocument(
    markdown: String,
    resolveUrl: (String) -> String,
    modifier: Modifier = Modifier,
) {
    val blocks = remember(markdown) { parseMarkdownBlocks(markdown) }
    val spacing = NanobotThemeDefaults.spacing
    Column(modifier = modifier.fillMaxWidth()) {
        blocks.forEachIndexed { index, block ->
            if (index > 0) {
                // 连续条目在视觉上属于同一组，章节的留白主要放在标题上方，标题紧跟所属正文。
                // 只改变块之间的距离，流式解析和块顺序仍遵循原有规则。
                val previous = blocks[index - 1]
                Spacer(Modifier.height(when {
                    block is MarkdownBlock.Heading -> spacing.lg
                    previous is MarkdownBlock.Heading -> spacing.xs
                    block is MarkdownBlock.ListItem && previous is MarkdownBlock.ListItem -> spacing.xxs
                    else -> spacing.sm
                }))
            }
            when (block) {
                is MarkdownBlock.Heading -> MarkdownHeading(block)
                is MarkdownBlock.Paragraph -> MarkdownText(block.text)
                is MarkdownBlock.Quote -> MarkdownQuote(block.text)
                is MarkdownBlock.ListItem -> MarkdownListItem(block)
                is MarkdownBlock.Code -> MarkdownCodeBlock(block)
                is MarkdownBlock.Table -> MarkdownTable(block)
                is MarkdownBlock.Image -> MarkdownImage(block, resolveUrl(block.url))
                MarkdownBlock.Divider ->
                    androidx.compose.material3.HorizontalDivider(
                        color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.72f),
                        modifier = Modifier.padding(vertical = 6.dp),
                    )
            }
        }
    }
}

@Composable
private fun MarkdownHeading(block: MarkdownBlock.Heading, modifier: Modifier = Modifier) {
    // Markdown 标题属于单条 Assistant 消息的内部结构，视觉权重必须低于页面标题；因此这里使用
    // 聊天阅读场景专属的紧凑尺度，而不是直接照搬 Material 的 headline 尺寸。H1/H2 适度收敛后，
    // 长中文标题在手机窄屏上更不容易产生突兀断行，同时仍通过字号和 SemiBold 保留文档层级。
    val style =
        when (block.level) {
            1 -> MaterialTheme.typography.headlineSmall.copy(fontSize = 21.sp, lineHeight = 29.sp)
            2 -> MaterialTheme.typography.titleLarge.copy(fontSize = 19.sp, lineHeight = 27.sp)
            3 -> MaterialTheme.typography.titleMedium.copy(fontSize = 17.sp, lineHeight = 25.sp)
            else -> MaterialTheme.typography.titleMedium.copy(fontSize = 16.sp, lineHeight = 24.sp)
        }.copy(letterSpacing = 0.sp)
    Text(
        text = inlineMarkdown(block.text),
        // 读屏可沿真实 Markdown 标题导航长回答，标题文本仍可以包含行内链接和强调。
        modifier = modifier.semantics { heading() },
        color = MaterialTheme.colorScheme.onSurface,
        style = style,
        fontWeight = FontWeight.SemiBold,
    )
}

/** Assistant 正文专用排版：略小于通用 bodyLarge，并取消对中文显得松散的 0.5sp 字距。 */
@Composable
private fun markdownBodyTextStyle() =
    MaterialTheme.typography.bodyLarge.copy(
        fontSize = 15.sp,
        lineHeight = 24.sp,
        letterSpacing = 0.sp,
    )

@Composable
private fun MarkdownText(text: String) {
    Text(
        text = inlineMarkdown(text),
        color = MaterialTheme.colorScheme.onSurface,
        style = markdownBodyTextStyle(),
    )
}

@Composable
private fun MarkdownQuote(text: String) {
    // 以换行后的正文高度测量引线，窄窗和大字体下也能标出完整引用范围。
    Row(modifier = Modifier.height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(
            modifier =
                Modifier.width(3.dp)
                    .fillMaxHeight()
                    // 引用块竖线沿用 WebUI 中性边框色，避免随炭黑/近白主色显得生硬或反黑/反白。
                    .background(MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(2.dp))
        )
        Text(
            text = inlineMarkdown(text),
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            style = markdownBodyTextStyle(),
            fontStyle = FontStyle.Italic,
        )
    }
}

@Composable
private fun MarkdownListItem(block: MarkdownBlock.ListItem) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Top,
    ) {
        // 使用固定宽度的标记列，让无序、序号和任务列表的正文起点一致；长列表会比旧版
        // 每行标记自然宽度不同的排法更整齐。
        Box(modifier = Modifier.width(22.dp), contentAlignment = Alignment.TopStart) {
            when {
                block.checked != null ->
                    Icon(
                        imageVector =
                            if (block.checked) Icons.Rounded.CheckBox
                            else Icons.Rounded.CheckBoxOutlineBlank,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                block.orderedIndex != null ->
                    Text(
                        text = "${block.orderedIndex}.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = markdownBodyTextStyle(),
                    )
                else ->
                    Text(
                        text = "•",
                        color = MaterialTheme.colorScheme.outline,
                        style = markdownBodyTextStyle(),
                    )
            }
        }
        Text(
            text = inlineMarkdown(block.text),
            modifier = Modifier.weight(1f),
            color = MaterialTheme.colorScheme.onSurface,
            style = markdownBodyTextStyle(),
        )
    }
}

/**
 * 对齐 WebUI MorphCopyIcon 的带状态反馈复制按钮。
 *
 * 点击后立即切为翠绿 `✓` 并在 1600ms 后自动复位；供代码块右上角与回复底部共用。
 */
@Composable
internal fun CopyFeedbackIconButton(
    onCopy: () -> Boolean,
    modifier: Modifier = Modifier,
    iconSize: Dp = 17.dp,
    tint: Color = MaterialTheme.colorScheme.onSurfaceVariant,
) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) {
            delay(1600L)
            copied = false
        }
    }
    IconButton(
        onClick = {
            // 仅在系统接受写入时显示成功，剪贴板不可用时保留原操作状态。
            if (onCopy()) copied = true
        },
        modifier = modifier,
    ) {
        val statusColors = NanobotThemeDefaults.statusColors
        AnimatedContent(
            targetState = copied,
            transitionSpec = {
                (fadeIn(NanobotMotion.effectsFast()) + scaleIn(
                    animationSpec = NanobotMotion.spatialFast(),
                    initialScale = 0.72f,
                )) togetherWith (fadeOut(NanobotMotion.effectsFast()) + scaleOut(
                    animationSpec = NanobotMotion.spatialFast(),
                    targetScale = 0.72f,
                ))
            },
            label = "copy-feedback-icon",
        ) { isCopied ->
            Icon(
                imageVector = if (isCopied) Icons.Rounded.Check else Icons.Rounded.ContentCopy,
                contentDescription = stringResource(if (isCopied) R.string.copied else R.string.copy),
                modifier = Modifier.size(iconSize),
                tint = if (isCopied) statusColors.success else tint,
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun MarkdownCodeBlock(block: MarkdownBlock.Code) {
    val context = LocalContext.current
    val clipboard = remember(context) { context.getSystemService(ClipboardManager::class.java) }
    val copyCode = {
        clipboard?.let { manager ->
            // 即使当前只展示了预览，复制入口和长按菜单也始终使用完整原文。
            runCatching { manager.setPrimaryClip(ClipData.newPlainText("code", block.content)) }.isSuccess
        } ?: false
    }
    val contentColors = NanobotThemeDefaults.contentColors
    val lines = remember(block.content) { block.content.lines() }
    var expanded by rememberSaveable(block.content) { mutableStateOf(lines.size <= 18) }
    var menuOpen by remember(block.content) { mutableStateOf(false) }
    val menuAnchor = remember(block.content) { MessageMenuAnchor() }
    var detailOpen by rememberSaveable(block.content) { mutableStateOf(false) }
    val visibleLines = if (expanded) lines else lines.take(18)
    val visibleContent = visibleLines.joinToString("\n")
    val highlightedCode = remember(visibleContent, block.language, contentColors) {
        highlightCodeSyntax(visibleContent, block.language, contentColors)
    }
    val languageLabel = block.language?.trim()?.lowercase()?.takeIf(String::isNotBlank)
        ?: stringResource(R.string.markdown_code)
    val codeTextStyle =
        MaterialTheme.typography.bodyMedium.copy(
            fontFamily = FontFamily.Monospace,
            fontSize = 13.5.sp,
            lineHeight = 20.sp,
            letterSpacing = 0.sp,
        )

    Box {
        Surface(
            modifier =
                Modifier.fillMaxWidth().let(menuAnchor::track).combinedClickable(
                    onClick = {},
                    onLongClick = {
                        menuAnchor.capture()
                        menuOpen = true
                    },
                ),
            // 代码底面比用户气泡轻一阶，长文中仍能辨认边界；保留横向滚动以维持代码缩进。
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.55f),
            ),
        ) {
            Column {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = languageLabel,
                        // 长语言标签先省略，避免把流式状态与复制按钮挤出窄屏。
                        modifier = Modifier.weight(1f).padding(end = 8.dp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        style = MaterialTheme.typography.labelMedium,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (!block.closed) {
                            Text(
                                text = stringResource(R.string.markdown_streaming_code),
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                        // 复制后切为翠绿 ✓ 反馈，与 WebUI CodeBlock MorphCopyIcon 体验保持一致。
                        CopyFeedbackIconButton(
                            onCopy = copyCode,
                            modifier = Modifier.size(NanobotThemeDefaults.spacing.touchTarget),
                            iconSize = 17.dp,
                        )
                    }
                }
                Box(
                    modifier =
                        Modifier.fillMaxWidth()
                            .horizontalScroll(rememberScrollState())
                            .padding(start = 16.dp, end = 16.dp, top = 2.dp, bottom = 14.dp),
                ) {
                    Text(
                        text = highlightedCode,
                        color = MaterialTheme.colorScheme.onSurface,
                        style = codeTextStyle,
                        softWrap = false,
                    )
                }
                if (lines.size > 18) {
                    TextButton(
                        onClick = { expanded = !expanded },
                        modifier = Modifier.padding(start = 8.dp, bottom = 4.dp),
                    ) {
                        Text(
                            if (expanded) stringResource(R.string.collapse)
                            else stringResource(R.string.expand)
                        )
                    }
                }
            }
        }
        MessageActionsMenu(
            expanded = menuOpen,
            anchor = menuAnchor,
            actions = listOf(MessageAction.COPY, MessageAction.VIEW),
            onDismiss = { menuOpen = false },
            onAction = { action ->
                menuOpen = false
                when (action) {
                    MessageAction.COPY -> copyCode()
                    MessageAction.VIEW -> detailOpen = true
                    else -> Unit
                }
            },
        )
    }

    if (detailOpen) {
        // 代码全文与消息全文共用原生选区，使用原始代码内容，复制时不会带上行号。
        MessageReader(
            title = languageLabel,
            content = block.content,
            onDismiss = { detailOpen = false },
            isCode = true,
        )
    }
}

@Composable
private fun MarkdownTable(block: MarkdownBlock.Table) {
    val rows = (listOf(block.headers) + block.rows).map { row -> row.map { inlineMarkdown(it) } }
    val cellStyle = MaterialTheme.typography.bodySmall
    val density = LocalDensity.current
    val measurer = rememberTextMeasurer()
    val cellPadding = 8.dp
    val columnWidths = remember(rows, cellStyle, density, measurer) {
        List(rows.maxOf { it.size }) { columnIndex ->
            // 按整列最宽的单元格确定宽度，表头用实际的半粗字重参与测量。
            // 上限约束作用于文本区，超过上限的路径或段落仍留在本列换行。
            with(density) {
                val maxTextWidth = (220.dp - cellPadding * 2).roundToPx()
                val maxCellWidth = rows.mapIndexedNotNull { rowIndex, row ->
                    row.getOrNull(columnIndex)?.let { cell ->
                        measurer.measure(
                            text = cell,
                            style = cellStyle.copy(
                                fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal,
                            ),
                            softWrap = false,
                            maxLines = 1,
                            constraints = Constraints(maxWidth = maxTextWidth),
                        ).size.width
                    }
                }.maxOrNull() ?: 0
                (maxCellWidth.toDp() + cellPadding * 2).coerceIn(112.dp, 220.dp)
            }
        }
    }
    Surface(
        modifier = Modifier.fillMaxWidth(),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        shape = MaterialTheme.shapes.medium,
    ) {
        Column(modifier = Modifier.horizontalScroll(rememberScrollState()).padding(8.dp)) {
            rows.forEachIndexed { rowIndex, row ->
                Row {
                    // 缺少尾部单元格的历史行仍保留对应列宽，分隔线与表格共享滚动区域。
                    columnWidths.forEachIndexed { columnIndex, width ->
                        Text(
                            text = row.getOrNull(columnIndex) ?: AnnotatedString(""),
                            modifier = Modifier.width(width).padding(cellPadding),
                            color = MaterialTheme.colorScheme.onSurface,
                            style = cellStyle,
                            fontWeight = if (rowIndex == 0) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
                if (rowIndex == 0) {
                    androidx.compose.material3.HorizontalDivider(
                        modifier = Modifier.width(columnWidths.fold(0.dp) { total, width -> total + width }),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun MarkdownImage(block: MarkdownBlock.Image, resolvedUrl: String) {
    var previewOpen by rememberSaveable(resolvedUrl) { mutableStateOf(false) }
    var failed by remember(resolvedUrl) { mutableStateOf(false) }
    Surface(
        modifier = Modifier.fillMaxWidth().heightIn(max = 360.dp).clip(MaterialTheme.shapes.medium),
        color = MaterialTheme.colorScheme.surfaceVariant,
        onClick = { if (!failed) previewOpen = true },
    ) {
        if (failed) {
            Box(modifier = Modifier.fillMaxWidth().heightIn(min = 120.dp), contentAlignment = Alignment.Center) {
                Text(
                    text = block.alt.ifBlank { stringResource(R.string.media_image_load_failed) },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            AsyncImage(
                model = resolvedUrl,
                contentDescription = block.alt,
                modifier = Modifier.fillMaxWidth(),
                contentScale = ContentScale.FillWidth,
                onError = { failed = true },
            )
        }
    }
    if (previewOpen) {
        Dialog(
            onDismissRequest = { previewOpen = false },
            properties = DialogProperties(usePlatformDefaultWidth = false),
        ) {
            Box(modifier = Modifier.fillMaxSize().background(Color.Black)) {
                AsyncImage(
                    model = resolvedUrl,
                    contentDescription = block.alt,
                    modifier = Modifier.fillMaxSize().padding(16.dp),
                    contentScale = ContentScale.Fit,
                )
                IconButton(
                    onClick = { previewOpen = false },
                    modifier = Modifier.align(Alignment.TopEnd).padding(12.dp),
                ) {
                    Icon(Icons.Rounded.Close, contentDescription = stringResource(R.string.close), tint = Color.White)
                }
            }
        }
    }
}

/**
 * 小型行内解析器。每个规则只有在找到成对结束标记时才应用样式；流式阶段的未闭合标记原样显示，
 * 因而不会因半个 `**`、反引号或链接而闪烁。HTML 始终只是普通文本。
 */
@Composable
internal fun inlineMarkdown(text: String, styled: Boolean = true): AnnotatedString {
    // 链接复用 WebUI `--content-link` 青绿色（#207781 / #91D6DE），确保主色切为炭黑/近白后仍保持清晰可识别。
    val linkColor = NanobotThemeDefaults.contentColors.link
    val codeBackground = MaterialTheme.colorScheme.surfaceContainerHighest
    return remember(text, styled, linkColor, codeBackground) {
        buildAnnotatedString {
            var cursor = 0
            while (cursor < text.length) {
                val token = nextInlineToken(text, cursor)
                if (token == null) {
                    append(text.substring(cursor))
                    break
                }
                if (token.start > cursor) append(text.substring(cursor, token.start))
                // 折叠预览只取已解析的文字，不建立样式或链接，整行仍只响应展开操作。
                if (!styled) {
                    append(token.content)
                    cursor = token.end
                    continue
                }
                when (token.kind) {
                    InlineKind.BOLD -> pushStyle(SpanStyle(fontWeight = FontWeight.Bold))
                    InlineKind.ITALIC -> pushStyle(SpanStyle(fontStyle = FontStyle.Italic))
                    InlineKind.STRIKE -> pushStyle(SpanStyle(textDecoration = TextDecoration.LineThrough))
                    InlineKind.CODE ->
                        pushStyle(
                            SpanStyle(
                                fontFamily = FontFamily.Monospace,
                                background = codeBackground,
                            )
                        )
                    InlineKind.LINK -> Unit
                }
                if (token.kind == InlineKind.LINK && token.url != null) {
                    pushLink(LinkAnnotation.Url(token.url))
                    pushStyle(SpanStyle(color = linkColor, textDecoration = TextDecoration.Underline))
                    append(token.content)
                    pop()
                    pop()
                } else {
                    append(token.content)
                    pop()
                }
                cursor = token.end
            }
        }
    }
}

private enum class InlineKind { BOLD, ITALIC, STRIKE, CODE, LINK }
private data class InlineToken(
    val start: Int,
    val end: Int,
    val content: String,
    val kind: InlineKind,
    val url: String? = null,
)

private fun nextInlineToken(text: String, from: Int): InlineToken? {
    val candidates = mutableListOf<InlineToken>()
    fun paired(marker: String, kind: InlineKind) {
        val start = text.indexOf(marker, from)
        if (start < 0) return
        val endMarker = text.indexOf(marker, start + marker.length)
        if (endMarker <= start + marker.length) return
        candidates +=
            InlineToken(
                start = start,
                end = endMarker + marker.length,
                content = text.substring(start + marker.length, endMarker),
                kind = kind,
            )
    }
    paired("**", InlineKind.BOLD)
    paired("~~", InlineKind.STRIKE)
    paired("`", InlineKind.CODE)
    paired("*", InlineKind.ITALIC)

    val link = Regex("\\[([^]]+)]\\(([^)\\s]+)\\)").find(text, from)
    if (link != null) {
        candidates +=
            InlineToken(
                start = link.range.first,
                end = link.range.last + 1,
                content = link.groupValues[1],
                kind = InlineKind.LINK,
                url = link.groupValues[2],
            )
    }
    return candidates.minByOrNull(InlineToken::start)
}
