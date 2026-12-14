package com.example.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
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
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Call
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.Keyboard
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Translate
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.live.ConnectionStatus
import com.example.ui.CallUiState
import com.example.ui.ChatMessage
import com.example.ui.components.CartoonFaceAvatar
import com.example.ui.theme.AssistantBubbleLight
import com.example.ui.theme.AssistantBubbleSubtle
import com.example.ui.theme.AssistantBubbleText
import com.example.ui.theme.CalmMint
import com.example.ui.theme.ChatFieldBg
import com.example.ui.theme.ChatHeaderBg
import com.example.ui.theme.ChatInputBarBg
import com.example.ui.theme.ChatWallpaperBg
import com.example.ui.theme.NoticeBg
import com.example.ui.theme.NoticeBorder
import com.example.ui.theme.NoticeText
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.UserBubbleGreen
import com.example.ui.theme.UserBubbleSubtle
import com.example.ui.theme.UserBubbleText
import com.example.ui.theme.WarmAmber
import java.util.Locale

@Composable
fun ChatScreen(
    uiState: CallUiState,
    hasMicPermission: Boolean,
    onRequestMicPermission: () -> Unit,
    onOpenSetup: () -> Unit,
    onImportantNotificationsClick: () -> Unit,
    onToggleEnglishMode: () -> Unit,
    onCallClick: () -> Unit,
    onInputTextChanged: (String) -> Unit,
    onSendTextClick: () -> Unit,
    onStartVoiceRecording: () -> Boolean,
    onStopAndSendVoiceRecording: () -> Unit,
    onCancelVoiceRecording: () -> Unit,
    onToggleVoicePlayback: (ChatMessage.VoiceNoteMessage) -> Unit,
    modifier: Modifier = Modifier
) {
    val listState = rememberLazyListState()
    val focusRequester = remember { FocusRequester() }
    val keyboardController = LocalSoftwareKeyboardController.current
    val imeBottomPx = WindowInsets.ime.getBottom(LocalDensity.current)

    LaunchedEffect(uiState.messages.size, imeBottomPx > 0) {
        if (uiState.messages.isNotEmpty()) {
            listState.animateScrollToItem(uiState.messages.lastIndex)
        }
    }

    val effectiveConnectionStatus = if (uiState.isAlwaysListeningEnabled &&
        uiState.alwaysListeningStatus != ConnectionStatus.IDLE
    ) {
        when {
            uiState.alwaysListeningStatus == ConnectionStatus.RECONNECTING ||
                uiState.alwaysListeningStatus == ConnectionStatus.ERROR ||
                uiState.alwaysListeningStatus == ConnectionStatus.CONNECTING ->
                ConnectionStatus.RECONNECTING
            uiState.connectionStatus == ConnectionStatus.RECONNECTING ||
                uiState.connectionStatus == ConnectionStatus.ERROR ->
                ConnectionStatus.RECONNECTING
            uiState.alwaysListeningStatus == ConnectionStatus.CONNECTED ->
                ConnectionStatus.CONNECTED
            else -> uiState.connectionStatus
        }
    } else {
        uiState.connectionStatus
    }

    val isReconnectingState = effectiveConnectionStatus == ConnectionStatus.RECONNECTING ||
        effectiveConnectionStatus == ConnectionStatus.ERROR ||
        effectiveConnectionStatus == ConnectionStatus.CONNECTING

    val headerSubtitle = when {
        uiState.isRecordingVoiceNote -> stringResource(R.string.chat_status_listening)
        isReconnectingState -> stringResource(R.string.chat_status_reconnecting)
        uiState.isAssistantReplying -> stringResource(R.string.chat_status_thinking)
        effectiveConnectionStatus == ConnectionStatus.CONNECTED ->
            stringResource(R.string.chat_status_online)
        else -> stringResource(R.string.chat_status_reconnecting)
    }

    Scaffold(
        modifier = modifier
            .fillMaxSize()
            .navigationBarsPadding()
            .imePadding(),
        containerColor = ChatWallpaperBg,
        contentWindowInsets = WindowInsets(0),
        topBar = {
            ChatHeaderBar(
                assistantName = uiState.assistantName,
                subtitle = headerSubtitle,
                isAssistantSpeaking = uiState.playingVoiceNoteId != null &&
                    uiState.playingVoiceNoteId.startsWith("voice_"),
                isListening = uiState.isRecordingVoiceNote,
                isReconnecting = isReconnectingState,
                isEnglishMode = uiState.isEnglishMode,
                onOpenSetup = onOpenSetup,
                onImportantNotificationsClick = onImportantNotificationsClick,
                onToggleEnglishMode = onToggleEnglishMode,
                onCallClick = onCallClick
            )
        },
        bottomBar = {
            ChatBottomInputBar(
                inputText = uiState.inputText,
                isRecording = uiState.isRecordingVoiceNote,
                hasMicPermission = hasMicPermission,
                focusRequester = focusRequester,
                onRequestMicPermission = onRequestMicPermission,
                onKeyboardClick = {
                    focusRequester.requestFocus()
                    keyboardController?.show()
                },
                onInputTextChanged = onInputTextChanged,
                onSendClick = onSendTextClick,
                onStartVoiceRecording = onStartVoiceRecording,
                onStopAndSendVoiceRecording = onStopAndSendVoiceRecording,
                onCancelVoiceRecording = onCancelVoiceRecording
            )
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF0C1018),
                            ChatWallpaperBg,
                            Color(0xFF090B10)
                        )
                    )
                )
        ) {
            if (uiState.messages.isEmpty()) {
                EmptyChatState(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 32.dp)
                )
            } else {
                LazyColumn(
                    state = listState,
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    items(
                        items = uiState.messages,
                        key = { it.id }
                    ) { message ->
                        ChatMessageRow(
                            message = message,
                            playingVoiceNoteId = uiState.playingVoiceNoteId,
                            playingProgress = uiState.playingProgress,
                            onToggleVoicePlayback = onToggleVoicePlayback,
                            onOpenSetup = onOpenSetup
                        )
                    }
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = !uiState.chatNoticeMessage.isNullOrBlank(),
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            ) {
                Surface(
                    color = NoticeBg,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.border(1.dp, NoticeBorder, RoundedCornerShape(14.dp))
                ) {
                    Text(
                        text = uiState.chatNoticeMessage.orEmpty(),
                        style = MaterialTheme.typography.bodyMedium,
                        color = NoticeText,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp)
                    )
                }
            }

            androidx.compose.animation.AnimatedVisibility(
                visible = uiState.isRecordingVoiceNote,
                enter = fadeIn(),
                exit = fadeOut(),
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .padding(bottom = 10.dp)
            ) {
                ListeningIndicatorPill(durationMs = uiState.recordingDurationMs)
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ChatHeaderBar(
    assistantName: String,
    subtitle: String,
    isAssistantSpeaking: Boolean,
    isListening: Boolean,
    isReconnecting: Boolean,
    isEnglishMode: Boolean,
    onOpenSetup: () -> Unit,
    onImportantNotificationsClick: () -> Unit,
    onToggleEnglishMode: () -> Unit,
    onCallClick: () -> Unit
) {
    val callCd = stringResource(R.string.cd_call_button)
    val importantCd = stringResource(R.string.cd_important_button)
    val englishCd = stringResource(R.string.cd_english_mode_button)

    Surface(
        color = ChatHeaderBg,
        tonalElevation = 4.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth().statusBarsPadding()) {
            // Explicit physical LTR row: avatar + name on left, actions + phone icon on right
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f).padding(end = 6.dp)
                    ) {
                        CartoonFaceAvatar(
                            size = 44.dp,
                            isSpeaking = isAssistantSpeaking,
                            assistantVoiceLevel = if (isAssistantSpeaking) 0.55f else 0f,
                            contentDescriptionText = stringResource(R.string.cd_cartoon_face)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                            Column(
                                modifier = Modifier
                                    .testTag("assistant_name_header")
                                    .combinedClickable(
                                        onClick = {},
                                        onLongClick = onOpenSetup
                                    )
                                    .padding(vertical = 2.dp)
                            ) {
                                Text(
                                    text = assistantName,
                                    style = MaterialTheme.typography.titleLarge,
                                    color = TextPrimary,
                                    maxLines = 1
                                )
                                Text(
                                    text = subtitle,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 12.sp),
                                    maxLines = 1,
                                    color = when {
                                        isListening -> CalmMint
                                        isReconnecting -> WarmAmber
                                        else -> TextSecondary
                                    }
                                )
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Surface(
                            onClick = onToggleEnglishMode,
                            color = if (isEnglishMode) CalmMint.copy(alpha = 0.16f) else ObsidianSurfaceHigh,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .testTag("english_mode_button")
                                .semantics { contentDescription = englishCd }
                                .border(
                                    width = 1.dp,
                                    color = if (isEnglishMode) CalmMint else ObsidianOutline,
                                    shape = RoundedCornerShape(20.dp)
                                )
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Translate,
                                    contentDescription = null,
                                    tint = if (isEnglishMode) CalmMint else TextSecondary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.english_mode_button),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = if (isEnglishMode) CalmMint else TextPrimary
                                )
                            }
                        }

                        Surface(
                            onClick = onImportantNotificationsClick,
                            color = ObsidianSurfaceHigh,
                            shape = RoundedCornerShape(20.dp),
                            modifier = Modifier
                                .testTag("important_notifications_button")
                                .semantics { contentDescription = importantCd }
                                .border(1.dp, ObsidianOutline, RoundedCornerShape(20.dp))
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.NotificationsActive,
                                    contentDescription = null,
                                    tint = WarmAmber,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(modifier = Modifier.width(4.dp))
                                Text(
                                    text = stringResource(R.string.chat_important_button),
                                    style = MaterialTheme.typography.labelMedium,
                                    color = TextPrimary
                                )
                            }
                        }

                        IconButton(
                            onClick = onCallClick,
                            modifier = Modifier
                                .testTag("call_button")
                                .size(48.dp)
                                .clip(CircleShape)
                                .background(ObsidianSurfaceHigh)
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Call,
                                contentDescription = callCd,
                                tint = CalmMint,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.55f), thickness = 1.dp)
        }
    }
}

