package com.nanobot.android.standby

import androidx.compose.foundation.layout.Box
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import kotlinx.coroutines.delay

/** Debug 预览仅改变渲染动作。操作麦克风后由会话状态接管，避免预览伪造业务进度。 */
@Composable
internal fun StandbyMotionPreview(
    motion: StandbyMotion?,
    active: Boolean,
    onMotionChange: (StandbyMotion?) -> Unit,
    modifier: Modifier = Modifier,
) {
    var expanded by remember { mutableStateOf(false) }
    var playing by remember { mutableStateOf(false) }

    LaunchedEffect(playing, active) {
        if (!playing) return@LaunchedEffect
        if (!active) {
            playing = false
            onMotionChange(null)
            return@LaunchedEffect
        }
        // 按参考列表顺序走完一遍，取消轮播会取消挂起的 delay，
        // 不会再用旧的自动动作覆盖刚手动选中的表情。
        for (action in StandbyMotion.entries) {
            onMotionChange(action)
            delay(2_500)
        }
        playing = false
        onMotionChange(null)
    }

    Box(modifier) {
        TextButton(enabled = active, onClick = { expanded = true }) {
            Text(
                text = motion?.name ?: "动画预览",
                color = Color(0xFFFFC484),
            )
        }
        DropdownMenu(expanded = expanded && active, onDismissRequest = { expanded = false }) {
            DropdownMenuItem(text = { Text("跟随会话") }, onClick = {
                expanded = false
                playing = false
                onMotionChange(null)
            })
            DropdownMenuItem(text = { Text("播放全部") }, onClick = {
                expanded = false
                playing = true
            })
            for (action in StandbyMotion.entries) {
                DropdownMenuItem(text = { Text(action.name) }, onClick = {
                    expanded = false
                    playing = false
                    onMotionChange(action)
                })
            }
        }
    }
}
