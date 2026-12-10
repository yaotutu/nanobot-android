package com.nanobot.android.feature.chat.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.model.WorkspaceAccessMode
import com.nanobot.android.core.model.WorkspaceControls
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.withAccessMode
import com.nanobot.android.feature.chat.R

@Composable
internal fun WorkspaceAccessDialog(
    scope: WorkspaceScope,
    controls: WorkspaceControls?,
    disabled: Boolean,
    onChange: (WorkspaceScope) -> Unit,
    onDismiss: () -> Unit,
) {
    // 能力加载期间保持完全访问禁用；已选圆点始终以当前作用域为准。
    val canUseFullAccess = controls?.canUseFullAccess == true
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workspace_access_title)) },
        text = {
            Column(
                modifier = Modifier.selectableGroup(),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (mode in WorkspaceAccessMode.entries) {
                    val fullAccess = mode == WorkspaceAccessMode.FULL
                    val selected = scope.accessMode == mode
                    val enabled = !disabled && (!fullAccess || canUseFullAccess)
                    Surface(
                        modifier = Modifier.fillMaxWidth(),
                        shape = MaterialTheme.shapes.medium,
                        // 两种权限共享同一个选中底色，权限风险只通过说明和标题强调。
                        color = if (selected) MaterialTheme.colorScheme.secondaryContainer
                            else MaterialTheme.colorScheme.surface,
                        contentColor = if (selected) MaterialTheme.colorScheme.onSecondaryContainer
                            else MaterialTheme.colorScheme.onSurface,
                    ) {
                        Row(
                            modifier = Modifier
                                .selectable(
                                    selected = selected,
                                    enabled = enabled,
                                    role = Role.RadioButton,
                                    onClick = {
                                        // 重选当前项只关闭弹窗，不向 Gateway 重发已生效的设置。
                                        if (!selected) onChange(scope.withAccessMode(mode))
                                        onDismiss()
                                    },
                                )
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            // 整行负责点击和 TalkBack 单选语义，圆点同层显示选中状态且不重复接收焦点。
                            RadioButton(selected = selected, enabled = enabled, onClick = null)
                            Column {
                                Text(
                                    text = stringResource(
                                        if (fullAccess) R.string.workspace_access_full
                                        else R.string.workspace_access_default,
                                    ),
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (fullAccess && enabled && !selected) NanobotThemeDefaults.statusColors.warning
                                        else LocalContentColor.current,
                                )
                                Text(
                                    text = stringResource(
                                        if (fullAccess) R.string.workspace_access_full_description
                                        else R.string.workspace_access_default_description,
                                    ),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
