package com.mihomo.tproxy.ui

import android.graphics.Matrix
import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Code
import androidx.compose.material.icons.rounded.DeleteOutline
import androidx.compose.material.icons.rounded.Hub
import androidx.compose.material.icons.rounded.Language
import androidx.compose.material.icons.rounded.Memory
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PhotoCamera
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.PowerSettingsNew
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material.icons.rounded.TravelExplore
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Outline
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asComposePath
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.graphics.shapes.CornerRounding
import androidx.graphics.shapes.Morph
import androidx.graphics.shapes.RoundedPolygon
import androidx.graphics.shapes.circle
import androidx.graphics.shapes.pill
import androidx.graphics.shapes.rectangle
import androidx.graphics.shapes.star
import androidx.graphics.shapes.toPath
import com.mihomo.tproxy.model.CoreUiState
import com.mihomo.tproxy.model.TrafficUiState

/**
 * Tactile M3 Expressive press scale: gently squishes on press and springs back with subtle bounce.
 */
fun Modifier.expressivePressScale(
    interactionSource: MutableInteractionSource,
    pressedScale: Float = 0.96f
): Modifier = composed {
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) pressedScale else 1f,
        animationSpec = ExpressiveMotion.fastSpatial(),
        label = "pressScale"
    )
    graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}

/**
 * Compose [Shape] driven by `androidx.graphics.shapes.Morph` normalized to the composable bounds.
 */
class MorphPolygonShape(
    private val morph: Morph,
    private val progress: Float,
    private val rotationDegrees: Float = 0f
) : Shape {
    private val matrix = Matrix()
    private val androidPath = android.graphics.Path()

    override fun createOutline(size: Size, layoutDirection: LayoutDirection, density: Density): Outline {
        androidPath.reset()
        morph.toPath(progress.coerceIn(0f, 1f), androidPath)
        // RoundedPolygon.normalized() maps coordinates into [0..1] x [0..1] centered at (0.5, 0.5).
        matrix.reset()
        matrix.postRotate(rotationDegrees, 0.5f, 0.5f)
        val dim = size.minDimension
        matrix.postScale(dim, dim)
        matrix.postTranslate((size.width - dim) / 2f, (size.height - dim) / 2f)
        androidPath.transform(matrix)
        return Outline.Generic(androidPath.asComposePath())
    }
}

private enum class HeroVisualState { OFF, CONNECTED, PAUSED, BUSY }

/**
 * Signature Material 3 Expressive morphing hero connection control.
 *
 * Smoothly morphs geometry using `androidx.graphics.shapes`:
 * - Idle: soft squircle
 * - Connected: 10-sided expressive cookie seal with subtle breath
 * - Paused: calm 8-sided soft badge in tertiary container
 * - Busy: rotating 6-lobe soft burst
 */
