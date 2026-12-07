package com.turn.fieldtest.ui.screens

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathMeasure
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.turn.fieldtest.ui.components.rememberReducedMotion
import com.turn.fieldtest.ui.theme.TurnColors
import com.turn.fieldtest.ui.theme.TurnTheme

@Composable
internal fun TurnStartupScreen() {
    val colors = MaterialTheme.colorScheme
    val accent = TurnColors.current.accent
    val dark = TurnColors.current.dark
    val wash = colors.primaryContainer.copy(alpha = if (dark) 0.30f else 0.68f)
    BoxWithConstraints(
        modifier = Modifier.fillMaxSize()
            .background(Brush.verticalGradient(listOf(wash, colors.background, colors.background)))
            .safeDrawingPadding()
            .padding(horizontal = 20.dp, vertical = 8.dp),
        contentAlignment = Alignment.Center,
    ) {
        val compact = maxHeight < 320.dp
        val artworkHeight = (maxHeight * if (compact) 0.36f else 0.46f).coerceAtMost(174.dp)
        val artworkWidth = minOf(maxWidth, artworkHeight * 1.55f)
        Column(horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(if (compact) 6.dp else 13.dp)) {
            val shape = RoundedCornerShape(28.dp)
            val reducedMotion = rememberReducedMotion()
            val progress = if (!reducedMotion) rememberInfiniteTransition(label = "Startup route").animateFloat(
                initialValue = 0f,
                targetValue = 1f,
                animationSpec = infiniteRepeatable(tween(1800, easing = LinearEasing), RepeatMode.Reverse),
                label = "Route marker",
            ) else null
            val route = remember { Path() }
            val measure = remember { PathMeasure() }
            Canvas(Modifier.width(artworkWidth).height(artworkHeight)
                .clip(shape).background(colors.surface.copy(alpha = if (dark) 0.82f else 0.91f))
                .border(1.dp, colors.outlineVariant.copy(alpha = 0.7f), shape)
                .semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }
            ) {
                fun point(x: Float, y: Float) = Offset(size.width * x, size.height * y)
                val room = accent.copy(alpha = if (dark) 0.17f else 0.10f)
                val edge = accent.copy(alpha = if (dark) 0.29f else 0.21f)
                val corner = CornerRadius(6.dp.toPx())
                fun drawRoom(left: Float, top: Float, right: Float, bottom: Float) {
                    val origin = point(left, top)
                    val area = Size(size.width * (right - left), size.height * (bottom - top))
                    drawRoundRect(room, origin, area, corner)
                    drawRoundRect(edge, origin, area, corner, style = Stroke(1.dp.toPx()))
                }
                drawRoom(0.09f, 0.13f, 0.31f, 0.45f)
                drawRoom(0.34f, 0.13f, 0.61f, 0.45f)
                drawRoom(0.09f, 0.74f, 0.37f, 0.88f)
                drawRoom(0.40f, 0.74f, 0.66f, 0.88f)
                drawRoom(0.79f, 0.43f, 0.91f, 0.88f)

                val start = point(0.16f, 0.60f)
                val end = point(0.84f, 0.24f)
                route.reset()
                route.moveTo(start.x, start.y)
                route.lineTo(size.width * 0.66f, start.y)
                route.quadraticTo(size.width * 0.72f, start.y, size.width * 0.72f, size.height * 0.51f)
                route.lineTo(size.width * 0.72f, size.height * 0.34f)
                route.quadraticTo(size.width * 0.72f, end.y, size.width * 0.78f, end.y)
                route.lineTo(end.x, end.y)
                drawPath(route, accent.copy(alpha = 0.18f),
                    style = Stroke(10.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(route, accent,
                    style = Stroke(3.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawCircle(colors.surface, 4.5.dp.toPx(), start)
                drawCircle(accent, 4.5.dp.toPx(), start, style = Stroke(1.8.dp.toPx()))
                drawCircle(accent, 8.dp.toPx(), end)
                drawCircle(Color.White, 3.dp.toPx(), end)
                measure.setPath(route, false)
                val marker = measure.getPosition(measure.length * (0.13f + (progress?.value ?: 0.48f) * 0.74f))
                drawCircle(accent.copy(alpha = 0.20f), 10.dp.toPx(), marker)
                drawCircle(Color.White, 5.dp.toPx(), marker)
                drawCircle(accent, 3.dp.toPx(), marker)
            }
            Text("turn.", color = colors.primary, fontWeight = FontWeight.ExtraBold,
                style = if (compact) MaterialTheme.typography.displaySmall else MaterialTheme.typography.displayMedium)
            Text("Getting your maps ready…", color = colors.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium)
        }
    }
}

@Preview(widthDp = 390, heightDp = 800)
@Composable
private fun StartupScreenPreview() = TurnTheme { TurnStartupScreen() }

@Preview(widthDp = 650, heightDp = 340)
@Composable
private fun StartupScreenDarkPreview() = TurnTheme(darkTheme = true) { TurnStartupScreen() }
