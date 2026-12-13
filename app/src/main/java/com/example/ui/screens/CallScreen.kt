package com.example.ui.screens

import androidx.activity.compose.BackHandler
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
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.MicOff
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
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
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import java.util.Locale

@Composable
fun CallScreen(
    uiState: CallUiState,
    onToggleMute: () -> Unit,
    onHangUp: () -> Unit,
    modifier: Modifier = Modifier
) {
    BackHandler(onBack = onHangUp)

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

    val muteCd = stringResource(R.string.cd_mute_button)
    val hangUpCd = stringResource(R.string.cd_hangup_button)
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
            .padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 520.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // Top Header: Assistant name ("مساعدي"), running timer, small "سمعتك..." indicator
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 12.dp)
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

                AnimatedVisibility(
                    visible = uiState.cameraUnavailableNotice,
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

            // Center: Large code-drawn animated cartoon face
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
                    modifier = Modifier.size(290.dp)
                )
            }

            // Bottom: Two round buttons — Mute in grey, End Call in red
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 18.dp),
                horizontalArrangement = Arrangement.spacedBy(44.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Button(
                        onClick = onToggleMute,
                        modifier = Modifier
                            .testTag("mute_button")
                            .semantics { contentDescription = muteCd }
                            .size(68.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (uiState.isMuted) GreyMuteActive else GreyMuteButton,
                            contentColor = Color.White
                        ),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 6.dp,
                            pressedElevation = 2.dp
                        ),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = if (uiState.isMuted) {
                                Icons.Rounded.MicOff
                            } else {
                                Icons.Rounded.Mic
                            },
                            contentDescription = muteCd,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(
                            if (uiState.isMuted) R.string.call_unmute else R.string.call_mute
                        ),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }

                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Button(
                        onClick = onHangUp,
                        modifier = Modifier
                            .testTag("hangup_button")
                            .semantics { contentDescription = hangUpCd }
                            .size(68.dp),
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = CrimsonHangup,
                            contentColor = Color.White
                        ),
                        elevation = ButtonDefaults.buttonElevation(
                            defaultElevation = 8.dp,
                            pressedElevation = 2.dp
                        ),
                        contentPadding = PaddingValues(0.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.CallEnd,
                            contentDescription = hangUpCd,
                            tint = Color.White,
                            modifier = Modifier.size(28.dp)
                        )
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = stringResource(R.string.call_hangup),
                        style = MaterialTheme.typography.labelMedium,
                        color = TextSecondary
                    )
                }
            }
        }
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