@Composable
private fun EmptyChatState(modifier: Modifier = Modifier) {
    Column(
        modifier = modifier.widthIn(max = 320.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        CartoonFaceAvatar(
            size = 96.dp,
            contentDescriptionText = stringResource(R.string.cd_cartoon_face)
        )
        Spacer(modifier = Modifier.height(14.dp))
        Surface(
            color = ObsidianSurfaceHigh.copy(alpha = 0.85f),
            shape = RoundedCornerShape(18.dp),
            modifier = Modifier.border(1.dp, ObsidianOutline, RoundedCornerShape(18.dp))
        ) {
            Text(
                text = stringResource(R.string.chat_empty_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp)
            )
        }
    }
}

@Composable
private fun ListeningIndicatorPill(durationMs: Long) {
    val pulse by rememberInfiniteTransition(label = "mic_pill_pulse").animateFloat(
        initialValue = 0.5f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 550, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "dot_alpha"
    )

    Surface(
        color = ObsidianSurfaceHigh,
        shape = RoundedCornerShape(24.dp),
        tonalElevation = 6.dp,
        modifier = Modifier
            .testTag("listening_indicator")
            .border(1.dp, CalmMint.copy(alpha = 0.5f), RoundedCornerShape(24.dp))
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(9.dp)
                    .background(CalmMint.copy(alpha = pulse), CircleShape)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.chat_mic_holding),
                style = MaterialTheme.typography.labelMedium,
                color = CalmMint
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = formatVoiceDuration(durationMs),
                style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"),
                color = TextSecondary
            )
        }
    }
}