@Composable
fun ExpressivePowerButton(
    connected: Boolean,
    paused: Boolean,
    busy: Boolean,
    diameter: Dp = 152.dp,
    onClick: () -> Unit
) {
    val visual = when {
        busy -> HeroVisualState.BUSY
        connected -> HeroVisualState.CONNECTED
        paused -> HeroVisualState.PAUSED
        else -> HeroVisualState.OFF
    }

    val idlePoly = remember {
        RoundedPolygon.rectangle(
            width = 1.92f,
            height = 1.92f,
            rounding = CornerRounding(radius = 0.42f, smoothing = 0.7f)
        ).normalized()
    }
    val connectedPoly = remember {
        RoundedPolygon.star(
            numVerticesPerRadius = 10,
            radius = 1f,
            innerRadius = 0.87f,
            rounding = CornerRounding(radius = 0.28f, smoothing = 0.6f),
            innerRounding = CornerRounding(radius = 0.28f, smoothing = 0.6f)
        ).normalized()
    }
    val pausedPoly = remember {
        RoundedPolygon.star(
            numVerticesPerRadius = 8,
            radius = 1f,
            innerRadius = 0.90f,
            rounding = CornerRounding(radius = 0.34f, smoothing = 0.7f),
            innerRounding = CornerRounding(radius = 0.34f, smoothing = 0.7f)
        ).normalized()
    }
    val busyPoly = remember {
        RoundedPolygon.star(
            numVerticesPerRadius = 6,
            radius = 1f,
            innerRadius = 0.80f,
            rounding = CornerRounding(radius = 0.32f, smoothing = 0.6f),
            innerRounding = CornerRounding(radius = 0.32f, smoothing = 0.6f)
        ).normalized()
    }

    val activeMorph = remember(visual) {
        when (visual) {
            HeroVisualState.CONNECTED -> Morph(idlePoly, connectedPoly)
            HeroVisualState.PAUSED -> Morph(idlePoly, pausedPoly)
            HeroVisualState.BUSY -> Morph(idlePoly, busyPoly)
            HeroVisualState.OFF -> Morph(idlePoly, connectedPoly)
        }
    }

    val morphProgress by animateFloatAsState(
        targetValue = if (visual == HeroVisualState.OFF) 0f else 1f,
        animationSpec = spring(dampingRatio = 0.56f, stiffness = 240f),
        label = "heroMorph"
    )

    val containerColor by animateColorAsState(
        targetValue = when (visual) {
            HeroVisualState.CONNECTED -> MaterialTheme.colorScheme.primaryContainer
            HeroVisualState.PAUSED -> MaterialTheme.colorScheme.tertiaryContainer
            HeroVisualState.BUSY -> MaterialTheme.colorScheme.secondaryContainer
            HeroVisualState.OFF -> MaterialTheme.colorScheme.surfaceContainerHigh
        },
        animationSpec = ExpressiveMotion.defaultEffects(),
        label = "heroBg"
    )
    val contentColor by animateColorAsState(
        targetValue = when (visual) {
            HeroVisualState.CONNECTED -> MaterialTheme.colorScheme.onPrimaryContainer
            HeroVisualState.PAUSED -> MaterialTheme.colorScheme.onTertiaryContainer
            HeroVisualState.BUSY -> MaterialTheme.colorScheme.onSecondaryContainer
            HeroVisualState.OFF -> MaterialTheme.colorScheme.onSurfaceVariant
        },
        animationSpec = ExpressiveMotion.defaultEffects(),
        label = "heroFg"
    )

    var rotation = 0f
    var breath = 1f
    if (visual == HeroVisualState.CONNECTED || visual == HeroVisualState.BUSY) {
        val infinite = rememberInfiniteTransition(label = "heroAlive")
        rotation = infinite.animateFloat(
            initialValue = 0f,
            targetValue = 360f,
            animationSpec = infiniteRepeatable(
                animation = tween(if (visual == HeroVisualState.BUSY) 5500 else 36000, easing = LinearEasing),
                repeatMode = RepeatMode.Restart
            ),
            label = "heroRot"
        ).value
        breath = infinite.animateFloat(
            initialValue = 0.985f,
            targetValue = 1.018f,
            animationSpec = infiniteRepeatable(
                animation = tween(2200),
                repeatMode = RepeatMode.Reverse
            ),
            label = "heroBreath"
        ).value
    }

    val interaction = remember { MutableInteractionSource() }
    val view = LocalView.current
    val shape = remember(activeMorph, morphProgress, rotation) {
        MorphPolygonShape(activeMorph, morphProgress, rotation)
    }

    Box(
        modifier = Modifier
            .size(diameter)
            .expressivePressScale(interaction, pressedScale = 0.92f)
            .graphicsLayer {
                scaleX = breath
                scaleY = breath
            }
            .clip(shape)
            .background(containerColor)
            .clickable(
                interactionSource = interaction,
                indication = ripple(color = contentColor),
                enabled = !busy,
                onClick = {
                    view.performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                    onClick()
                }
            ),
        contentAlignment = Alignment.Center
    ) {
        AnimatedContent(
            targetState = visual,
            transitionSpec = {
                (scaleIn(spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium)) + fadeIn(tween(180)))
                    .togetherWith(scaleOut(tween(120)) + fadeOut(tween(120)))
            },
            label = "heroIcon"
        ) { state ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                when (state) {
                    HeroVisualState.BUSY -> {
                        ExpressiveLoadingIndicator(
                            modifier = Modifier.size(38.dp),
                            color = contentColor
                        )
                    }
                    HeroVisualState.CONNECTED -> {
                        Icon(
                            Icons.Rounded.Shield,
                            contentDescription = "已连接",
                            tint = contentColor,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    HeroVisualState.PAUSED -> {
                        Icon(
                            Icons.Rounded.Pause,
                            contentDescription = "已暂停",
                            tint = contentColor,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                    HeroVisualState.OFF -> {
                        Icon(
                            Icons.Rounded.PowerSettingsNew,
                            contentDescription = "开启代理",
                            tint = contentColor,
                            modifier = Modifier.size(40.dp)
                        )
                    }
                }
                Spacer(Modifier.height(6.dp))
                Text(
                    text = when (state) {
                        HeroVisualState.BUSY -> "处理中"
                        HeroVisualState.CONNECTED -> "已连接"
                        HeroVisualState.PAUSED -> "已暂停"
                        HeroVisualState.OFF -> "点击开启"
                    },
                    color = contentColor,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

/**
 * Material 3 Expressive morphing polygon loading indicator built on `graphics-shapes`.
 */
@Composable
fun ExpressiveLoadingIndicator(
    modifier: Modifier = Modifier.size(24.dp),
    color: Color = MaterialTheme.colorScheme.primary
) {
    val shapes = remember {
        listOf(
            RoundedPolygon.star(8, radius = 1f, innerRadius = 0.72f, rounding = CornerRounding(0.28f), innerRounding = CornerRounding(0.28f)).normalized(),
            RoundedPolygon.star(4, radius = 1f, innerRadius = 0.62f, rounding = CornerRounding(0.35f), innerRounding = CornerRounding(0.35f)).normalized(),
            RoundedPolygon.pill(width = 1.9f, height = 1.35f).normalized(),
            RoundedPolygon.circle(numVertices = 8).normalized()
        )
    }
    val morphs = remember(shapes) {
        List(shapes.size) { i -> Morph(shapes[i], shapes[(i + 1) % shapes.size]) }
    }
    val infinite = rememberInfiniteTransition(label = "expressiveLoader")
    val phase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = morphs.size.toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "loaderPhase"
    )
    val spin by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "loaderSpin"
    )

    val path = remember { android.graphics.Path() }
    val matrix = remember { Matrix() }

    Canvas(modifier = modifier) {
        val idx = phase.toInt().coerceIn(0, morphs.lastIndex)
        val frac = (phase - idx).coerceIn(0f, 1f)
        path.reset()
        morphs[idx].toPath(frac, path)
        // RoundedPolygon.normalized() maps coordinates into [0..1] x [0..1].
        matrix.reset()
        val dim = size.minDimension
        matrix.postScale(dim, dim)
        matrix.postTranslate((size.width - dim) / 2f, (size.height - dim) / 2f)
        path.transform(matrix)
        rotate(spin) {
            drawPath(path = path.asComposePath(), color = color)
        }
    }
}

/**
 * M3 Expressive Connected Mode Button Group:
 * Outer ends have 24dp radius; inner edges are 6dp, and the selected item morphs to a full 24dp pill!
 */
@Composable
fun ExpressiveModeBar(
    selectedMode: String,
    paused: Boolean,
    modifier: Modifier = Modifier,
    onSelect: (String) -> Unit
) {
    val options = remember {
        listOf(
            "rule" to "规则",
            "global" to "全局",
            "direct" to "直连"
        )
    }
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(3.dp)
    ) {
        options.forEachIndexed { index, (value, label) ->
            val selected = !paused && selectedMode == value
            val isFirst = index == 0
            val isLast = index == options.lastIndex

            val topStart by animateDpAsState(
                targetValue = if (selected || isFirst) 24.dp else 8.dp,
                animationSpec = ExpressiveMotion.fastSpatial(),
                label = "modeTS$index"
            )
            val topEnd by animateDpAsState(
                targetValue = if (selected || isLast) 24.dp else 8.dp,
                animationSpec = ExpressiveMotion.fastSpatial(),
                label = "modeTE$index"
            )
            val bottomStart by animateDpAsState(
                targetValue = if (selected || isFirst) 24.dp else 8.dp,
                animationSpec = ExpressiveMotion.fastSpatial(),
                label = "modeBS$index"
            )
            val bottomEnd by animateDpAsState(
                targetValue = if (selected || isLast) 24.dp else 8.dp,
                animationSpec = ExpressiveMotion.fastSpatial(),
                label = "modeBE$index"
            )
            val bg by animateColorAsState(
                targetValue = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.surfaceContainerHigh,
                animationSpec = ExpressiveMotion.fastEffects(),
                label = "modeBg$index"
            )
            val fg by animateColorAsState(
                targetValue = if (selected) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                animationSpec = ExpressiveMotion.fastEffects(),
                label = "modeFg$index"
            )

            val shape = RoundedCornerShape(
                topStart = topStart,
                topEnd = topEnd,
                bottomStart = bottomStart,
                bottomEnd = bottomEnd
            )
            val interaction = remember { MutableInteractionSource() }
            val view = LocalView.current
            Row(
                modifier = Modifier
                    .weight(if (selected) 1.15f else 1f)
                    .height(40.dp)
                    .expressivePressScale(interaction, pressedScale = 0.96f)
                    .clip(shape)
                    .background(bg)
                    .clickable(
                        interactionSource = interaction,
                        indication = ripple(color = fg),
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
                            onSelect(value)
                        }
                    ),
                horizontalArrangement = Arrangement.Center,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (selected) {
                    Icon(
                        Icons.Rounded.Check,
                        contentDescription = null,
                        tint = fg,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(5.dp))
                }
                Text(
                    text = label,
                    color = fg,
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

/**
 * Live throughput card with tabular numbers and a real-time dual-series cubic Bezier sparkline.
 */
@Composable
fun TrafficSparklineCard(
    traffic: TrafficUiState,
    coreRunning: Boolean,
    onResetTotals: () -> Unit,
    modifier: Modifier = Modifier,
    connectionsCount: Int = 0,
    memoryBytes: Long = 0L,
    onOpenConnections: (() -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(26.dp),
        color = cs.surfaceContainerLow
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(cs.primary)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "下载",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = fmtSpeed(traffic.downSpeed),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = cs.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = "累计 ${fmtBytes(traffic.downTotal)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant
                    )
                }

                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier
                                .size(7.dp)
                                .clip(CircleShape)
                                .background(cs.tertiary)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            "上传",
                            style = MaterialTheme.typography.labelMedium,
                            color = cs.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(1.dp))
                    Text(
                        text = fmtSpeed(traffic.upSpeed),
                        style = MaterialTheme.typography.titleMedium.copy(
                            fontWeight = FontWeight.SemiBold,
                            fontFeatureSettings = "tnum"
                        ),
                        color = cs.onSurface,
                        maxLines = 1
                    )
                    Text(
                        text = "累计 ${fmtBytes(traffic.upTotal)}",
                        style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                        color = cs.onSurfaceVariant
                    )
                }

                if (traffic.upTotal > 0L || traffic.downTotal > 0L) {
                    IconButton(onClick = onResetTotals, modifier = Modifier.size(34.dp)) {
                        Icon(
                            Icons.Rounded.DeleteOutline,
                            contentDescription = "清零累计流量",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }
            }

            Spacer(Modifier.height(8.dp))

            // Smooth dual-series Bezier sparkline harmonized with active Material You colorScheme
            val downColor = cs.primary
            val upColor = cs.tertiary
            val gridColor = cs.outlineVariant.copy(alpha = 0.45f)
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(36.dp)
            ) {
                val w = size.width
                val h = size.height
                val padY = 6.dp.toPx()
                val usableH = (h - padY * 2).coerceAtLeast(1f)

                // Subtle dashed mid-line
                drawLine(
                    color = gridColor,
                    start = Offset(0f, h * 0.5f),
                    end = Offset(w, h * 0.5f),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f))
                )

                val samples = traffic.history
                if (!coreRunning || samples.size < 2) {
                    drawLine(
                        color = downColor.copy(alpha = 0.25f),
                        start = Offset(0f, h - padY),
                        end = Offset(w, h - padY),
                        strokeWidth = 1.5.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                    return@Canvas
                }

                val peak = samples.maxOf { maxOf(it.down, it.up) }.coerceAtLeast(16 * 1024L).toFloat()
                val stepX = w / (samples.size - 1).coerceAtLeast(1)

                fun buildPoints(selector: (com.mihomo.tproxy.model.TrafficSample) -> Long): List<Offset> =
                    samples.mapIndexed { i, s ->
                        val norm = (selector(s).toFloat() / peak).coerceIn(0f, 1f)
                        Offset(i * stepX, h - padY - norm * usableH)
                    }

                fun smoothPath(pts: List<Offset>): Path = Path().apply {
                    moveTo(pts.first().x, pts.first().y)
                    for (i in 0 until pts.lastIndex) {
                        val p0 = pts[i]
                        val p1 = pts[i + 1]
                        val midX = (p0.x + p1.x) / 2f
                        cubicTo(midX, p0.y, midX, p1.y, p1.x, p1.y)
                    }
                }

                val downPts = buildPoints { it.down }
                val downStroke = smoothPath(downPts)
                val downFill = Path().apply {
                    addPath(downStroke)
                    lineTo(downPts.last().x, h)
                    lineTo(downPts.first().x, h)
                    close()
                }
                drawPath(
                    path = downFill,
                    brush = Brush.verticalGradient(
                        colors = listOf(downColor.copy(alpha = 0.24f), Color.Transparent),
                        startY = 0f,
                        endY = h
                    )
                )
                drawPath(
                    path = downStroke,
                    color = downColor,
                    style = Stroke(width = 2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                val upPts = buildPoints { it.up }
                drawPath(
                    path = smoothPath(upPts),
                    color = upColor.copy(alpha = 0.85f),
                    style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round)
                )

                // Live endpoint beacon
                val head = downPts.last()
                drawCircle(color = downColor.copy(alpha = 0.25f), radius = 6.dp.toPx(), center = head)
                drawCircle(color = downColor, radius = 3.dp.toPx(), center = head)
            }

            if (onOpenConnections != null) {
                Spacer(Modifier.height(10.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    val connInteraction = remember { MutableInteractionSource() }
                    Row(
                        modifier = Modifier
                            .weight(1f)
                            .expressivePressScale(connInteraction, 0.97f)
                            .clip(RoundedCornerShape(14.dp))
                            .background(cs.surfaceContainer)
                            .clickable(
                                interactionSource = connInteraction,
                                indication = ripple(),
                                enabled = coreRunning,
                                onClick = onOpenConnections
                            )
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Hub,
                            contentDescription = null,
                            tint = cs.primary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (coreRunning) "活跃连接 $connectionsCount" else "活跃连接 —",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(
                            Icons.Rounded.ChevronRight,
                            contentDescription = "查看活跃连接",
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(15.dp)
                        )
                    }

                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(14.dp))
                            .background(cs.surfaceContainer)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Rounded.Memory,
                            contentDescription = null,
                            tint = cs.tertiary,
                            modifier = Modifier.size(15.dp)
                        )
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (coreRunning && memoryBytes > 0L) "内存 ${fmtBytes(memoryBytes)}" else "内存 —",
                            style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                            color = cs.onSurfaceVariant,
                            maxLines = 1
                        )
                    }
                }
            }
        }
    }
}

