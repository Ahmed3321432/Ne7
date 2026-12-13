package com.example.ui.screens

import androidx.activity.compose.BackHandler
import androidx.camera.view.PreviewView
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CallEnd
import androidx.compose.material.icons.rounded.DirectionsCar
import androidx.compose.material.icons.rounded.FlipCameraAndroid
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.StopScreenShare
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material.icons.rounded.Videocam
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.example.R
import com.example.live.ConnectionStatus
import com.example.ui.CallUiState
import com.example.ui.components.CartoonFaceCanvas
import com.example.ui.theme.CalmMint
import com.example.ui.theme.CrimsonHangup
import com.example.ui.theme.GreyMuteActive
import com.example.ui.theme.GreyMuteButton
import com.example.ui.theme.NoticeBg
import com.example.ui.theme.NoticeBorder
import com.example.ui.theme.NoticeText
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import java.util.Locale

@Composable
fun CallScreen(
    uiState: CallUiState,
    hasCameraPermission: Boolean,
    onPreviewViewReady: (PreviewView?) -> Unit,
    onToggleCameraEnabled: () -> Unit,
    onSwitchCamera: () -> Unit,
    onToggleScreenShare: () -> Unit,
    onToggleDrivingMode: () -> Unit,
    onToggleEnglishMode: () -> Unit,
    onToggleMute: () -> Unit,
    onHangUp: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onHangUp)

    val view = LocalView.current
    DisposableEffect(view, uiState.isDrivingMode) {
        view.keepScreenOn = uiState.isDrivingMode
        onDispose {
            view.keepScreenOn = false
        }
    }

    val isMicActivelyListening = !uiState.isMuted &&
        !uiState.isAssistantSpeaking &&
        uiState.connectionStatus == ConnectionStatus.CONNECTED

    val statusText = when {
        uiState.connectionStatus == ConnectionStatus.RECONNECTING ->
            stringResource(R.string.call_reconnecting)
        uiState.connectionStatus == ConnectionStatus.CONNECTING ->
            stringResource(R.string.call_connecting)
        uiState.isMuted ->
            stringResource(R.string.call_muted)
        uiState.isAssistantSpeaking ->
            stringResource(R.string.call_speaking)
        else ->
            stringResource(R.string.call_listening)
    }

    val statusDotColor = when {
        uiState.connectionStatus == ConnectionStatus.RECONNECTING -> WarmAmber
        uiState.connectionStatus == ConnectionStatus.CONNECTING -> TextSecondary
        uiState.isMuted -> TextSecondary
        uiState.isAssistantSpeaking -> WarmAmber
        else -> CalmMint
    }

    val showPreview = !uiState.isDrivingMode &&
        uiState.isCameraEnabled &&
        !uiState.cameraUnavailableNotice &&
        hasCameraPermission

    val muteCd = stringResource(R.string.cd_mute_button)
    val hangUpCd = stringResource(R.string.cd_hangup_button)
    val cameraToggleCd = stringResource(R.string.cd_camera_toggle)
    val cameraSwitchCd = stringResource(R.string.cd_camera_switch)
    val screenShareCd = stringResource(R.string.cd_screen_share_button)
    val drivingModeCd = stringResource(R.string.cd_driving_mode_button)
    val englishModeCd = stringResource(R.string.cd_english_mode_button)
    val previewCd = stringResource(R.string.cd_camera_preview)
    val faceCd = stringResource(R.string.cd_cartoon_face)

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF101522),
                        ObsidianVoid,
                        Color(0xFF0A0C12)
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .padding(horizontal = 20.dp, vertical = 16.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top area: Assistant name, timer, status indicator, and 120dp rounded camera preview in top corner
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (showPreview) {
                        Arrangement.SpaceBetween
                    } else {
                        Arrangement.Center
                    },
                    verticalAlignment = Alignment.Top
                ) {
                    Column(
                        horizontalAlignment = if (showPreview) {
                            Alignment.Start
                        } else {
                            Alignment.CenterHorizontally
                        },
                        modifier = Modifier.then(
                            if (showPreview) Modifier.weight(1f).padding(end = 12.dp) else Modifier
                        )
                    ) {
                        Text(
                            text = stringResource(R.string.call_assistant_name),
                            style = MaterialTheme.typography.headlineLarge,
                            color = TextPrimary
                        )

                        Spacer(modifier = Modifier.height(6.dp))

                        Text(
                            text = formatCallDuration(uiState.callDurationSeconds),
                            style = MaterialTheme.typography.titleLarge.copy(
                                fontFeatureSettings = "tnum",
                                letterSpacing = 1.5.sp
                            ),
                            color = TextSecondary
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        Surface(
                            color = ObsidianSurfaceHigh,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier.testTag("call_status_indicator")
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(8.dp)
                                        .background(statusDotColor, CircleShape)
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                                Text(
                                    text = statusText,
                                    style = MaterialTheme.typography.labelMedium,
                                    color = when {
                                        uiState.connectionStatus == ConnectionStatus.RECONNECTING -> WarmAmber
                                        isMicActivelyListening -> CalmMint
                                        else -> TextSecondary
                                    }
                                )
                            }
                        }
                    }

                    if (showPreview) {
                        Box(
                            modifier = Modifier
                                .size(120.dp)
                                .clip(RoundedCornerShape(18.dp))
                                .background(ObsidianSurfaceHigh)
                                .border(1.5.dp, ObsidianOutline, RoundedCornerShape(18.dp))
                                .semantics { contentDescription = previewCd }
                                .testTag("call_camera_preview")
                        ) {
                            AndroidView(
                                factory = { ctx ->
                                    PreviewView(ctx).apply {
                                        scaleType = PreviewView.ScaleType.FILL_CENTER
                                        implementationMode = PreviewView.ImplementationMode.COMPATIBLE
                                        onPreviewViewReady(this)
                                    }
                                },
                                update = { view ->
                                    onPreviewViewReady(view)
                                },
                                onRelease = {
                                    onPreviewViewReady(null)
                                },
                                modifier = Modifier.fillMaxSize()
                            )
                        }
                    }
                }

                AnimatedVisibility(
                    visible = !uiState.isDrivingMode && uiState.cameraUnavailableNotice,
                    enter = fadeIn(),
                    exit = fadeOut()
                ) {
                    Surface(
                        modifier = Modifier
                            .padding(top = 12.dp)
                            .border(1.dp, NoticeBorder, RoundedCornerShape(14.dp)),
                        color = NoticeBg,
                        shape = RoundedCornerShape(14.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.VideocamOff,
                                contentDescription = null,
                                tint = NoticeText,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = stringResource(R.string.call_camera_unavailable_notice),
                                style = MaterialTheme.typography.bodyMedium.copy(fontSize = 12.5.sp),
                                color = NoticeText,
                                textAlign = TextAlign.Center
                            )
                        }
                    }
                }
            }

            // Center: Large code-drawn animated cartoon face (never covered by thumbnail or controls)
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center
            ) {
                CartoonFaceCanvas(
                    isSpeaking = uiState.isAssistantSpeaking,
                    assistantVoiceLevel = uiState.assistantVoiceLevel,
                    userVoiceLevel = uiState.userVoiceLevel,
                    isReconnecting = uiState.connectionStatus == ConnectionStatus.RECONNECTING,
                    contentDescriptionText = faceCd,
                    modifier = Modifier.size(255.dp)
                )
            }

            // Compact feature toggles row above bottom call controls
            Row(
                modifier = Modifier.padding(bottom = if (uiState.isDrivingMode) 18.dp else 12.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!uiState.isDrivingMode) {
                    Surface(
                        onClick = onToggleScreenShare,
                        color = if (uiState.isScreenSharing) CalmMint.copy(alpha = 0.16f) else ObsidianSurfaceHigh,
                        shape = RoundedCornerShape(22.dp),
                        modifier = Modifier
                            .border(
                                width = 1.dp,
                                color = if (uiState.isScreenSharing) CalmMint else ObsidianOutline,
                                shape = RoundedCornerShape(22.dp)
                            )
                            .semantics { contentDescription = screenShareCd }
                            .testTag("screen_share_button")
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = if (uiState.isScreenSharing) {
                                    Icons.Rounded.StopScreenShare
                                } else {
                                    Icons.Rounded.ScreenShare
                                },
                                contentDescription = null,
                                tint = if (uiState.isScreenSharing) CalmMint else TextPrimary,
                                modifier = Modifier.size(17.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = stringResource(R.string.call_screen_share_button),
                                style = MaterialTheme.typography.labelLarge,
                                color = if (uiState.isScreenSharing) CalmMint else TextPrimary
                            )
                        }
                    }
                }

                Surface(
                    onClick = onToggleDrivingMode,
                    color = if (uiState.isDrivingMode) CalmMint.copy(alpha = 0.16f) else ObsidianSurfaceHigh,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .border(
                            width = 1.dp,
                            color = if (uiState.isDrivingMode) CalmMint else ObsidianOutline,
                            shape = RoundedCornerShape(22.dp)
                        )
                        .semantics { contentDescription = drivingModeCd }
                        .testTag("driving_mode_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.DirectionsCar,
                            contentDescription = null,
                            tint = if (uiState.isDrivingMode) CalmMint else TextPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.call_driving_mode_button),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (uiState.isDrivingMode) CalmMint else TextPrimary
                        )
                    }
                }

                Surface(
                    onClick = onToggleEnglishMode,
                    color = if (uiState.isEnglishMode) CalmMint.copy(alpha = 0.16f) else ObsidianSurfaceHigh,
                    shape = RoundedCornerShape(22.dp),
                    modifier = Modifier
                        .border(
                            width = 1.dp,
                            color = if (uiState.isEnglishMode) CalmMint else ObsidianOutline,
                            shape = RoundedCornerShape(22.dp)
                        )
                        .semantics { contentDescription = englishModeCd }
                        .testTag("call_english_mode_button")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Translate,
                            contentDescription = null,
                            tint = if (uiState.isEnglishMode) CalmMint else TextPrimary,
                            modifier = Modifier.size(17.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.english_mode_button),
                            style = MaterialTheme.typography.labelLarge,
                            color = if (uiState.isEnglishMode) CalmMint else TextPrimary
                        )
                    }
                }
            }

            // Bottom: Four round buttons normally, or two large Mute / End Call buttons in Driving Mode
            val primaryCircleSize = if (uiState.isDrivingMode) 88.dp else 58.dp
            val primaryIconSize = if (uiState.isDrivingMode) 36.dp else 25.dp
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 14.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically
            ) {
                if (!uiState.isDrivingMode) {
                    CallControlCircle(
                        icon = if (uiState.isCameraEnabled && hasCameraPermission) {
                            Icons.Rounded.Videocam
                        } else {
                            Icons.Rounded.VideocamOff
                        },
                        label = stringResource(R.string.call_camera_toggle),
                        contentDescription = cameraToggleCd,
                        containerColor = if (uiState.isCameraEnabled && hasCameraPermission) {
                            GreyMuteButton
                        } else {
                            GreyMuteActive
                        },
                        testTagName = "camera_toggle_button",
                        onClick = onToggleCameraEnabled
                    )

                    CallControlCircle(
                        icon = Icons.Rounded.FlipCameraAndroid,
                        label = stringResource(R.string.call_camera_switch),
                        contentDescription = cameraSwitchCd,
                        containerColor = GreyMuteButton,
                        enabled = showPreview,
                        testTagName = "camera_switch_button",
                        onClick = onSwitchCamera
                    )
                }

                CallControlCircle(
                    icon = if (uiState.isMuted) Icons.Rounded.MicOff else Icons.Rounded.Mic,
                    label = stringResource(
                        if (uiState.isMuted) R.string.call_unmute else R.string.call_mute
                    ),
                    contentDescription = muteCd,
                    containerColor = if (uiState.isMuted) GreyMuteActive else GreyMuteButton,
                    testTagName = "mute_button",
                    circleSize = primaryCircleSize,
                    iconSize = primaryIconSize,
                    onClick = onToggleMute
                )

                CallControlCircle(
                    icon = Icons.Rounded.CallEnd,
                    label = stringResource(R.string.call_hangup),
                    contentDescription = hangUpCd,
                    containerColor = CrimsonHangup,
                    testTagName = "hangup_button",
                    circleSize = primaryCircleSize,
                    iconSize = primaryIconSize,
                    onClick = onHangUp
                )
            }
        }
    }
}

