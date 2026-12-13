package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.ui.theme.CalmMint
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.WarmAmber
import com.example.ui.theme.WarmCoral
import kotlinx.coroutines.delay
import kotlin.math.sin
import kotlin.random.Random

@Composable
fun CartoonFaceAvatar(
    size: Dp,
    isSpeaking: Boolean = false,
    assistantVoiceLevel: Float = 0f,
    contentDescriptionText: String? = null,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(ObsidianSurfaceHigh)
            .border(1.dp, ObsidianOutline, CircleShape),
        contentAlignment = Alignment.Center
    ) {
        CartoonFaceCanvas(
            isSpeaking = isSpeaking,
            assistantVoiceLevel = assistantVoiceLevel,
            userVoiceLevel = 0f,
            isReconnecting = false,
            showOuterAura = false,
            enableFloat = false,
            headRadiusRatio = 0.44f,
            contentDescriptionText = contentDescriptionText.orEmpty(),
            modifier = Modifier.fillMaxSize()
        )
    }
}

@Composable
fun CartoonFaceCanvas(
    isSpeaking: Boolean,
    assistantVoiceLevel: Float,
    userVoiceLevel: Float,
    isReconnecting: Boolean,
    contentDescriptionText: String,
    modifier: Modifier = Modifier,
    showOuterAura: Boolean = true,
    enableFloat: Boolean = true,
    headRadiusRatio: Float = 0.35f
) {
    val infiniteTransition = rememberInfiniteTransition(label = "face_ambient")
    val floatPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "float_phase"
    )
    val speechJitterPhase by infiniteTransition.animateFloat(
        initialValue = 0f,
        targetValue = (2f * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 480),
            repeatMode = RepeatMode.Restart
        ),
        label = "speech_jitter"
    )

    var blinkTarget by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(Random.nextLong(2200L, 4800L))
            blinkTarget = 1f
            delay(115L)
            blinkTarget = 0f
            if (Random.nextFloat() < 0.25f) {
                delay(150L)
                blinkTarget = 1f
                delay(105L)
                blinkTarget = 0f
            }
        }
    }
    val blinkProgress by animateFloatAsState(
        targetValue = blinkTarget,
        animationSpec = tween(durationMillis = 90),
        label = "blink_anim"
    )

    var targetLookX by remember { mutableFloatStateOf(0f) }
    var targetLookY by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(isSpeaking) {
        while (true) {
            if (isSpeaking) {
                targetLookX = Random.nextFloat() * 0.36f - 0.18f
                targetLookY = Random.nextFloat() * 0.22f - 0.11f
                delay(Random.nextLong(900L, 1900L))
            } else {
                targetLookX = Random.nextFloat() * 0.9f - 0.45f
                targetLookY = Random.nextFloat() * 0.5f - 0.25f
                delay(Random.nextLong(1400L, 3000L))
            }
        }
    }
    val lookX by animateFloatAsState(
        targetValue = targetLookX,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "look_x"
    )
    val lookY by animateFloatAsState(
        targetValue = targetLookY,
        animationSpec = tween(durationMillis = 420, easing = FastOutSlowInEasing),
        label = "look_y"
    )

    val rawTargetMouth = if (isSpeaking) {
        val modulated = assistantVoiceLevel +
            (0.14f * (0.5f + 0.5f * sin(speechJitterPhase)))
        modulated.coerceIn(0.12f, 1f)
    } else {
        0f
    }
    val mouthOpenness by animateFloatAsState(
        targetValue = rawTargetMouth,
        animationSpec = tween(durationMillis = 75),
        label = "mouth_open"
    )

    val listeningPulse by animateFloatAsState(
        targetValue = if (!isSpeaking && !isReconnecting) userVoiceLevel.coerceIn(0f, 1f) else 0f,
        animationSpec = tween(durationMillis = 110),
        label = "listening_pulse"
    )

    Canvas(
        modifier = modifier.semantics {
            if (contentDescriptionText.isNotEmpty()) {
                contentDescription = contentDescriptionText
            }
        }
    ) {
        val w = size.width
        val h = size.height
        val floatOffsetY = if (enableFloat) sin(floatPhase) * (h * 0.015f) else 0f
        val cx = w / 2f
        val cy = h / 2f + floatOffsetY
        val headRadius = minOf(w, h) * headRadiusRatio

        if (showOuterAura) {
            val auraColor = when {
                isReconnecting -> WarmAmber.copy(alpha = 0.22f)
                isSpeaking -> WarmCoral.copy(alpha = 0.28f + mouthOpenness * 0.28f)
                else -> CalmMint.copy(alpha = 0.16f + listeningPulse * 0.25f)
            }
            val auraRadius = headRadius *
                (1.34f + if (isSpeaking) mouthOpenness * 0.18f else listeningPulse * 0.14f)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(auraColor, Color.Transparent),
                    center = Offset(cx, cy),
                    radius = auraRadius
                ),
                radius = auraRadius,
                center = Offset(cx, cy)
            )

            val ringStrokeWidth = (headRadius * 0.032f).coerceAtLeast(1.5f)
            val ringRadius = headRadius *
                (1.13f + if (isSpeaking) mouthOpenness * 0.06f else listeningPulse * 0.05f)
            drawCircle(
                color = when {
                    isReconnecting -> WarmAmber.copy(alpha = 0.45f)
                    isSpeaking -> WarmAmber.copy(alpha = 0.65f)
                    else -> CalmMint.copy(alpha = 0.35f + listeningPulse * 0.45f)
                },
                radius = ringRadius,
                center = Offset(cx, cy),
                style = Stroke(width = ringStrokeWidth)
            )
        }

        // Cute cartoon ears
        val earRadius = headRadius * 0.24f
        val earOffsetX = headRadius * 0.90f
        val earOffsetY = -headRadius * 0.12f
        val earOuterColor = Color(0xFFF0AD70)
        val earInnerColor = Color(0xFFD98752)

        listOf(-1f, 1f).forEach { side ->
            val earCenter = Offset(cx + side * earOffsetX, cy + earOffsetY)
            drawCircle(color = earOuterColor, radius = earRadius, center = earCenter)
            drawCircle(color = earInnerColor, radius = earRadius * 0.56f, center = earCenter)
        }

        // Cartoon head with warm radial shading
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color(0xFFFFDFB8),
                    Color(0xFFFFC990),
                    Color(0xFFEEA566)
                ),
                center = Offset(cx - headRadius * 0.22f, cy - headRadius * 0.28f),
                radius = headRadius * 1.45f
            ),
            radius = headRadius,
            center = Offset(cx, cy)
        )

        // Soft warm cheeks
        val cheekRadius = headRadius * 0.17f
        val cheekY = cy + headRadius * 0.16f
        val cheekSpread = headRadius * 0.54f
        listOf(-1f, 1f).forEach { side ->
            val cheekCenter = Offset(cx + side * cheekSpread, cheekY)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFFFF7D6B).copy(alpha = 0.42f),
                        Color.Transparent
                    ),
                    center = cheekCenter,
                    radius = cheekRadius
                ),
                radius = cheekRadius,
                center = cheekCenter
            )
        }

        // Expressive eyebrows
        val browLift = if (isSpeaking) -headRadius * (0.04f + mouthOpenness * 0.04f) else 0f
        val browY = cy - headRadius * 0.38f + browLift
        val eyeSpacing = headRadius * 0.38f
        val browWidth = headRadius * 0.24f
        val browStroke = (headRadius * 0.048f).coerceAtLeast(1.4f)
        val browColor = Color(0xFF5A3722)

        listOf(-1f, 1f).forEach { side ->
            val bx = cx + side * eyeSpacing
            val browPath = Path().apply {
                moveTo(bx - browWidth * 0.5f, browY + headRadius * 0.03f)
                quadraticTo(
                    bx,
                    browY - headRadius * 0.05f,
                    bx + browWidth * 0.5f,
                    browY + headRadius * 0.03f
                )
            }
            drawPath(
                path = browPath,
                color = browColor,
                style = Stroke(width = browStroke, cap = StrokeCap.Round)
            )
        }

        // Eyes
        val eyeY = cy - headRadius * 0.11f
        val eyeRadiusX = headRadius * 0.19f
        val eyeRadiusY = headRadius * 0.22f
        val minEyeHeight = (headRadius * 0.03f).coerceAtLeast(1.5f)
        val currentEyeHeight = (eyeRadiusY * 2f * (1f - blinkProgress)).coerceAtLeast(minEyeHeight)
        val eyeTop = eyeY - currentEyeHeight / 2f
        val blinkStroke = (headRadius * 0.042f).coerceAtLeast(1.4f)
        val rimStroke = (headRadius * 0.02f).coerceAtLeast(0.8f)

        listOf(-1f, 1f).forEach { side ->
            val ex = cx + side * eyeSpacing
            if (blinkProgress > 0.88f) {
                val blinkPath = Path().apply {
                    moveTo(ex - eyeRadiusX, eyeY)
                    quadraticTo(ex, eyeY + eyeRadiusY * 0.38f, ex + eyeRadiusX, eyeY)
                }
                drawPath(
                    path = blinkPath,
                    color = Color(0xFF2B1D16),
                    style = Stroke(width = blinkStroke, cap = StrokeCap.Round)
                )
            } else {
                val eyeRect = Rect(
                    offset = Offset(ex - eyeRadiusX, eyeTop),
                    size = Size(eyeRadiusX * 2f, currentEyeHeight)
                )
                val eyeClip = Path().apply {
                    addOval(eyeRect)
                }

                drawOval(
                    color = Color(0xFFFFFDF9),
                    topLeft = eyeRect.topLeft,
                    size = eyeRect.size
                )

                clipPath(eyeClip) {
                    val pupilRadius = eyeRadiusX * 0.58f
                    val pupilOffsetX = lookX * (eyeRadiusX * 0.42f)
                    val pupilOffsetY = lookY * (eyeRadiusY * 0.35f)
                    val pupilCenter = Offset(ex + pupilOffsetX, eyeY + pupilOffsetY)

                    drawCircle(
                        color = Color(0xFF1A1E2B),
                        radius = pupilRadius,
                        center = pupilCenter
                    )
                    drawCircle(
                        color = Color.White,
                        radius = pupilRadius * 0.34f,
                        center = Offset(
                            pupilCenter.x - pupilRadius * 0.30f,
                            pupilCenter.y - pupilRadius * 0.32f
                        )
                    )
                    drawCircle(
                        color = Color.White.copy(alpha = 0.7f),
                        radius = pupilRadius * 0.15f,
                        center = Offset(
                            pupilCenter.x + pupilRadius * 0.28f,
                            pupilCenter.y + pupilRadius * 0.28f
                        )
                    )
                }

                drawOval(
                    color = Color(0xFF472C1E).copy(alpha = 0.55f),
                    topLeft = eyeRect.topLeft,
                    size = eyeRect.size,
                    style = Stroke(width = rimStroke)
                )
            }
        }

        // Cute small rounded nose
        val noseY = cy + headRadius * 0.10f
        drawRoundRect(
            color = Color(0xFFE08C54),
            topLeft = Offset(cx - headRadius * 0.06f, noseY - headRadius * 0.04f),
            size = Size(headRadius * 0.12f, headRadius * 0.08f),
            cornerRadius = CornerRadius(headRadius * 0.05f, headRadius * 0.05f)
        )

        // Mouth
        val mouthCenterY = cy + headRadius * 0.40f
        val smileStroke = (headRadius * 0.048f).coerceAtLeast(1.5f)
        if (mouthOpenness < 0.06f) {
            val smileWidth = headRadius * 0.34f
            val smilePath = Path().apply {
                moveTo(cx - smileWidth, mouthCenterY - headRadius * 0.03f)
                quadraticTo(
                    cx,
                    mouthCenterY + headRadius * 0.15f,
                    cx + smileWidth,
                    mouthCenterY - headRadius * 0.03f
                )
            }
            drawPath(
                path = smilePath,
                color = Color(0xFF4A251B),
                style = Stroke(width = smileStroke, cap = StrokeCap.Round)
            )
        } else {
            val mouthHalfW = headRadius * (0.24f + mouthOpenness * 0.14f)
            val mouthH = headRadius * (0.12f + mouthOpenness * 0.30f)
            val mouthTop = mouthCenterY - mouthH * 0.42f
            val mouthRect = Rect(
                left = cx - mouthHalfW,
                top = mouthTop,
                right = cx + mouthHalfW,
                bottom = mouthTop + mouthH
            )
            val mouthPath = Path().apply {
                moveTo(mouthRect.left, mouthRect.top + mouthH * 0.22f)
                quadraticTo(
                    cx,
                    mouthRect.top - mouthH * 0.10f,
                    mouthRect.right,
                    mouthRect.top + mouthH * 0.22f
                )
                cubicTo(
                    mouthRect.right,
                    mouthRect.bottom + mouthH * 0.08f,
                    mouthRect.left,
                    mouthRect.bottom + mouthH * 0.08f,
                    mouthRect.left,
                    mouthRect.top + mouthH * 0.22f
                )
                close()
            }

            drawPath(path = mouthPath, color = Color(0xFF45161B))

            clipPath(mouthPath) {
                if (mouthOpenness > 0.25f) {
                    val cornerPx = headRadius * 0.05f
                    drawRoundRect(
                        color = Color(0xFFFFF8F2),
                        topLeft = Offset(cx - mouthHalfW * 0.68f, mouthRect.top - mouthH * 0.08f),
                        size = Size(mouthHalfW * 1.36f, mouthH * 0.28f),
                        cornerRadius = CornerRadius(cornerPx, cornerPx)
                    )
                }
                drawOval(
                    color = Color(0xFFFF7A7E),
                    topLeft = Offset(cx - mouthHalfW * 0.58f, mouthRect.bottom - mouthH * 0.46f),
                    size = Size(mouthHalfW * 1.16f, mouthH * 0.64f)
                )
            }

            val outlineStroke = (headRadius * 0.032f).coerceAtLeast(1.2f)
            drawPath(
                path = mouthPath,
                color = Color(0xFF3A1A14),
                style = Stroke(width = outlineStroke, cap = StrokeCap.Round)
            )
        }
    }
}
