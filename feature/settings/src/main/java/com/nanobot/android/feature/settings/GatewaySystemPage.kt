package com.nanobot.android.feature.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.nanobot.android.core.designsystem.NanobotStatusLabel
import com.nanobot.android.core.designsystem.NanobotStatusTone
import com.nanobot.android.core.network.GatewayServerAddressError
import com.nanobot.android.core.network.GatewayServerAddressResult
import com.nanobot.android.core.network.normalizeGatewayServerAddress

/** 将严格地址校验错误映射为 Settings 内可直接展示的说明。 */
internal fun gatewayAddressErrorLabel(error: GatewayServerAddressError): String = when (error) {
    GatewayServerAddressError.EMPTY -> "Enter a Gateway address."
    GatewayServerAddressError.MISSING_SCHEME -> "Include http:// or https://."
    GatewayServerAddressError.UNSUPPORTED_SCHEME -> "Only http:// and https:// are supported."
    GatewayServerAddressError.INVALID_URL -> "Enter a valid Gateway address."
    GatewayServerAddressError.MISSING_HOST -> "The Gateway address must include a host."
    GatewayServerAddressError.EMBEDDED_CREDENTIALS -> "Do not include credentials in the address."
    GatewayServerAddressError.QUERY_NOT_ALLOWED -> "Query parameters are not allowed."
    GatewayServerAddressError.FRAGMENT_NOT_ALLOWED -> "Fragments are not allowed."
}

/**
 * Settings Gateway Manage 的提交资格纯规则。
 *
 * 规则故意不比较当前地址：同一 URL 配合新的 Secret 仍是一次完整重配。Secret 只做空白判断，
 * 不 trim、不规范化，避免改变服务端定义的不透明凭据值。
 */
internal fun canSubmitGatewayReconfiguration(
    address: GatewayServerAddressResult,
    bootstrapSecret: String,
    submitting: Boolean,
): Boolean = address is GatewayServerAddressResult.Valid &&
    bootstrapSecret.isNotBlank() &&
    !submitting

