package com.nanobot.android.feature.chat.ui

import android.animation.ValueAnimator
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp
import kotlin.math.sin

// 同一条支线的节点、连线与子代理图标使用一致的颜色。
private val TrajectoryBranchColors = listOf(Color(0xFFE7862D), Color(0xFF27838A), Color(0xFF7778AE), Color(0xFFC06C35))

internal fun trajectoryBranchColor(lane: Int): Color = TrajectoryBranchColors[lane % TrajectoryBranchColors.size]

/** 绘制与工具行同高的轨迹，详情换行或放大字体后，节点仍与标题对齐。 */
@Composable
internal fun ActivityTrajectoryRow(
    rowIndex: Int,
    rowReveal: State<Float>,
    nodeReveal: State<Float>,
    stemReveal: State<Float>,
    rowCount: Int,
    flow: State<Float>?,
    branchReveal: Map<String, State<Float>>,
    joins: Map<String, State<Float>>,
    stopped: Boolean,
    hasPrevious: Boolean,
    hasNext: Boolean,
    lane: Int,
    mergeLane: Int?,
    rails: List<TrajectoryRail>,
    hollow: Boolean = false,
    diamond: Boolean = false,
    running: Boolean,
    failed: Boolean,
    content: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val rail = colors.outlineVariant
    // 用固定语义色区分相邻的任务轨道，避免动态主题把几个分支映射为近似色。
    val branchColors = TrajectoryBranchColors
    val stoppedColor = if (colors.surface.red > 0.5f) Color(0xFFAD450B) else Color(0xFFFBCB89)
    fun TrajectoryRail.tint(): Color = when (outcome) {
        TrajectoryOutcome.Error -> colors.error
        TrajectoryOutcome.Stopped -> stoppedColor
        // 连续经过主线事件时，颜色仍取边自身的 lane，而非当前节点的 -1。
        else -> trajectoryBranchColor(this.lane)
    }
    val currentRail = rails.firstOrNull { it.lane == lane }
    val mergeRail = rails.firstOrNull { it.lane == mergeLane }
    val node = when {
        failed -> colors.error
        mergeRail != null -> mergeRail.tint()
        currentRail != null -> currentRail.tint()
        diamond -> branchColors.first()
        else -> colors.onSurfaceVariant
    }
    val pathMeasure = remember { PathMeasure() }
    val visiblePath = remember { Path() }
    Box(Modifier.fillMaxWidth()) {
        Box(Modifier.padding(start = 59.dp).graphicsLayer {
            // 正文只改透明度，行高和节点坐标在入场期间保持稳定。
            alpha = rowReveal.value
        }, content = { content() })
        Canvas(Modifier.matchParentSize()) {
            val spineX = 6.dp.toPx()
            val nodeY = minOf(19.dp.toPx(), size.height / 2f)
            val top = if (hasPrevious || rails.any { it.firstRow == rowIndex }) 0f else nodeY
            val bottom = when {
                hasNext || rails.isNotEmpty() -> size.height
                stopped -> minOf(size.height - 2.dp.toPx(), nodeY + 6.dp.toPx())
                else -> nodeY
            }
            val stroke = Stroke(1.5.dp.toPx(), cap = StrokeCap.Round)
            // 大批次复用四条可见支线，保证窄屏仍留足工具正文空间。
            fun laneX(index: Int) = if (index < 0) spineX else (16 + index % 4 * 10).dp.toPx()
            fun lanePath(
                x: Float, split: Boolean, merge: Boolean, endsAtNode: Boolean = false, join: Float = 1f,
            ) = Path().apply {
                moveTo(if (split) spineX else x, top)
                cubicTo(
                    if (split) spineX else x, top + (nodeY - top) * 0.6f,
                    x, nodeY - (nodeY - top) * 0.4f,
                    x, nodeY,
                )
                if (!endsAtNode) {
                    val endX = if (merge) x + (spineX - x) * join else x
                    cubicTo(
                        x, nodeY + (bottom - nodeY) * 0.4f,
                        endX, bottom - (bottom - nodeY) * 0.4f,
                        endX, bottom,
                    )
                }
            }
            // 路径按长度截取，从主线分叉点出发。动画结束后直接画整段，滚动时不重新测量。
            fun visibleSegment(path: Path, fraction: Float): Path {
                if (fraction >= 1f) return path
                pathMeasure.setPath(path, false)
                visiblePath.reset()
                pathMeasure.getSegment(0f, pathMeasure.length * fraction, visiblePath, true)
                return visiblePath
            }
            fun TrajectoryRail.progress(): Float =
                rowProgress(branchReveal[id]?.value ?: 1f, rowIndex)
            fun TrajectoryRail.forksHere(): Boolean = !inherited && firstRow == rowIndex
            fun TrajectoryRail.mergesHere(): Boolean = merges && lastRow == rowIndex

            val stemFraction = (stemReveal.value * rowCount - rowIndex).coerceIn(0f, 1f)
            if (bottom > top && stemFraction > 0f) {
                drawLine(
                    rail, Offset(spineX, top), Offset(spineX, top + (bottom - top) * stemFraction), stroke.width,
                )
            }
            val phase = flow?.value
            fun drawFlow(path: Path, tint: Color, center: Float) {
                // 同一分支的所有行共用光带位置。外层柔光与内层亮芯沿同一段曲线移动。
                val spread = 17.dp.toPx()
                drawPath(path, Brush.verticalGradient(
                    listOf(tint.copy(alpha = 0f), tint.copy(alpha = 0.40f), tint.copy(alpha = 0f)),
                    center - spread, center + spread,
                ), style = Stroke(4.dp.toPx(), cap = StrokeCap.Round))
                drawPath(path, Brush.verticalGradient(
                    listOf(tint.copy(alpha = 0f), tint, Color.White.copy(alpha = 0.88f), tint, tint.copy(alpha = 0f)),
                    center - spread * 0.78f, center + spread * 0.78f,
                ), style = Stroke(1.7.dp.toPx(), cap = StrokeCap.Round))
            }
            for (branch in rails.distinctBy { (it.lane % branchColors.size) to it.syncAtNode }) {
                val fraction = branch.progress()
                if (fraction > 0f) {
                    val branchX = laneX(branch.lane)
                    val join = joins[branch.id]?.value ?: 1f
                    val endsAtNode = branch.syncAtNode ||
                        branch.id.startsWith("parallel:") && !branch.merges && rowIndex == branch.lastRow
                    // 子代理结果落在节点中心，实时汇入的曲线从旧支线位置接回主线。
                    val path = if (branch.mergesHere() && branch.mergeAtNode) Path().apply {
                        val endX = branchX + (spineX - branchX) * join
                        moveTo(branchX, top)
                        cubicTo(branchX, top + (nodeY - top) * 0.6f, endX, nodeY * 0.82f, endX, nodeY)
                    } else lanePath(branchX, branch.forksHere(), branch.mergesHere(), endsAtNode, join)
                    val branchStroke = if (branch.inherited) {
                        Stroke(stroke.width, cap = StrokeCap.Round,
                            pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 2.5.dp.toPx())))
                    } else stroke
                    val color = branch.tint()
                    val segment = visibleSegment(path, fraction)
                    drawPath(segment, color.copy(alpha = 0.80f), style = branchStroke)
                    if (branch.outcome == TrajectoryOutcome.Open && phase != null) {
                        val offset = (phase + 1f - (branch.lane * 0.14f) % 1f) % 1f
                        val rows = branch.lastRow - branch.firstRow + 1
                        val head = offset * (rows + 0.8f) - 0.4f - (rowIndex - branch.firstRow)
                        drawFlow(segment, color, head * size.height)
                    }
                    if (branch.outcome == TrajectoryOutcome.Stopped && rowIndex == branch.lastRow && fraction >= 1f) {
                        val y = if (endsAtNode) nodeY else bottom - 2.dp.toPx()
                        drawLine(color, Offset(branchX - 3.dp.toPx(), y), Offset(branchX + 3.dp.toPx(), y), stroke.width)
                    }
                }
            }
            if (stopped && !hasNext && stemFraction >= 1f) {
                val y = minOf(size.height - 2.dp.toPx(), nodeY + 6.dp.toPx())
                drawLine(stoppedColor, Offset(spineX - 3.dp.toPx(), y), Offset(spineX + 3.dp.toPx(), y), stroke.width)
            }
            val x = laneX(lane)
            val nodeCenter = Offset(x, nodeY)
            val forks = currentRail?.forksHere() == true
            val merges = currentRail?.mergesHere() == true
            val fraction = currentRail?.progress() ?: stemFraction
            val reach = if (currentRail != null && fraction < 1f) {
                pathMeasure.setPath(lanePath(x, forks, merges, endsAtNode = true), false)
                val distance = pathMeasure.length
                pathMeasure.setPath(lanePath(x, forks, merges), false)
                if (pathMeasure.length > 0f) distance / pathMeasure.length else 0f
            } else 0f
            // 节点有独立入场曲线，仍需等线头真正抵达后才能显现。
            val arrival = if (currentRail == null || fraction >= 1f) 1f
                else ((fraction - reach) / 0.17f).coerceIn(0f, 1f)
            val bloom = nodeReveal.value * arrival
            if ((running || currentRail?.outcome == TrajectoryOutcome.Open) && phase != null && bloom > 0f) {
                if (currentRail == null) {
                    val center = top - 18.dp.toPx() + phase * (bottom - top + 36.dp.toPx())
                    drawFlow(visibleSegment(lanePath(x, false, false), fraction), node, center)
                }
                val pulse = sin(phase * Math.PI).toFloat()
                drawCircle(node.copy(alpha = 0.25f * pulse), (5f + 3f * pulse).dp.toPx(), nodeCenter)
            }
            if (bloom <= 0f) return@Canvas
            val radius = 3.dp.toPx() * (0.72f + 0.28f * bloom)
            val nodeColor = node.copy(alpha = node.alpha * bloom)
            when {
                mergeLane != null -> {
                    drawCircle(colors.surface, radius * 1.35f, nodeCenter)
                    drawCircle(nodeColor, radius * 1.35f, nodeCenter, style = stroke)
                    drawCircle(nodeColor, radius * 0.48f, nodeCenter)
                }
                diamond -> drawPath(Path().apply {
                    moveTo(x, nodeY - radius)
                    lineTo(x + radius, nodeY)
                    lineTo(x, nodeY + radius)
                    lineTo(x - radius, nodeY)
                    close()
                }, nodeColor)
                hollow -> {
                    drawCircle(colors.surface.copy(alpha = bloom), radius, nodeCenter)
                    drawCircle(nodeColor, radius, nodeCenter, style = stroke)
                }
                else -> drawCircle(nodeColor, radius, nodeCenter)
            }
        }
    }
}