/**
 * Android 16 / Material 3 Expressive segmented settings list container.
 * Items inside are separated by a clean 2.dp gap with 24.dp outer corners and 6.dp inner corners.
 */
enum class ExpressiveItemPosition { SINGLE, FIRST, MIDDLE, LAST }

fun expressiveItemShape(position: ExpressiveItemPosition): Shape = when (position) {
    ExpressiveItemPosition.SINGLE -> RoundedCornerShape(24.dp)
    ExpressiveItemPosition.FIRST -> RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp, bottomStart = 6.dp, bottomEnd = 6.dp)
    ExpressiveItemPosition.MIDDLE -> RoundedCornerShape(6.dp)
    ExpressiveItemPosition.LAST -> RoundedCornerShape(topStart = 6.dp, topEnd = 6.dp, bottomStart = 24.dp, bottomEnd = 24.dp)
}

@Composable
fun ExpressiveListGroup(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp),
        content = content
    )
}

@Composable
fun ExpressiveListItem(
    title: String,
    subtitle: String? = null,
    position: ExpressiveItemPosition = ExpressiveItemPosition.MIDDLE,
    leadingIcon: ImageVector? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null
) {
    val cs = MaterialTheme.colorScheme
    val status = LocalStatusColors.current
    val shape = expressiveItemShape(position)
    val interaction = remember { MutableInteractionSource() }
    val titleColor = when {
        !enabled -> cs.onSurface.copy(alpha = 0.38f)
        danger -> status.danger
        else -> cs.onSurface
    }
    val subtitleColor = if (!enabled) cs.onSurfaceVariant.copy(alpha = 0.38f) else cs.onSurfaceVariant

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null && enabled) Modifier.expressivePressScale(interaction, 0.985f) else Modifier),
        shape = shape,
        color = cs.surfaceContainerLow
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (onClick != null) {
                        Modifier.clickable(
                            interactionSource = interaction,
                            indication = ripple(),
                            enabled = enabled,
                            onClick = onClick
                        )
                    } else {
                        Modifier
                    }
                )
                .padding(horizontal = 18.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (leadingIcon != null) {
                Box(
                    modifier = Modifier
                        .size(38.dp)
                        .clip(RoundedCornerShape(12.dp))
                        .background(
                            if (danger) status.dangerContainer else cs.secondaryContainer.copy(alpha = 0.65f)
                        ),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        leadingIcon,
                        contentDescription = null,
                        tint = if (danger) status.onDangerContainer else cs.onSecondaryContainer,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Spacer(Modifier.width(14.dp))
            }
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium, color = titleColor)
                if (!subtitle.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = subtitleColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(10.dp))
                trailing()
            }
            if (onClick != null && trailing == null) {
                Spacer(Modifier.width(6.dp))
                Icon(
                    Icons.Rounded.ChevronRight,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(20.dp)
                )
            }
        }
    }
}