/** Gateway 重配、连接状态与版本信息共用设置页的表单和状态组件。 */
@Composable
internal fun GatewaySystemPage(
    state: SettingsUiState,
    viewModel: SettingsViewModel,
    connectionStatus: String,
    networkAvailable: Boolean,
    gatewayEndpoint: String,
    onReconnect: () -> Unit,
    onReconfigureGateway: (serverUrl: String, bootstrapSecret: String) -> Unit,
    reconfigurationInProgress: Boolean,
    reconfigurationError: String?,
    reconfigurationSuccessGeneration: Long,
) {
    val payload = state.payload
    var serverUrl by rememberSaveable(gatewayEndpoint) { mutableStateOf(gatewayEndpoint) }
    // Bootstrap Secret 是一次性提交凭据，禁止使用 rememberSaveable。旋转屏幕或进程恢复后
    // 主动清空比把凭据写入 Bundle 更安全；地址不是秘密，可以保留编辑进度。
    var bootstrapSecret by remember { mutableStateOf("") }
    var editedSinceFailure by remember { mutableStateOf(false) }
    var editingGateway by rememberSaveable { mutableStateOf(reconfigurationInProgress) }
    var handledSuccess by rememberSaveable { mutableStateOf(reconfigurationSuccessGeneration) }
    val normalizedAddress = normalizeGatewayServerAddress(serverUrl)
    val addressError = (normalizedAddress as? GatewayServerAddressResult.Invalid)?.error
    val canSubmit = canSubmitGatewayReconfiguration(
        address = normalizedAddress,
        bootstrapSecret = bootstrapSecret,
        submitting = reconfigurationInProgress,
    )

    LaunchedEffect(reconfigurationSuccessGeneration, gatewayEndpoint) {
        if (handledSuccess != reconfigurationSuccessGeneration) {
            handledSuccess = reconfigurationSuccessGeneration
            // 成功代次而不是地址变化是唯一清空信号：同一 URL 换一整套配置同样属于成功重配。
            serverUrl = gatewayEndpoint
            bootstrapSecret = ""
            editedSinceFailure = false
            editingGateway = false
        }
    }

    val (connectionLabel, connectionTone) = gatewayConnectionPresentation(connectionStatus, networkAvailable)
    // 连接分组沿用首页的细线图标和中性分组底色。切换编辑态时，连接状态仍来自同一状态映射。
    val gatewayIcon = ImageVector.vectorResource(R.drawable.ic_settings_system)
    SettingsGroup(stringResource(R.string.settings_gateway_connection)) {
        if (editingGateway || reconfigurationInProgress) {
            SettingsRow(
                icon = gatewayIcon,
                title = gatewayEndpointLabel(
                    gatewayEndpoint = gatewayEndpoint,
                    emptyLabel = stringResource(R.string.settings_gateway_endpoint_unavailable),
                ),
                supportingStatus = connectionLabel to connectionTone,
                showChevron = false,
            )
            CardDivider()
            Column(
                modifier = Modifier.fillMaxWidth().padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    text = stringResource(R.string.settings_gateway_replace),
                    style = MaterialTheme.typography.titleMedium,
                )
                Text(
                    text = stringResource(R.string.settings_gateway_replace_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = {
                        serverUrl = it
                        editedSinceFailure = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !reconfigurationInProgress,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text(stringResource(R.string.settings_gateway_address)) },
                    supportingText = addressError?.let { error ->
                        { Text(gatewayAddressErrorLabel(error)) }
                    },
                    isError = addressError != null,
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                )
                OutlinedTextField(
                    value = bootstrapSecret,
                    onValueChange = {
                        bootstrapSecret = it
                        editedSinceFailure = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                    enabled = !reconfigurationInProgress,
                    shape = MaterialTheme.shapes.medium,
                    label = { Text(stringResource(R.string.settings_gateway_secret)) },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                )
                if (reconfigurationError != null && !editedSinceFailure) {
                    Text(
                        text = reconfigurationError,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // 编辑操作与常规对话框保持一致：取消在左、确认提交在右，避免全宽按钮上下堆叠。
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TextButton(
                        onClick = {
                            // 取消只清理未提交的值，保留已生效连接，并丢弃内存中的凭据。
                            editingGateway = false
                            serverUrl = gatewayEndpoint
                            bootstrapSecret = ""
                            editedSinceFailure = true
                        },
                        enabled = !reconfigurationInProgress,
                    ) { Text(stringResource(R.string.settings_cancel)) }
                    Button(
                        onClick = {
                            val valid = normalizedAddress as? GatewayServerAddressResult.Valid
                            if (valid != null && bootstrapSecret.isNotBlank()) {
                                editedSinceFailure = false
                                // Secret 是不透明值，只判断 blank，不 trim、不规范化、不写入 UI 状态。
                                onReconfigureGateway(valid.url, bootstrapSecret)
                            }
                        },
                        enabled = canSubmit,
                        shape = CircleShape,
                    ) {
                        if (reconfigurationInProgress) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(Modifier.size(8.dp))
                        }
                        Text(
                            stringResource(
                                if (reconfigurationInProgress) R.string.settings_gateway_validating
                                else R.string.settings_gateway_replace,
                            ),
                        )
                    }
                }
            }
        } else {
            // 非编辑态将地址/状态（左）与操作按钮（右）放在同一行，充分利用右侧空间。
            SettingsActionRow(
                leadingIcon = gatewayIcon,
                minHorizontalWidth = 360.dp,
                infoContent = {
                    Text(
                        text = gatewayEndpointLabel(
                            gatewayEndpoint = gatewayEndpoint,
                            emptyLabel = stringResource(R.string.settings_gateway_endpoint_unavailable),
                        ),
                        style = MaterialTheme.typography.titleMedium,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    // 与首页及宽窗导航一致，连接状态紧贴地址下方，用圆点和文字呈现。
                    NanobotStatusLabel(label = connectionLabel, tone = connectionTone, showContainer = false)
                    // 原因与处理方式放在连接信息旁，设备重新联网时 Transport 会按现有流程恢复连接。
                    if (!networkAvailable) {
                        Text(
                            text = stringResource(R.string.settings_connection_offline_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    if (reconfigurationSuccessGeneration > 0L) {
                        Text(
                            text = stringResource(R.string.settings_gateway_reconfigured),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
                actionContent = {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        if (networkAvailable && (
                                connectionTone == NanobotStatusTone.Error || connectionTone == NanobotStatusTone.Neutral
                            )
                        ) {
                            TextButton(onClick = onReconnect) {
                                Text(stringResource(R.string.settings_reconnect), color = MaterialTheme.colorScheme.onSurface)
                            }
                        }
                        // 用描边区分管理动作和旁边的重连文字，避免在分组上再叠一层填色底。
                        OutlinedButton(
                            onClick = { editingGateway = true },
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.onSurface),
                            shape = CircleShape,
                        ) {
                            Text(stringResource(R.string.settings_gateway_replace))
                        }
                    }
                },
            )
        }
    }

    // Gateway 版本检查从首页移到管理页；这与检查 Android 应用更新是两条独立路径。
    GroupSpacer(8.dp)
    SettingsGroup(stringResource(R.string.settings_about)) {
        val checkedVersion = state.versionCheck?.updateAvailable
        val version =
            checkedVersion?.currentVersion
                ?: payload?.version?.get("current")
                ?: payload?.version?.values?.firstOrNull()
                ?: "nanobot"
        val updateText = checkedVersion?.latestVersion?.let {
                stringResource(R.string.settings_update_available_version, it)
            }
        VersionCheckRow(
            version = version,
            updateText = updateText,
            checked = state.versionCheck != null,
            checking = "version" in state.pending,
            onCheckVersion = viewModel::checkVersion,
        )
    }
}
