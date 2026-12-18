package com.example.tputracking.presentation.scanner.components

import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.dp
import com.example.tputracking.ui.theme.GreenBright

@Composable
fun ScannerOverlay(
    isScanning: Boolean = true
) {
    val transition = rememberInfiniteTransition(label = "scanner_laser")
    val laserProgress by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2000, easing = LinearEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "laser_y"
    )

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            // Offscreen нужен, чтобы BlendMode.Clear корректно вырезал прозрачное окно на всех устройствах
            .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
    ) {
        drawRect(color = Color.Black.copy(alpha = 0.58f))

        val frameSize = minOf(size.width * 0.72f, 272.dp.toPx())
        val cornerRadius = 24.dp.toPx()
        val left = (size.width - frameSize) / 2f
        val top = (size.height - frameSize) / 2f
        val right = left + frameSize
        val bottom = top + frameSize

        // Прозрачное окно видоискателя
        drawRoundRect(
            color = Color.Transparent,
            topLeft = Offset(left, top),
            size = Size(frameSize, frameSize),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            blendMode = BlendMode.Clear
        )

        // Тонкий контур рамки
        drawRoundRect(
            color = Color.White.copy(alpha = 0.35f),
            topLeft = Offset(left, top),
            size = Size(frameSize, frameSize),
            cornerRadius = CornerRadius(cornerRadius, cornerRadius),
            style = Stroke(width = 1.5.dp.toPx())
        )

        // Акцентные уголки в фирменном цвете ТПУ
        val bracketLen = 28.dp.toPx()
        val bracketStroke = 4.dp.toPx()
        val inset = 2.dp.toPx()

        // Верхний левый
        drawLine(GreenBright, Offset(left + inset, top + bracketLen), Offset(left + inset, top + cornerRadius / 2f), bracketStroke, StrokeCap.Round)
        drawLine(GreenBright, Offset(left + cornerRadius / 2f, top + inset), Offset(left + bracketLen, top + inset), bracketStroke, StrokeCap.Round)

        // Верхний правый
        drawLine(GreenBright, Offset(right - bracketLen, top + inset), Offset(right - cornerRadius / 2f, top + inset), bracketStroke, StrokeCap.Round)
        drawLine(GreenBright, Offset(right - inset, top + cornerRadius / 2f), Offset(right - inset, top + bracketLen), bracketStroke, StrokeCap.Round)

        // Нижний левый
        drawLine(GreenBright, Offset(left + inset, bottom - bracketLen), Offset(left + inset, bottom - cornerRadius / 2f), bracketStroke, StrokeCap.Round)
        drawLine(GreenBright, Offset(left + cornerRadius / 2f, bottom - inset), Offset(left + bracketLen, bottom - inset), bracketStroke, StrokeCap.Round)

        // Нижний правый
        drawLine(GreenBright, Offset(right - bracketLen, bottom - inset), Offset(right - cornerRadius / 2f, bottom - inset), bracketStroke, StrokeCap.Round)
        drawLine(GreenBright, Offset(right - inset, bottom - cornerRadius / 2f), Offset(right - inset, bottom - bracketLen), bracketStroke, StrokeCap.Round)

        // Анимированная линия сканирования
        if (isScanning) {
            val paddingX = 20.dp.toPx()
            val paddingY = 22.dp.toPx()
            val lineY = top + paddingY + (frameSize - paddingY * 2f) * laserProgress

            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(
                        Color.Transparent,
                        GreenBright,
                        Color.White,
                        GreenBright,
                        Color.Transparent
                    ),
                    startX = left + paddingX,
                    endX = right - paddingX
                ),
                start = Offset(left + paddingX, lineY),
                end = Offset(right - paddingX, lineY),
                strokeWidth = 2.5.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }
}