@Composable
fun SectionHeader(text: String, modifier: Modifier = Modifier) {
    Text(
        text = text,
        modifier = modifier.padding(start = 12.dp, top = 16.dp, bottom = 8.dp),
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary
    )
}

@Composable
fun StatusPill(state: CoreUiState) {
    val status = LocalStatusColors.current
    val cs = MaterialTheme.colorScheme
    val (label, bg, fg) = when {
        !state.rootOk -> Triple("无 Root", status.dangerContainer, status.onDangerContainer)
        state.installing != null -> Triple("初始化", status.warnContainer, status.onWarnContainer)
        !state.coreRunning -> Triple("未运行", cs.surfaceContainerHigh, cs.onSurfaceVariant)
        state.paused -> Triple("已暂停", status.warnContainer, status.onWarnContainer)
        state.mode == "direct" -> Triple("直连", cs.tertiaryContainer, cs.onTertiaryContainer)
        else -> Triple("运行中", status.okContainer, status.onOkContainer)
    }
    Row(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier
                .size(7.dp)
                .clip(CircleShape)
                .background(fg)
        )
        Spacer(Modifier.width(6.dp))
        Text(label, style = MaterialTheme.typography.labelMedium, color = fg)
    }
}

@Composable
fun DelayBadge(
    delay: Int,
    testing: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val status = LocalStatusColors.current
    val cs = MaterialTheme.colorScheme
    val (bg, fg) = when {
        testing -> cs.secondaryContainer to cs.onSecondaryContainer
        delay <= 0 -> cs.surfaceContainerHighest to cs.onSurfaceVariant
        delay < 200 -> status.okContainer to status.onOkContainer
        delay < 500 -> status.warnContainer to status.onWarnContainer
        else -> status.dangerContainer to status.onDangerContainer
    }
    Box(
        modifier = Modifier
            .clip(CircleShape)
            .background(bg)
            .then(
                if (onClick != null && !testing) {
                    Modifier.clickable(onClick = onClick)
                } else {
                    Modifier
                }
            )
            .padding(horizontal = 9.dp, vertical = 4.dp),
        contentAlignment = Alignment.Center
    ) {
        if (testing) {
            ExpressiveLoadingIndicator(modifier = Modifier.size(13.dp), color = fg)
        } else {
            Text(
                text = if (delay <= 0) "—" else "${delay}ms",
                style = MaterialTheme.typography.labelSmall.copy(
                    fontWeight = FontWeight.SemiBold,
                    fontFeatureSettings = "tnum"
                ),
                color = fg
            )
        }
    }
}