@Composable
private fun CallControlCircle(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    contentDescription: String,
    containerColor: Color,
    testTagName: String,
    enabled: Boolean = true,
    circleSize: Dp = 58.dp,
    iconSize: Dp = 25.dp,
    onClick: () -> Unit
) {
    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Button(
            onClick = onClick,
            enabled = enabled,
            modifier = Modifier
                .testTag(testTagName)
                .semantics { this.contentDescription = contentDescription }
                .size(circleSize),
            shape = CircleShape,
            colors = ButtonDefaults.buttonColors(
                containerColor = containerColor,
                contentColor = Color.White,
                disabledContainerColor = containerColor.copy(alpha = 0.35f),
                disabledContentColor = Color.White.copy(alpha = 0.4f)
            ),
            elevation = ButtonDefaults.buttonElevation(
                defaultElevation = 6.dp,
                pressedElevation = 2.dp
            ),
            contentPadding = PaddingValues(0.dp)
        ) {
            Icon(
                imageVector = icon,
                contentDescription = contentDescription,
                tint = if (enabled) Color.White else Color.White.copy(alpha = 0.5f),
                modifier = Modifier.size(iconSize)
            )
        }
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (enabled) TextSecondary else TextMuted
        )
    }
}

private fun formatCallDuration(totalSeconds: Long): String {
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0) {
        String.format(Locale.US, "%02d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%02d:%02d", minutes, seconds)
    }
}
