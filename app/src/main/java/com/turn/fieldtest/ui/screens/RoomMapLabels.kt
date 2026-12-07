package com.turn.fieldtest.ui.screens

import android.graphics.Paint
import android.graphics.Typeface
import android.text.TextPaint
import android.text.TextUtils
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Restaurant
import com.turn.fieldtest.ui.components.icon
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.turn.fieldtest.core.RoomType
import kotlin.math.max

internal fun RoomType.mapAccent(): Color = when (this) {
    RoomType.KITCHEN, RoomType.DINING -> Color(0xFFAC5609)
    RoomType.BEDROOM, RoomType.CLASSROOM -> Color(0xFF6546B2)
    RoomType.WASHROOM, RoomType.LAB -> Color(0xFF007D82)
    RoomType.LOUNGE -> Color(0xFFAB376C)
    RoomType.STAIRS, RoomType.LIFT -> Color(0xFF347145)
    RoomType.OFFICE -> Color(0xFF2664AD)
    RoomType.STORE, RoomType.HALLWAY, RoomType.OTHER -> Color(0xFF55677D)
}

/** Draw upright, screen-sized labels even when the floor is turned or zoomed. */
internal fun DrawScope.drawRoomLabel(
    name: String,
    icon: Painter,
    accent: Color,
    center: Offset,
    zoom: Float,
    dark: Boolean,
    backdrop: Color?,
    fits: (Rect) -> Boolean,
    claim: (Rect) -> Boolean,
): Boolean {
    val badgeSize = 22.dp.toPx() / zoom
    val halfBadge = badgeSize / 2
    val gap = 4.dp.toPx() / zoom
    val padding = 2.dp.toPx() / zoom
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 11.sp.toPx() / zoom
        typeface = Typeface.create("sans-serif-medium", Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
        color = (if (dark) Color.White.copy(alpha = 0.78f).compositeOver(accent)
            else darkenAccent(accent)).toArgb()
    }
    val maxWidth = 104.dp.toPx() / zoom
    val split = name.lastIndexOf(' ')
    fun fittingLines(): List<String>? {
        val fullLine = TextUtils.ellipsize(name, paint, maxWidth, TextUtils.TruncateAt.END).toString()
        val candidates = listOfNotNull(
            listOf(fullLine),
            if (split > 0) listOf(name.substring(0, split), name.substring(split + 1)) else null,
        )
        return candidates.firstOrNull { lines ->
            val halfWidth = max(halfBadge, lines.maxOf { paint.measureText(it) } / 2) + padding
            val lineHeight = paint.descent() - paint.ascent()
            val halfHeight = (badgeSize + gap + lineHeight * lines.size) / 2 + padding
            fits(Rect(center.x - halfWidth, center.y - halfHeight, center.x + halfWidth, center.y + halfHeight))
        }
    }
    val lines = fittingLines() ?: run {
        paint.textSize = 9.sp.toPx() / zoom
        fittingLines().orEmpty()
    }
    val metrics = paint.fontMetrics
    val lineHeight = metrics.descent - metrics.ascent
    val textHeight = if (lines.isEmpty()) 0f else gap + lineHeight * lines.size
    val top = center.y - (badgeSize + textHeight) / 2
    val halfWidth = max(halfBadge, (lines.maxOfOrNull { paint.measureText(it) } ?: 0f) / 2) + padding
    val footprint = Rect(center.x - halfWidth, top - padding, center.x + halfWidth, top + badgeSize + textHeight + padding)
    val iconOnly = Rect(center.x - halfBadge - padding, center.y - halfBadge - padding,
        center.x + halfBadge + padding, center.y + halfBadge + padding)
    val showText = lines.isNotEmpty() && claim(footprint)
    if (!showText && (!fits(iconOnly) || !claim(iconOnly))) return false

    val badgeTop = if (showText) top else center.y - halfBadge
    val origin = Offset(center.x - halfBadge, badgeTop)
    val corners = CornerRadius(badgeSize * 0.34f)
    val badge = Size(badgeSize, badgeSize)
    drawRoundRect(Color.Black.copy(alpha = 0.12f), origin + Offset(0f, 1.dp.toPx() / zoom), badge, corners)
    val highlight = Color.White.copy(alpha = 0.19f).compositeOver(accent)
    drawRoundRect(Brush.linearGradient(listOf(highlight, accent), start = origin,
        end = origin + Offset(badgeSize, badgeSize)), origin, badge, corners)
    drawRoundRect(Color.White.copy(alpha = 0.6f), origin, badge, corners, style = Stroke(0.75.dp.toPx() / zoom))
    val inset = badgeSize * 0.19f
    translate(origin.x + inset, origin.y + inset) {
        val size = Size(badgeSize - inset * 2, badgeSize - inset * 2)
        with(icon) { draw(size, colorFilter = androidx.compose.ui.graphics.ColorFilter.tint(Color.White)) }
    }
    if (showText) lines.forEachIndexed { index, line ->
        val baseline = badgeTop + badgeSize + gap - metrics.ascent + lineHeight * index
        val canvas = drawContext.canvas.nativeCanvas
        if (backdrop != null) {
            val halo = Paint(paint).apply {
                color = backdrop.toArgb()
                style = Paint.Style.STROKE
                strokeWidth = 2.5.dp.toPx() / zoom
                strokeJoin = Paint.Join.ROUND
            }
            canvas.drawText(line, center.x, baseline, halo)
        }
        canvas.drawText(line, center.x, baseline, paint)
    }
    return true
}

private fun darkenAccent(accent: Color): Color = Color(accent.red * 0.66f, accent.green * 0.66f, accent.blue * 0.66f)

internal fun RoomType.mapIcon(): ImageVector = when (this) {
    RoomType.KITCHEN -> Icons.Outlined.Restaurant
    RoomType.WASHROOM -> toiletIcon
    else -> icon()
}

private val toiletIcon = ImageVector.Builder("Toilet", 24.dp, 24.dp, 24f, 24f)
    .addPath(
        pathData = PathParser().parsePathString(
            "M4,11V5a1,1 0 0 1 1,-1h4a1,1 0 0 1 1,1v6M4,11h16v1a6,6 0 0 1 -6,6h-1l-1,2H8v-3c-2.5,-1 -4,-3 -4,-5zM7,7h1"
        ).toNodes(),
        stroke = SolidColor(Color.White),
        strokeLineWidth = 1.7f,
        strokeLineCap = StrokeCap.Round,
        strokeLineJoin = StrokeJoin.Round,
    ).build()
