package com.mihomo.tproxy.ui

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bolt
import androidx.compose.material.icons.rounded.Public
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin

private val VECTOR_FLAG_CODES = setOf(
    "JP", "US", "HK", "MO", "SG", "KR", "GB", "UK", "DE", "FR", "NL",
    "CA", "AU", "CH", "RU", "IN", "TR", "IT", "SE", "VN", "TH",
    "MY", "PL", "UA", "IE", "ES", "BR", "CN"
)

/**
 * Full-bleed rounded-squircle country flag avatar rendered with zero-allocation Compose Canvas
 * vector flags for common proxy regions, automatic Unicode flag emoji fallback for rarer ISO
 * countries, and crisp Material icons for strategy groups / direct / unknown nodes.
 */
@Composable
fun RegionFlagAvatar(
    code: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    size: Dp = 42.dp
) {
    val cs = MaterialTheme.colorScheme
    val normalized = normalizeFlagCode(code)
    val shape = RoundedCornerShape(14.dp)
    val borderColor = if (selected) {
        cs.primary.copy(alpha = 0.55f)
    } else {
        cs.outlineVariant.copy(alpha = 0.50f)
    }

    AnimatedContent(
        targetState = normalized,
        transitionSpec = {
            fadeIn(ExpressiveMotion.defaultEffects()) togetherWith fadeOut(ExpressiveMotion.defaultEffects())
        },
        label = "regionFlag"
    ) { target ->
        when {
            target in VECTOR_FLAG_CODES -> {
                Box(
                    modifier = modifier
                        .size(size)
                        .clip(shape)
                        .border(if (selected) 1.4.dp else 0.75.dp, borderColor, shape)
                ) {
                    Canvas(Modifier.fillMaxSize()) {
                        drawVectorFlag(target)
                    }
                }
            }
            target == "AUTO" || target == "FB" || target == "LB" -> {
                Box(
                    modifier = modifier
                        .size(size)
                        .clip(shape)
                        .background(if (selected) cs.primary else cs.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.AutoAwesome,
                        contentDescription = "策略组",
                        tint = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            target == "DIR" -> {
                Box(
                    modifier = modifier
                        .size(size)
                        .clip(shape)
                        .background(if (selected) cs.primary else cs.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Bolt,
                        contentDescription = "直连",
                        tint = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
            isTwoLetterIso(target) -> {
                Box(
                    modifier = modifier
                        .size(size)
                        .clip(shape)
                        .background(if (selected) cs.primaryContainer else cs.surfaceContainerHigh)
                        .border(if (selected) 1.2.dp else 0.75.dp, borderColor, shape),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = isoToFlagEmoji(target),
                        fontSize = 22.sp
                    )
                }
            }
            else -> {
                Box(
                    modifier = modifier
                        .size(size)
                        .clip(shape)
                        .background(if (selected) cs.primary else cs.surfaceContainerHigh),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Rounded.Public,
                        contentDescription = null,
                        tint = if (selected) cs.onPrimary else cs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

internal fun normalizeFlagCode(code: String): String = when (val u = code.trim().uppercase()) {
    "UK" -> "GB"
    "TW" -> "CN"
    else -> u
}

internal fun isTwoLetterIso(code: String): Boolean =
    code.length == 2 && code[0] in 'A'..'Z' && code[1] in 'A'..'Z'

internal fun isoToFlagEmoji(code: String): String {
    if (!isTwoLetterIso(code)) return ""
    val first = 0x1F1E6 + (code[0].code - 'A'.code)
    val second = 0x1F1E6 + (code[1].code - 'A'.code)
    return String(Character.toChars(first)) + String(Character.toChars(second))
}

private fun DrawScope.drawVectorFlag(code: String) {
    val w = size.width
    val h = size.height
    when (code) {
        "JP" -> {
            drawRect(Color(0xFFFAFAFA))
            drawCircle(
                color = Color(0xFFBC002D),
                radius = min(w, h) * 0.28f,
                center = Offset(w * 0.5f, h * 0.5f)
            )
        }
        "US" -> {
            val stripeCount = 7
            val sh = h / stripeCount
            for (i in 0 until stripeCount) {
                drawRect(
                    color = if (i % 2 == 0) Color(0xFFB22234) else Color(0xFFFAFAFA),
                    topLeft = Offset(0f, i * sh),
                    size = Size(w, sh + 0.5f)
                )
            }
            val cw = w * 0.50f
            val ch = sh * 4f
            drawRect(Color(0xFF3C3B6E), topLeft = Offset.Zero, size = Size(cw, ch))
            val r = min(w, h) * 0.032f
            for (row in 0..2) {
                val cols = if (row == 1) 2 else 3
                val y = ch * (0.24f + row * 0.26f)
                for (col in 0 until cols) {
                    val x = if (cols == 3) cw * (0.22f + col * 0.28f) else cw * (0.36f + col * 0.28f)
                    drawCircle(Color(0xFFFFFFFF), radius = r, center = Offset(x, y))
                }
            }
        }
        "HK" -> {
            drawRect(Color(0xFFDE2910))
            // Stylized 5-petal bauhinia emblem
            val cx = w * 0.5f
            val cy = h * 0.5f
            val pr = min(w, h) * 0.145f
            val dist = min(w, h) * 0.155f
            for (i in 0 until 5) {
                val a = (-90.0 + i * 72.0) * PI / 180.0
                val px = cx + (dist * cos(a)).toFloat()
                val py = cy + (dist * sin(a)).toFloat()
                drawCircle(Color(0xFFFFFFFF), radius = pr, center = Offset(px, py))
                drawCircle(
                    color = Color(0xFFDE2910),
                    radius = pr * 0.22f,
                    center = Offset(cx + (dist * 1.15f * cos(a)).toFloat(), cy + (dist * 1.15f * sin(a)).toFloat())
                )
            }
            drawCircle(Color(0xFFDE2910), radius = min(w, h) * 0.055f, center = Offset(cx, cy))
        }
        "MO" -> {
            drawRect(Color(0xFF00785E))
            val cx = w * 0.5f
            // Five golden stars arching above the white lotus
            val starR = min(w, h) * 0.055f
            drawStar5(Offset(cx, h * 0.24f), starR * 1.25f, Color(0xFFFFDE00))
            drawStar5(Offset(w * 0.34f, h * 0.30f), starR, Color(0xFFFFDE00))
            drawStar5(Offset(w * 0.66f, h * 0.30f), starR, Color(0xFFFFDE00))
            drawStar5(Offset(w * 0.23f, h * 0.41f), starR * 0.9f, Color(0xFFFFDE00))
            drawStar5(Offset(w * 0.77f, h * 0.41f), starR * 0.9f, Color(0xFFFFDE00))
            // Stylized 3-petal white lotus + bridge & wave bars
            val pr = min(w, h) * 0.13f
            drawCircle(Color(0xFFFFFFFF), radius = pr, center = Offset(cx, h * 0.54f))
            drawCircle(Color(0xFFFFFFFF), radius = pr * 0.88f, center = Offset(w * 0.36f, h * 0.60f))
            drawCircle(Color(0xFFFFFFFF), radius = pr * 0.88f, center = Offset(w * 0.64f, h * 0.60f))
            drawRect(Color(0xFFFFFFFF), Offset(w * 0.24f, h * 0.72f), Size(w * 0.52f, h * 0.06f))
            drawRect(Color(0xFFFFFFFF), Offset(w * 0.32f, h * 0.82f), Size(w * 0.36f, h * 0.05f))
        }
        "SG" -> {
            drawRect(Color(0xFFED2939), topLeft = Offset.Zero, size = Size(w, h * 0.52f))
            drawRect(Color(0xFFFAFAFA), topLeft = Offset(0f, h * 0.50f), size = Size(w, h * 0.50f))
            val cr = min(w, h) * 0.145f
            val cc = Offset(w * 0.29f, h * 0.26f)
            drawCircle(Color(0xFFFFFFFF), radius = cr, center = cc)
            drawCircle(Color(0xFFED2939), radius = cr * 0.86f, center = Offset(cc.x + cr * 0.34f, cc.y))
            val sr = min(w, h) * 0.028f
            val starCenter = Offset(w * 0.43f, h * 0.26f)
            val ringR = min(w, h) * 0.085f
            for (i in 0 until 5) {
                val a = (-90.0 + i * 72.0) * PI / 180.0
                drawCircle(
                    Color(0xFFFFFFFF),
                    radius = sr,
                    center = Offset(starCenter.x + (ringR * cos(a)).toFloat(), starCenter.y + (ringR * sin(a)).toFloat())
                )
            }
        }
        "KR" -> {
            drawRect(Color(0xFFFAFAFA))
            val cx = w * 0.5f
            val cy = h * 0.5f
            val r = min(w, h) * 0.24f
            // Taegeuk upper red + lower blue
            drawArc(
                color = Color(0xFFCD2E3A),
                startAngle = 180f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2, r * 2)
            )
            drawArc(
                color = Color(0xFF0047A0),
                startAngle = 0f,
                sweepAngle = 180f,
                useCenter = true,
                topLeft = Offset(cx - r, cy - r),
                size = Size(r * 2, r * 2)
            )
            drawCircle(Color(0xFFCD2E3A), radius = r * 0.5f, center = Offset(cx - r * 0.5f, cy))
            drawCircle(Color(0xFF0047A0), radius = r * 0.5f, center = Offset(cx + r * 0.5f, cy))
            // Minimal corner trigram ticks
            val sw = min(w, h) * 0.045f
            val dark = Color(0xFF1E1E1E)
            drawLine(dark, Offset(w * 0.16f, h * 0.26f), Offset(w * 0.28f, h * 0.14f), strokeWidth = sw)
            drawLine(dark, Offset(w * 0.72f, h * 0.14f), Offset(w * 0.84f, h * 0.26f), strokeWidth = sw)
            drawLine(dark, Offset(w * 0.16f, h * 0.74f), Offset(w * 0.28f, h * 0.86f), strokeWidth = sw)
            drawLine(dark, Offset(w * 0.72f, h * 0.86f), Offset(w * 0.84f, h * 0.74f), strokeWidth = sw)
        }
        "GB", "UK" -> {
            drawRect(Color(0xFF012169))
            drawLine(Color(0xFFFFFFFF), Offset(0f, 0f), Offset(w, h), strokeWidth = min(w, h) * 0.18f)
            drawLine(Color(0xFFFFFFFF), Offset(w, 0f), Offset(0f, h), strokeWidth = min(w, h) * 0.18f)
            drawLine(Color(0xFFC8102E), Offset(0f, 0f), Offset(w, h), strokeWidth = min(w, h) * 0.075f)
            drawLine(Color(0xFFC8102E), Offset(w, 0f), Offset(0f, h), strokeWidth = min(w, h) * 0.075f)
            drawRect(Color(0xFFFFFFFF), Offset(w * 0.37f, 0f), Size(w * 0.26f, h))
            drawRect(Color(0xFFFFFFFF), Offset(0f, h * 0.37f), Size(w, h * 0.26f))
            drawRect(Color(0xFFC8102E), Offset(w * 0.42f, 0f), Size(w * 0.16f, h))
            drawRect(Color(0xFFC8102E), Offset(0f, h * 0.42f), Size(w, h * 0.16f))
        }
        "DE" -> drawHorizontalTri(Color(0xFF1A1A1A), Color(0xFFDD0000), Color(0xFFFFCE00))
        "FR" -> drawVerticalTri(Color(0xFF002395), Color(0xFFFAFAFA), Color(0xFFED2939))
        "IT" -> drawVerticalTri(Color(0xFF009246), Color(0xFFFAFAFA), Color(0xFFCE2B37))
        "IE" -> drawVerticalTri(Color(0xFF169B62), Color(0xFFFAFAFA), Color(0xFFFF883E))
        "NL" -> drawHorizontalTri(Color(0xFFAE1C28), Color(0xFFFAFAFA), Color(0xFF21468B))
        "RU" -> drawHorizontalTri(Color(0xFFFAFAFA), Color(0xFF0039A6), Color(0xFFD52B1E))
        "IN" -> {
            drawHorizontalTri(Color(0xFFFF9933), Color(0xFFFAFAFA), Color(0xFF138808))
            drawCircle(
                color = Color(0xFF000080),
                radius = min(w, h) * 0.11f,
                center = Offset(w * 0.5f, h * 0.5f),
                style = Stroke(width = min(w, h) * 0.032f)
            )
        }
        "PL" -> {
            drawRect(Color(0xFFFAFAFA), Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color(0xFFDC143C), Offset(0f, h * 0.5f), Size(w, h * 0.5f))
        }
        "UA" -> {
            drawRect(Color(0xFF0057B7), Offset.Zero, Size(w, h * 0.5f))
            drawRect(Color(0xFFFFD700), Offset(0f, h * 0.5f), Size(w, h * 0.5f))
        }
        "ES" -> {
            drawRect(Color(0xFFAA151B))
            drawRect(Color(0xFFF1BF00), Offset(0f, h * 0.25f), Size(w, h * 0.50f))
        }
        "CH" -> {
            drawRect(Color(0xFFD52B1E))
            drawRect(Color(0xFFFFFFFF), Offset(w * 0.40f, h * 0.22f), Size(w * 0.20f, h * 0.56f))
            drawRect(Color(0xFFFFFFFF), Offset(w * 0.22f, h * 0.40f), Size(w * 0.56f, h * 0.20f))
        }
        "SE" -> {
            drawRect(Color(0xFF006AA7))
            drawRect(Color(0xFFFECC00), Offset(w * 0.30f, 0f), Size(w * 0.18f, h))
            drawRect(Color(0xFFFECC00), Offset(0f, h * 0.41f), Size(w, h * 0.18f))
        }
        "CA" -> {
            drawRect(Color(0xFFD80621))
            drawRect(Color(0xFFFAFAFA), Offset(w * 0.25f, 0f), Size(w * 0.50f, h))
            // Clean stylized maple diamond/leaf
            val leaf = Path().apply {
                moveTo(w * 0.50f, h * 0.24f)
                lineTo(w * 0.58f, h * 0.42f)
                lineTo(w * 0.69f, h * 0.44f)
                lineTo(w * 0.60f, h * 0.58f)
                lineTo(w * 0.53f, h * 0.58f)
                lineTo(w * 0.53f, h * 0.75f)
                lineTo(w * 0.47f, h * 0.75f)
                lineTo(w * 0.47f, h * 0.58f)
                lineTo(w * 0.40f, h * 0.58f)
                lineTo(w * 0.31f, h * 0.44f)
                lineTo(w * 0.42f, h * 0.42f)
                close()
            }
            drawPath(leaf, Color(0xFFD80621))
        }
        "AU" -> {
            drawRect(Color(0xFF00008B))
            // Compact Union Jack canton + Southern Cross stars
            val cw = w * 0.50f
            val ch = h * 0.48f
            drawLine(Color(0xFFFFFFFF), Offset(0f, 0f), Offset(cw, ch), strokeWidth = min(w, h) * 0.08f)
            drawLine(Color(0xFFFFFFFF), Offset(cw, 0f), Offset(0f, ch), strokeWidth = min(w, h) * 0.08f)
            drawRect(Color(0xFFFFFFFF), Offset(cw * 0.38f, 0f), Size(cw * 0.24f, ch))
            drawRect(Color(0xFFFFFFFF), Offset(0f, ch * 0.38f), Size(cw, ch * 0.24f))
            drawRect(Color(0xFFC8102E), Offset(cw * 0.43f, 0f), Size(cw * 0.14f, ch))
            drawRect(Color(0xFFC8102E), Offset(0f, ch * 0.43f), Size(cw, ch * 0.14f))
            val r = min(w, h) * 0.048f
            drawCircle(Color(0xFFFFFFFF), r * 1.3f, Offset(w * 0.25f, h * 0.74f))
            drawCircle(Color(0xFFFFFFFF), r, Offset(w * 0.74f, h * 0.26f))
            drawCircle(Color(0xFFFFFFFF), r, Offset(w * 0.65f, h * 0.50f))
            drawCircle(Color(0xFFFFFFFF), r, Offset(w * 0.84f, h * 0.46f))
            drawCircle(Color(0xFFFFFFFF), r, Offset(w * 0.74f, h * 0.76f))
        }
        "TR" -> {
            drawRect(Color(0xFFE30A17))
            val cr = min(w, h) * 0.22f
            drawCircle(Color(0xFFFFFFFF), cr, Offset(w * 0.42f, h * 0.5f))
            drawCircle(Color(0xFFE30A17), cr * 0.80f, Offset(w * 0.475f, h * 0.5f))
            drawStar5(Offset(w * 0.67f, h * 0.5f), min(w, h) * 0.10f, Color(0xFFFFFFFF))
        }
        "VN" -> {
            drawRect(Color(0xFFDA251D))
            drawStar5(Offset(w * 0.5f, h * 0.5f), min(w, h) * 0.24f, Color(0xFFFFFF00))
        }
        "CN" -> {
            drawRect(Color(0xFFDE2910))
            drawStar5(Offset(w * 0.30f, h * 0.34f), min(w, h) * 0.16f, Color(0xFFFFDE00))
            val sr = min(w, h) * 0.055f
            drawStar5(Offset(w * 0.54f, h * 0.22f), sr, Color(0xFFFFDE00))
            drawStar5(Offset(w * 0.62f, h * 0.34f), sr, Color(0xFFFFDE00))
            drawStar5(Offset(w * 0.62f, h * 0.48f), sr, Color(0xFFFFDE00))
            drawStar5(Offset(w * 0.54f, h * 0.58f), sr, Color(0xFFFFDE00))
        }
        "TH" -> {
            drawRect(Color(0xFFA51931))
            drawRect(Color(0xFFF4F5F8), Offset(0f, h * 0.17f), Size(w, h * 0.66f))
            drawRect(Color(0xFF2D2A4A), Offset(0f, h * 0.33f), Size(w, h * 0.34f))
        }
        "MY" -> {
            val stripeCount = 7
            val sh = h / stripeCount
            for (i in 0 until stripeCount) {
                drawRect(
                    color = if (i % 2 == 0) Color(0xFFCC0001) else Color(0xFFFAFAFA),
                    topLeft = Offset(0f, i * sh),
                    size = Size(w, sh + 0.5f)
                )
            }
            val cw = w * 0.52f
            val ch = sh * 4f
            drawRect(Color(0xFF010066), Offset.Zero, Size(cw, ch))
            val cr = min(w, h) * 0.13f
            drawCircle(Color(0xFFFFCC00), cr, Offset(cw * 0.42f, ch * 0.50f))
            drawCircle(Color(0xFF010066), cr * 0.84f, Offset(cw * 0.50f, ch * 0.50f))
            drawStar5(Offset(cw * 0.72f, ch * 0.50f), min(w, h) * 0.075f, Color(0xFFFFCC00))
        }
        "BR" -> {
            drawRect(Color(0xFF009C3B))
            val diamond = Path().apply {
                moveTo(w * 0.5f, h * 0.14f)
                lineTo(w * 0.88f, h * 0.5f)
                lineTo(w * 0.5f, h * 0.86f)
                lineTo(w * 0.12f, h * 0.5f)
                close()
            }
            drawPath(diamond, Color(0xFFFFDF00))
            drawCircle(Color(0xFF002776), min(w, h) * 0.19f, Offset(w * 0.5f, h * 0.5f))
            drawLine(
                color = Color(0xFFFFFFFF),
                start = Offset(w * 0.33f, h * 0.46f),
                end = Offset(w * 0.67f, h * 0.54f),
                strokeWidth = min(w, h) * 0.045f
            )
        }
    }
}

private fun DrawScope.drawHorizontalTri(top: Color, mid: Color, bot: Color) {
    val h3 = size.height / 3f
    drawRect(top, Offset.Zero, Size(size.width, h3 + 0.5f))
    drawRect(mid, Offset(0f, h3), Size(size.width, h3 + 0.5f))
    drawRect(bot, Offset(0f, h3 * 2f), Size(size.width, h3 + 0.5f))
}

private fun DrawScope.drawVerticalTri(left: Color, mid: Color, right: Color) {
    val w3 = size.width / 3f
    drawRect(left, Offset.Zero, Size(w3 + 0.5f, size.height))
    drawRect(mid, Offset(w3, 0f), Size(w3 + 0.5f, size.height))
    drawRect(right, Offset(w3 * 2f, 0f), Size(w3 + 0.5f, size.height))
}

private fun DrawScope.drawStar5(center: Offset, outerR: Float, color: Color) {
    val innerR = outerR * 0.40f
    val path = Path()
    for (i in 0 until 10) {
        val r = if (i % 2 == 0) outerR else innerR
        val angle = (-90.0 + i * 36.0) * PI / 180.0
        val x = center.x + (r * cos(angle)).toFloat()
        val y = center.y + (r * sin(angle)).toFloat()
        if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
    }
    path.close()
    drawPath(path, color)
}
