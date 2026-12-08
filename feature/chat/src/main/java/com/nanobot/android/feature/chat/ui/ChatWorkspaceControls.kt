package com.nanobot.android.feature.chat.ui

import com.nanobot.android.feature.chat.R
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotThemeDefaults
import com.nanobot.android.core.model.WorkspaceAccessMode
import com.nanobot.android.core.model.WorkspaceControls
import com.nanobot.android.core.model.WorkspaceScope
import com.nanobot.android.core.model.withAccessMode

@Composable
internal fun WorkspaceAccessDialog(
    scope: WorkspaceScope,
    controls: WorkspaceControls?,
    disabled: Boolean,
    onChange: (WorkspaceScope) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.workspace_access_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Surface(
                    onClick = {
                        onChange(scope.withAccessMode(WorkspaceAccessMode.RESTRICTED))
                        onDismiss()
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !disabled,
                    color =
                        if (scope.accessMode == WorkspaceAccessMode.RESTRICTED) {
                            MaterialTheme.colorScheme.secondaryContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            stringResource(R.string.workspace_access_default),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Text(
                            stringResource(R.string.workspace_access_default_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Surface(
                    onClick = {
                        if (controls?.canUseFullAccess != false) {
                            onChange(scope.withAccessMode(WorkspaceAccessMode.FULL))
                            onDismiss()
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !disabled && controls?.canUseFullAccess != false,
                    color =
                        if (scope.accessMode == WorkspaceAccessMode.FULL) {
                            NanobotThemeDefaults.statusColors.warningContainer
                        } else {
                            MaterialTheme.colorScheme.surface
                        },
                    shape = MaterialTheme.shapes.medium,
                ) {
                    Column(Modifier.padding(12.dp)) {
                        Text(
                            stringResource(R.string.workspace_access_full),
                            style = MaterialTheme.typography.labelLarge,
                            color =
                                if (scope.accessMode == WorkspaceAccessMode.FULL) {
                                    NanobotThemeDefaults.statusColors.onWarningContainer
                                } else {
                                    NanobotThemeDefaults.statusColors.warning
                                },
                        )
                        Text(
                            stringResource(R.string.workspace_access_full_description),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}
