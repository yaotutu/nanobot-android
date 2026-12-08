package com.nanobot.android.feature.chat.media

import com.nanobot.android.feature.chat.R
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.nanobot.android.core.designsystem.supportsNanobotPanes

/**
 * 全文阅读在独立窗口中接收文本选择手势。窄窗给正文完整的阅读高度，宽窗限制行长；
 * 标题栏始终固定，用户可以从滚动中的任意位置返回原消息。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun MessageReader(
    title: String,
    content: String,
    onDismiss: () -> Unit,
    isCode: Boolean = false,
) {
    val configuration = LocalConfiguration.current
    val wide = supportsNanobotPanes(
        configuration.screenWidthDp.toFloat(),
        configuration.screenHeightDp.toFloat(),
        minimumWidthDp = 600f,
    )
    // 流式消息继续在时间线更新。一次阅读内固定文本，避免字词追加使已有选区移动。
    val readingText = remember { content }
    val scrollState = rememberScrollState()
    val codeScrollState = rememberScrollState()
    val header: @Composable () -> Unit = {
        TopAppBar(
            title = { Text(title) },
            navigationIcon = {
                IconButton(onClick = onDismiss) {
                    Icon(
                        imageVector = if (wide) Icons.Rounded.Close else Icons.AutoMirrored.Rounded.ArrowBack,
                        contentDescription = stringResource(if (wide) R.string.close else R.string.conversation_back),
                    )
                }
            },
            // 对话窗口由平台保留系统栏空间，避免标题栏内重复叠加顶部 inset。
            windowInsets = androidx.compose.foundation.layout.WindowInsets(0, 0, 0, 0),
            colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.surface),
        )
    }
    val body: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier.verticalScroll(scrollState).padding(horizontal = 24.dp, vertical = 20.dp)) {
            Text(
                text = stringResource(R.string.message_reader_selection_hint),
                modifier = Modifier.padding(bottom = 16.dp),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            // 原生工具栏只复制正文选区，提示、关闭按钮和代码行号都在选区外。
            SelectionContainer {
                Text(
                    text = readingText,
                    modifier = if (isCode) Modifier.horizontalScroll(codeScrollState) else Modifier.fillMaxWidth(),
                    style = MaterialTheme.typography.bodyLarge,
                    fontFamily = if (isCode) FontFamily.Monospace else null,
                    softWrap = !isCode,
                )
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = wide),
    ) {
        if (wide) {
            Surface(
                modifier = Modifier.padding(24.dp).widthIn(max = 640.dp).fillMaxWidth(),
                shape = MaterialTheme.shapes.extraLarge,
                color = MaterialTheme.colorScheme.surface,
                // 用阴影区分窗口，标题栏和正文沿用同一 surface 色。
                shadowElevation = 6.dp,
            ) {
                Column(Modifier.heightIn(max = 560.dp)) {
                    header()
                    HorizontalDivider()
                    body(Modifier.fillMaxWidth().weight(1f, fill = false))
                }
            }
        } else {
            Scaffold(
                modifier = Modifier.fillMaxSize(),
                containerColor = MaterialTheme.colorScheme.surface,
                topBar = header,
            ) { insets ->
                body(Modifier.fillMaxSize().padding(insets))
            }
        }
    }
}