@Composable
private fun ChatMessageRow(
    message: ChatMessage,
    playingVoiceNoteId: String?,
    playingProgress: Float,
    onToggleVoicePlayback: (ChatMessage.VoiceNoteMessage) -> Unit,
    onOpenSetup: () -> Unit
) {
    // Physical LTR row ensures user bubbles stay on physical right
    // and assistant bubbles + small avatar stay on physical left.
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (message.isFromUser) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Bottom
        ) {
            if (!message.isFromUser) {
                CartoonFaceAvatar(
                    size = 32.dp,
                    isSpeaking = message is ChatMessage.VoiceNoteMessage &&
                        playingVoiceNoteId == message.id,
                    assistantVoiceLevel = if (message is ChatMessage.VoiceNoteMessage &&
                        playingVoiceNoteId == message.id
                    ) {
                        0.6f
                    } else {
                        0f
                    },
                    modifier = Modifier.padding(bottom = 2.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
            }

            val bubbleShape = if (message.isFromUser) {
                RoundedCornerShape(
                    topStart = 18.dp,
                    topEnd = 4.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 18.dp
                )
            } else {
                RoundedCornerShape(
                    topStart = 4.dp,
                    topEnd = 18.dp,
                    bottomStart = 18.dp,
                    bottomEnd = 18.dp
                )
            }

            val bubbleBg = if (message.isFromUser) UserBubbleGreen else AssistantBubbleLight
            val primaryColor = if (message.isFromUser) UserBubbleText else AssistantBubbleText
            val subtleColor = if (message.isFromUser) UserBubbleSubtle else AssistantBubbleSubtle

            Surface(
                color = bubbleBg,
                shape = bubbleShape,
                tonalElevation = 2.dp,
                modifier = Modifier.widthIn(min = 110.dp, max = 286.dp)
            ) {
                CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                    when (message) {
                        is ChatMessage.TextMessage -> {
                            Column(
                                modifier = Modifier.padding(
                                    horizontal = 14.dp,
                                    vertical = 9.dp
                                )
                            ) {
                                Text(
                                    text = message.text,
                                    style = MaterialTheme.typography.bodyLarge.copy(
                                        textDirection = TextDirection.ContentOrRtl
                                    ),
                                    color = primaryColor
                                )
                                if (!message.isFromUser && message.showKeyButton) {
                                    Spacer(modifier = Modifier.height(8.dp))
                                    Surface(
                                        onClick = onOpenSetup,
                                        color = Color(0xFF131823),
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.testTag("error_key_button")
                                    ) {
                                        Row(
                                            modifier = Modifier.padding(
                                                horizontal = 12.dp,
                                                vertical = 6.dp
                                            ),
                                            verticalAlignment = Alignment.CenterVertically
                                        ) {
                                            Icon(
                                                imageVector = Icons.Rounded.Key,
                                                contentDescription = null,
                                                tint = CalmMint,
                                                modifier = Modifier.size(15.dp)
                                            )
                                            Spacer(modifier = Modifier.width(6.dp))
                                            Text(
                                                text = stringResource(R.string.error_key_button),
                                                style = MaterialTheme.typography.labelMedium,
                                                color = CalmMint
                                            )
                                        }
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = message.timestampLabel,
                                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                                    color = subtleColor,
                                    modifier = Modifier.align(Alignment.End)
                                )
                            }
                        }

                        is ChatMessage.VoiceNoteMessage -> {
                            val isPlaying = playingVoiceNoteId == message.id
                            val progress = if (isPlaying) playingProgress else 0f
                            VoiceNoteBubbleContent(
                                message = message,
                                isPlaying = isPlaying,
                                progress = progress,
                                primaryColor = primaryColor,
                                subtleColor = subtleColor,
                                accentColor = if (message.isFromUser) CalmMint else Color(0xFF0E6B53),
                                onPlayClick = { onToggleVoicePlayback(message) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun VoiceNoteBubbleContent(
    message: ChatMessage.VoiceNoteMessage,
    isPlaying: Boolean,
    progress: Float,
    primaryColor: Color,
    subtleColor: Color,
    accentColor: Color,
    onPlayClick: () -> Unit
) {
    val playCd = if (isPlaying) {
        stringResource(R.string.cd_pause_voice_note)
    } else {
        stringResource(R.string.cd_play_voice_note)
    }

    // Keep voice note controls cleanly ordered L->R (Play triangle, waveform, duration)
    CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 8.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth()
            ) {
                Box(
                    modifier = Modifier
                        .size(44.dp)
                        .clip(CircleShape)
                        .background(accentColor.copy(alpha = if (message.isFromUser) 0.24f else 0.16f))
                        .clickable(onClick = onPlayClick)
                        .semantics { contentDescription = playCd },
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        imageVector = if (isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
                        contentDescription = playCd,
                        tint = if (message.isFromUser) Color.White else accentColor,
                        modifier = Modifier.size(26.dp)
                    )
                }

                Spacer(modifier = Modifier.width(10.dp))

                WaveformBars(
                    peaks = message.waveform,
                    progress = progress,
                    playedColor = if (message.isFromUser) CalmMint else accentColor,
                    unplayedColor = subtleColor.copy(alpha = 0.45f),
                    modifier = Modifier
                        .weight(1f)
                        .height(30.dp)
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 4.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = formatVoiceDuration(message.durationMs),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontSize = 11.5.sp,
                        fontFeatureSettings = "tnum"
                    ),
                    color = primaryColor.copy(alpha = 0.85f)
                )
                Text(
                    text = message.timestampLabel,
                    style = MaterialTheme.typography.labelMedium.copy(fontSize = 11.sp),
                    color = subtleColor
                )
            }
        }
    }
}

@Composable
private fun WaveformBars(
    peaks: List<Float>,
    progress: Float,
    playedColor: Color,
    unplayedColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (peaks.isEmpty()) return@Canvas
        val barCount = peaks.size
        val slotWidth = size.width / barCount
        val barWidth = (slotWidth * 0.56f).coerceAtLeast(2.dp.toPx())
        val corner = CornerRadius(barWidth / 2f, barWidth / 2f)

        peaks.forEachIndexed { index, rawPeak ->
            val fraction = (index + 1).toFloat() / barCount.toFloat()
            val barColor = if (progress > 0f && fraction <= progress) playedColor else unplayedColor
            val barHeight = (size.height * rawPeak.coerceIn(0.16f, 1f))
                .coerceAtLeast(4.dp.toPx())
            val x = index * slotWidth + (slotWidth - barWidth) / 2f
            val y = (size.height - barHeight) / 2f

            drawRoundRect(
                color = barColor,
                topLeft = Offset(x, y),
                size = Size(barWidth, barHeight),
                cornerRadius = corner
            )
        }
    }
}

@Composable
private fun ChatBottomInputBar(
    inputText: String,
    isRecording: Boolean,
    hasMicPermission: Boolean,
    focusRequester: FocusRequester,
    onRequestMicPermission: () -> Unit,
    onKeyboardClick: () -> Unit,
    onInputTextChanged: (String) -> Unit,
    onSendClick: () -> Unit,
    onStartVoiceRecording: () -> Boolean,
    onStopAndSendVoiceRecording: () -> Unit,
    onCancelVoiceRecording: () -> Unit
) {
    val micScale by animateFloatAsState(
        targetValue = if (isRecording) 1.18f else 1f,
        animationSpec = tween(durationMillis = 140),
        label = "mic_hold_scale"
    )
    val keyboardCd = stringResource(R.string.cd_keyboard_button)
    val sendCd = stringResource(R.string.cd_send_button)
    val micCd = stringResource(R.string.cd_mic_hold_button)

    Surface(
        color = ChatInputBarBg,
        tonalElevation = 6.dp
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f), thickness = 1.dp)

            // Physical LTR row: Keyboard icon on left, Text field in middle, Mic button on right
            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    // Left: Keyboard icon
                    IconButton(
                        onClick = onKeyboardClick,
                        modifier = Modifier
                            .testTag("keyboard_button")
                            .size(48.dp)
                            .clip(CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Keyboard,
                            contentDescription = keyboardCd,
                            tint = TextSecondary,
                            modifier = Modifier.size(24.dp)
                        )
                    }

                    Spacer(modifier = Modifier.width(6.dp))

                    // Middle: Arabic RTL text field + Send button when typing
                    Surface(
                        color = ChatFieldBg,
                        shape = RoundedCornerShape(24.dp),
                        modifier = Modifier
                            .weight(1f)
                            .border(1.dp, ObsidianOutline, RoundedCornerShape(24.dp))
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                        ) {
                            if (inputText.isNotBlank()) {
                                IconButton(
                                    onClick = onSendClick,
                                    modifier = Modifier
                                        .testTag("send_button")
                                        .size(38.dp)
                                        .clip(CircleShape)
                                        .background(CalmMint)
                                ) {
                                    Icon(
                                        imageVector = Icons.AutoMirrored.Rounded.Send,
                                        contentDescription = sendCd,
                                        tint = ObsidianVoid,
                                        modifier = Modifier.size(18.dp)
                                    )
                                }
                                Spacer(modifier = Modifier.width(8.dp))
                            }

                            CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Rtl) {
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .padding(vertical = 6.dp),
                                    contentAlignment = Alignment.CenterStart
                                ) {
                                    if (inputText.isEmpty()) {
                                        Text(
                                            text = stringResource(R.string.chat_input_placeholder),
                                            style = MaterialTheme.typography.bodyLarge,
                                            color = TextSecondary.copy(alpha = 0.7f),
                                            maxLines = 1
                                        )
                                    }
                                    BasicTextField(
                                        value = inputText,
                                        onValueChange = onInputTextChanged,
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .testTag("chat_text_input")
                                            .focusRequester(focusRequester),
                                        textStyle = MaterialTheme.typography.bodyLarge.copy(
                                            color = TextPrimary,
                                            textDirection = TextDirection.ContentOrRtl
                                        ),
                                        cursorBrush = SolidColor(CalmMint),
                                        maxLines = 4,
                                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                                        keyboardActions = KeyboardActions(
                                            onSend = { onSendClick() }
                                        )
                                    )
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    // Right: Hold-to-record Mic button
                    Box(
                        modifier = Modifier
                            .testTag("mic_hold_button")
                            .size(50.dp)
                            .scale(micScale)
                            .clip(CircleShape)
                            .background(if (isRecording) WarmAmber else CalmMint)
                            .pointerInput(hasMicPermission) {
                                detectTapGestures(
                                    onPress = {
                                        if (!hasMicPermission) {
                                            onRequestMicPermission()
                                            return@detectTapGestures
                                        }
                                        val started = onStartVoiceRecording()
                                        if (!started) return@detectTapGestures
                                        val released = tryAwaitRelease()
                                        if (released) {
                                            onStopAndSendVoiceRecording()
                                        } else {
                                            onCancelVoiceRecording()
                                        }
                                    }
                                )
                            }
                            .semantics { contentDescription = micCd },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Mic,
                            contentDescription = micCd,
                            tint = ObsidianVoid,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

private fun formatVoiceDuration(durationMs: Long): String {
    val totalSeconds = (durationMs / 1000L).coerceAtLeast(0L)
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return String.format(Locale.US, "%d:%02d", minutes, seconds)
}