/** 对齐上游 TrajectoryMiniGraph 的图形坐标，标题图标随分支、文件修改和执行状态切换。 */
@Composable
internal fun ActivityTrajectoryGlyph(
    hasBranches: Boolean,
    hasEdits: Boolean,
    active: Boolean,
    stopped: Boolean,
    errored: Boolean = false,
    haloColor: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
) {
    val colors = MaterialTheme.colorScheme
    val dark = colors.surface.red < 0.5f
    val accent = Color(if (dark) 0xFFF4A949 else 0xFFEF8E30)
    val highlight = Color(if (dark) 0xFFFFF3DF else 0xFFFBCB89)
    val stoppedColor = Color(if (dark) 0xFFFBCB89 else 0xFFAD450B)
    val errorColor = colors.error
    // 主干、分支与终点色严格对齐 WebUI TrajectoryMiniGraph：失败优先于停止与常态。
    val neutral = when {
        errored -> errorColor
        stopped -> stoppedColor
        else -> Color(if (dark) 0xFFB0AFB5 else 0xFF62626B)
    }
    val branch = when {
        errored -> errorColor
        stopped -> stoppedColor
        else -> accent
    }
    val endColor = if (errored) errorColor else accent
    // 只有仍在运行且既未停止也未报错时才播放流光和脉冲动画。
    val shimmerActive = active && !stopped && !errored
    val progress = if (shimmerActive && ValueAnimator.areAnimatorsEnabled()) {
        rememberInfiniteTransition(label = "trajectory glyph").animateFloat(
            0f, 1f, infiniteRepeatable(tween(1850, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f))),
            label = "trajectory glyph shimmer",
        )
    } else null
    val width = if (hasBranches) 26f else 22f
    Canvas(Modifier.size(width.dp, 16.dp)) {
        // 在 SVG 原坐标系绘制，用同一比例缩放线宽、端点和圆环，避免密度改变形状。
        scale(scale = size.height / 16f, pivot = Offset.Zero) {
            val branchedY = 10.5f
            val linearY = 8f
            val y = if (hasBranches) branchedY else linearY
            val leftX = if (hasBranches) 5.5f else 4.5f
            val endX = if (hasBranches) 20.5f else 18f
            val trunk = Path().apply {
                moveTo(if (hasBranches) 2.5f else 3f, y)
                lineTo(if (hasBranches) if (stopped) 21.5f else 23f else if (stopped) 18f else 19f, y)
            }
            val arc = Path().apply {
                moveTo(5.5f, branchedY)
                cubicTo(7.5f, branchedY, 8f, 4.5f, 10.5f, 4.5f)
                lineTo(15f, 4.5f)
                cubicTo(17.5f, 4.5f, 18f, branchedY, 20f, branchedY)
            }
            drawPath(trunk, neutral.copy(alpha = if (shimmerActive) 0.55f else 0.45f),
                style = Stroke(1.4f, cap = StrokeCap.Round))
            if (hasBranches) drawPath(arc, branch.copy(alpha = if (shimmerActive) 0.85f else 0.7f),
                style = Stroke(1.35f, cap = StrokeCap.Round))
            progress?.value?.let { phase ->
                val center = if (hasBranches) phase * 30f else -2f + phase * 28f
                val half = if (hasBranches) 7f else 6f
                drawPath(
                    if (hasBranches) arc else trunk,
                    Brush.horizontalGradient(
                        0f to accent.copy(alpha = 0f), 0.3f to accent.copy(alpha = 0.85f),
                        0.5f to highlight, 0.7f to accent.copy(alpha = 0.85f), 1f to accent.copy(alpha = 0f),
                        startX = center - half, endX = center + half,
                    ),
                    style = Stroke(1.55f, cap = StrokeCap.Round),
                )
                val pulse = sin(phase * Math.PI).toFloat()
                drawCircle(accent.copy(alpha = 0.52f * pulse), 2.3f * (1f + 0.9f * phase),
                    Offset(endX, y), style = Stroke(1.2f))
            }
            // 空心圆心与菱形外沿使用宿主容器底色，避免在聊天主画布上出现灰底穿帮。
            drawCircle(haloColor, 2f, Offset(leftX, y))
            drawCircle(neutral, 2f, Offset(leftX, y), style = Stroke(1.3f))
            when {
                hasBranches -> drawCircle(branch, 2f, Offset(12.75f, 4.5f))
                hasEdits -> {
                    fun diamond(radius: Float) = Path().apply {
                        moveTo(11.5f, 8f - radius)
                        lineTo(11.5f + radius, 8f)
                        lineTo(11.5f, 8f + radius)
                        lineTo(11.5f - radius, 8f)
                        close()
                    }
                    drawPath(diamond(4.1f), haloColor)
                    drawPath(diamond(2.9f), if (dark) accent else Color(0xFFC6681B))
                }
                else -> drawCircle(neutral.copy(alpha = 0.75f), 1.7f, Offset(11.5f, y))
            }
            when {
                stopped -> {
                    val x = if (hasBranches) 22f else 18.5f
                    drawLine(stoppedColor, Offset(x, y - 3.25f), Offset(x, y + 3.25f), 1.6f, StrokeCap.Round)
                }
                hasBranches -> {
                    drawCircle(haloColor, 2.2f, Offset(endX, y))
                    drawCircle(endColor, 2.2f, Offset(endX, y), style = Stroke(1.35f))
                    drawCircle(endColor, 1.05f, Offset(endX, y))
                }
                else -> drawCircle(endColor, 2.1f, Offset(endX, y))
            }
        }
    }
}