@Composable
fun TonalBadge(
    text: String,
    containerColor: Color = MaterialTheme.colorScheme.primaryContainer,
    contentColor: Color = MaterialTheme.colorScheme.onPrimaryContainer,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .clip(CircleShape)
            .background(containerColor)
            .padding(horizontal = 10.dp, vertical = 4.dp)
    ) {
        Text(text, style = MaterialTheme.typography.labelSmall, color = contentColor)
    }
}

@Composable
fun EmptyStateCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp, horizontal = 24.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(22.dp))
                .background(cs.surfaceContainerHigh),
            contentAlignment = Alignment.Center
        ) {
            Icon(icon, contentDescription = null, tint = cs.onSurfaceVariant, modifier = Modifier.size(28.dp))
        }
        Spacer(Modifier.height(14.dp))
        Text(title, style = MaterialTheme.typography.titleMedium, color = cs.onSurface)
        Spacer(Modifier.height(4.dp))
        Text(subtitle, style = MaterialTheme.typography.bodySmall, color = cs.onSurfaceVariant)
    }
}

/**
 * Clean region monogram badge for node lists — avoids inconsistent emoji rendering across fonts.
 */
fun regionCodeOf(name: String): String {
    // 1. Decode any Unicode regional-indicator flag pair (e.g. 🇺🇸 -> US, 🇯🇵 -> JP, 🇭🇰 -> HK)
    var i = 0
    while (i < name.length) {
        val cp1 = name.codePointAt(i)
        val c1 = Character.charCount(cp1)
        if (cp1 in 0x1F1E6..0x1F1FF && i + c1 < name.length) {
            val cp2 = name.codePointAt(i + c1)
            if (cp2 in 0x1F1E6..0x1F1FF) {
                val a = ('A'.code + (cp1 - 0x1F1E6)).toChar()
                val b = ('A'.code + (cp2 - 0x1F1E6)).toChar()
                return "$a$b"
            }
        }
        i += c1
    }
    val n = name.lowercase()
    return when {
        n.contains("香港") || n.contains("港·") || n.contains("hk") || n.contains("hong kong") -> "HK"
        n.contains("澳门") || n.contains("澳·") || n.contains("macau") || n.contains("macao") || n.contains("mo ") -> "MO"
        n.contains("台湾") || n.contains("台北") || n.contains("台·") || n.contains("tw") || n.contains("taiwan") -> "TW"
        n.contains("日本") || n.contains("东京") || n.contains("大阪") || n.contains("日·") || n.contains("jp") || n.contains("japan") -> "JP"
        n.contains("新加坡") || n.contains("狮城") || n.contains("新·") || n.contains("sg") || n.contains("singapore") -> "SG"
        n.contains("美国") || n.contains("洛杉矶") || n.contains("圣何塞") || n.contains("纽约") || n.contains("盐湖城") || n.contains("凤凰城") || n.contains("美·") || n.contains("us") || n.contains("usa") -> "US"
        n.contains("韩国") || n.contains("首尔") || n.contains("韩·") || n.contains("kr") || n.contains("korea") -> "KR"
        n.contains("英国") || n.contains("伦敦") || n.contains("英·") || n.contains("uk") -> "UK"
        n.contains("德国") || n.contains("法兰克福") || n.contains("德·") || n.contains("de ") -> "DE"
        n.contains("法国") || n.contains("巴黎") || n.contains("法·") || n.contains("fr ") -> "FR"
        n.contains("荷兰") || n.contains("nl") -> "NL"
        n.contains("加拿大") || n.contains("canada") || n.contains("ca ") -> "CA"
        n.contains("澳大利亚") || n.contains("悉尼") || n.contains("au ") -> "AU"
        n.contains("俄罗斯") || n.contains("俄·") || n.contains("ru ") -> "RU"
        n.contains("土耳其") || n.contains("土·") || n.contains("tr ") -> "TR"
        n.contains("印度") || n.contains("印·") || n.contains("india") -> "IN"
        n.contains("意大利") || n.contains("意·") || n.contains("italy") -> "IT"
        n.contains("瑞士") || n.contains("苏黎世") -> "CH"
        n.contains("瑞典") || n.contains("斯德哥尔摩") -> "SE"
        n.contains("越南") || n.contains("胡志明") -> "VN"
        n.contains("泰国") || n.contains("曼谷") -> "TH"
        n.contains("马来") || n.contains("吉隆坡") -> "MY"
        n.contains("波兰") || n.contains("华沙") -> "PL"
        n.contains("乌克兰") -> "UA"
        n.contains("爱尔兰") || n.contains("都柏林") -> "IE"
        n.contains("西班牙") || n.contains("马德里") -> "ES"
        n.contains("巴西") || n.contains("圣保罗") -> "BR"
        n.contains("中国") || n.contains("回国") -> "CN"
        n.contains("自动") || n.contains("auto") -> "AUTO"
        n.contains("故障") || n.contains("fallback") -> "FB"
        n.contains("负载") || n.contains("balance") -> "LB"
        n.contains("direct") || n.contains("直连") -> "DIR"
        else -> "NET"
    }
}

@Composable
fun RegionAvatar(
    name: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    overrideCountryCode: String = ""
) {
    val resolvedCode = remember(name, overrideCountryCode) {
        overrideCountryCode.trim().uppercase().ifBlank { regionCodeOf(name) }
    }
    RegionFlagAvatar(
        code = resolvedCode,
        selected = selected,
        modifier = modifier,
        size = 40.dp
    )
}

/**
 * Vector icon badge replacing emoji icons on Platform Check.
 */
@Composable
fun PlatformIconBadge(iconKey: String, modifier: Modifier = Modifier) {
    val cs = MaterialTheme.colorScheme
    val icon: ImageVector = when (iconKey) {
        "google" -> Icons.Rounded.TravelExplore
        "youtube" -> Icons.Rounded.PlayArrow
        "chatgpt" -> Icons.Rounded.AutoAwesome
        "github" -> Icons.Rounded.Code
        "netflix" -> Icons.Rounded.Movie
        "telegram" -> Icons.AutoMirrored.Rounded.Send
        "x" -> Icons.Rounded.Tag
        "spotify" -> Icons.Rounded.MusicNote
        "instagram" -> Icons.Rounded.PhotoCamera
        "baidu" -> Icons.Rounded.Language
        else -> Icons.Rounded.Public
    }
    Box(
        modifier = modifier
            .size(38.dp)
            .clip(RoundedCornerShape(13.dp))
            .background(cs.secondaryContainer),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = iconKey,
            tint = cs.onSecondaryContainer,
            modifier = Modifier.size(20.dp)
        )
    }
}
