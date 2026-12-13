package com.example.ui.screens

import android.app.TimePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Alarm
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.BubbleChart
import androidx.compose.material.icons.rounded.ChevronLeft
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Hearing
import androidx.compose.material.icons.rounded.Key
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.Psychology
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.calls.ScheduledCall
import com.example.live.AVAILABLE_LIVE_VOICES
import com.example.live.PersonaOption
import com.example.ui.components.CartoonFaceAvatar
import com.example.ui.theme.CalmMint
import com.example.ui.theme.ChatFieldBg
import com.example.ui.theme.CrimsonHangup
import com.example.ui.theme.ObsidianOutline
import com.example.ui.theme.ObsidianSurface
import com.example.ui.theme.ObsidianSurfaceHigh
import com.example.ui.theme.ObsidianVoid
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import com.example.ui.theme.WarmAmber
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun SetupScreen(
    initialKey: String,
    initialAssistantName: String,
    initialUserName: String,
    canCancel: Boolean,
    scheduledCalls: List<ScheduledCall>,
    dailySummaryHour: Int,
    dailySummaryMinute: Int,
    selectedVoiceName: String,
    selectedPersona: PersonaOption,
    isNotificationAccessEnabled: Boolean,
    isScreenReaderEnabled: Boolean,
    isFloatingBubbleEnabled: Boolean,
    isAlwaysListeningEnabled: Boolean,
    onSaveSetup: (key: String, assistantName: String, userName: String) -> Unit,
    onOpenMemory: () -> Unit,
    onCancelScheduledCall: (Int) -> Unit,
    onUpdateDailySummaryTime: (Int, Int) -> Unit,
    onSelectVoice: (String) -> Unit,
    onSelectPersona: (PersonaOption) -> Unit,
    onOpenNotificationAccessSettings: () -> Unit,
    onOpenScreenReaderSettings: () -> Unit,
    onToggleFloatingBubble: (Boolean) -> Unit,
    onToggleAlwaysListening: (Boolean) -> Unit,
    onCancel: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (canCancel) {
        BackHandler(onBack = onCancel)
    }

    val context = LocalContext.current
    var keyText by remember(initialKey) { mutableStateOf(initialKey) }
    var assistantNameText by remember(initialAssistantName) { mutableStateOf(initialAssistantName) }
    var userNameText by remember(initialUserName) { mutableStateOf(initialUserName) }
    var showVoiceDialog by remember { mutableStateOf(false) }
    var showPersonaDialog by remember { mutableStateOf(false) }

    val trimmed = keyText.trim()
    val timeFormatter = remember { SimpleDateFormat("dd/MM - hh:mm a", Locale("ar", "EG")) }
    val scrollState = rememberScrollState()

    val selectedVoiceObj = AVAILABLE_LIVE_VOICES.firstOrNull { it.name == selectedVoiceName }
        ?: AVAILABLE_LIVE_VOICES.first()

    val formattedDailyTime = remember(dailySummaryHour, dailySummaryMinute) {
        String.format(Locale.US, "%02d:%02d", dailySummaryHour, dailySummaryMinute)
    }

    Box(
        modifier = modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF101522),
                        ObsidianVoid
                    )
                )
            )
            .windowInsetsPadding(WindowInsets.safeDrawing)
            .imePadding()
            .verticalScroll(scrollState)
            .padding(horizontal = 24.dp, vertical = 20.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 440.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ObsidianOutline, RoundedCornerShape(24.dp))
                    .background(Color(0xFF131823), RoundedCornerShape(24.dp))
                    .padding(horizontal = 22.dp, vertical = 28.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center
            ) {
                CartoonFaceAvatar(
                    size = 76.dp,
                    contentDescriptionText = stringResource(R.string.cd_cartoon_face)
                )

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.setup_title),
                    style = MaterialTheme.typography.headlineSmall,
                    color = TextPrimary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(8.dp))

                Text(
                    text = stringResource(R.string.setup_subtitle),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )

                Spacer(modifier = Modifier.height(20.dp))

                OutlinedTextField(
                    value = keyText,
                    onValueChange = { keyText = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("api_key_input"),
                    singleLine = true,
                    placeholder = {
                        Text(
                            text = stringResource(R.string.setup_input_hint),
                            style = MaterialTheme.typography.bodyLarge.copy(
                                textDirection = TextDirection.Ltr
                            ),
                            color = TextSecondary.copy(alpha = 0.5f)
                        )
                    },
                    leadingIcon = {
                        Icon(
                            imageVector = Icons.Rounded.Key,
                            contentDescription = null,
                            tint = CalmMint
                        )
                    },
                    textStyle = MaterialTheme.typography.bodyLarge.copy(
                        color = TextPrimary,
                        textDirection = TextDirection.Ltr
                    ),
                    shape = RoundedCornerShape(16.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedContainerColor = ChatFieldBg,
                        unfocusedContainerColor = ChatFieldBg,
                        focusedBorderColor = CalmMint,
                        unfocusedBorderColor = ObsidianOutline,
                        cursorColor = CalmMint
                    ),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                    keyboardActions = KeyboardActions(
                        onDone = {
                            if (trimmed.isNotEmpty()) {
                                onSaveSetup(trimmed, assistantNameText, userNameText)
                            }
                        }
                    )
                )

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedTextField(
                        value = assistantNameText,
                        onValueChange = { assistantNameText = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("assistant_name_input"),
                        singleLine = true,
                        label = {
                            Text(
                                text = stringResource(R.string.setup_assistant_name_label),
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = TextPrimary,
                            textDirection = TextDirection.ContentOrRtl
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = ChatFieldBg,
                            unfocusedContainerColor = ChatFieldBg,
                            focusedBorderColor = CalmMint,
                            unfocusedBorderColor = ObsidianOutline,
                            focusedLabelColor = CalmMint,
                            unfocusedLabelColor = TextSecondary,
                            cursorColor = CalmMint
                        )
                    )

                    OutlinedTextField(
                        value = userNameText,
                        onValueChange = { userNameText = it },
                        modifier = Modifier
                            .weight(1f)
                            .testTag("user_name_input"),
                        singleLine = true,
                        label = {
                            Text(
                                text = stringResource(R.string.setup_user_name_label),
                                style = MaterialTheme.typography.labelMedium
                            )
                        },
                        leadingIcon = {
                            Icon(
                                imageVector = Icons.Rounded.Person,
                                contentDescription = null,
                                tint = TextSecondary,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = TextPrimary,
                            textDirection = TextDirection.ContentOrRtl
                        ),
                        shape = RoundedCornerShape(14.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedContainerColor = ChatFieldBg,
                            unfocusedContainerColor = ChatFieldBg,
                            focusedBorderColor = CalmMint,
                            unfocusedBorderColor = ObsidianOutline,
                            focusedLabelColor = CalmMint,
                            unfocusedLabelColor = TextSecondary,
                            cursorColor = CalmMint
                        )
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                TextButton(
                    onClick = onOpenMemory,
                    modifier = Modifier.testTag("open_memory_button")
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Psychology,
                        contentDescription = null,
                        tint = CalmMint,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.setup_memory_button),
                        style = MaterialTheme.typography.labelLarge,
                        color = CalmMint
                    )
                }

                Spacer(modifier = Modifier.height(10.dp))

                Button(
                    onClick = {
                        if (trimmed.isNotEmpty()) {
                            onSaveSetup(trimmed, assistantNameText, userNameText)
                        }
                    },
                    enabled = trimmed.isNotEmpty(),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(54.dp)
                        .testTag("save_api_key_button"),
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CalmMint,
                        contentColor = ObsidianVoid,
                        disabledContainerColor = CalmMint.copy(alpha = 0.3f),
                        disabledContentColor = ObsidianVoid.copy(alpha = 0.5f)
                    ),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    Text(
                        text = stringResource(R.string.setup_save_button),
                        style = MaterialTheme.typography.labelLarge
                    )
                }

                Spacer(modifier = Modifier.height(16.dp))

                Text(
                    text = stringResource(R.string.setup_get_key_hint),
                    style = MaterialTheme.typography.bodyMedium,
                    color = TextSecondary,
                    textAlign = TextAlign.Center
                )
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Assistant Settings card: Voice, Persona, Daily Summary Time, Notification Access, Floating Bubble
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .border(1.dp, ObsidianOutline, RoundedCornerShape(20.dp))
                    .background(ObsidianSurface, RoundedCornerShape(20.dp))
                    .padding(vertical = 6.dp)
            ) {
                SetupOptionRow(
                    icon = Icons.Rounded.GraphicEq,
                    iconTint = CalmMint,
                    title = stringResource(R.string.setup_voice_label),
                    subtitle = "${selectedVoiceObj.name} (${selectedVoiceObj.description})",
                    testTagName = "voice_picker_button",
                    onClick = { showVoiceDialog = true }
                )

                HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f))

                SetupOptionRow(
                    icon = Icons.Rounded.AutoAwesome,
                    iconTint = WarmAmber,
                    title = stringResource(R.string.setup_persona_label),
                    subtitle = selectedPersona.displayLabel,
                    testTagName = "persona_picker_button",
                    onClick = { showPersonaDialog = true }
                )

                HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f))

                SetupOptionRow(
                    icon = Icons.Rounded.Schedule,
                    iconTint = CalmMint,
                    title = stringResource(R.string.setup_daily_summary_label),
                    subtitle = formattedDailyTime,
                    testTagName = "daily_summary_time_button",
                    onClick = {
                        TimePickerDialog(
                            context,
                            { _, hourOfDay, minute ->
                                onUpdateDailySummaryTime(hourOfDay, minute)
                            },
                            dailySummaryHour,
                            dailySummaryMinute,
                            true
                        ).show()
                    }
                )

                HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f))

                SetupOptionRow(
                    icon = Icons.Rounded.NotificationsActive,
                    iconTint = if (isNotificationAccessEnabled) CalmMint else WarmAmber,
                    title = stringResource(R.string.setup_notification_access_title),
                    subtitle = stringResource(
                        if (isNotificationAccessEnabled) {
                            R.string.setup_notification_access_enabled
                        } else {
                            R.string.setup_notification_access_disabled
                        }
                    ),
                    testTagName = "notification_access_button",
                    onClick = onOpenNotificationAccessSettings
                )

                HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f))

                SetupOptionRow(
                    icon = Icons.Rounded.Visibility,
                    iconTint = if (isScreenReaderEnabled) CalmMint else WarmAmber,
                    title = stringResource(R.string.setup_screen_reader_title),
                    subtitle = stringResource(
                        if (isScreenReaderEnabled) {
                            R.string.setup_notification_access_enabled
                        } else {
                            R.string.setup_notification_access_disabled
                        }
                    ),
                    testTagName = "screen_reader_button",
                    onClick = onOpenScreenReaderSettings
                )

                HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.BubbleChart,
                            contentDescription = null,
                            tint = CalmMint,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.setup_floating_bubble_label),
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                    }
                    Switch(
                        checked = isFloatingBubbleEnabled,
                        onCheckedChange = onToggleFloatingBubble,
                        modifier = Modifier.testTag("floating_bubble_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianVoid,
                            checkedTrackColor = CalmMint,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = ObsidianSurfaceHigh
                        )
                    )
                }

                HorizontalDivider(color = ObsidianOutline.copy(alpha = 0.5f))

                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Hearing,
                            contentDescription = null,
                            tint = CalmMint,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Text(
                            text = stringResource(R.string.setup_always_listening_label),
                            style = MaterialTheme.typography.titleSmall,
                            color = TextPrimary
                        )
                    }
                    Switch(
                        checked = isAlwaysListeningEnabled,
                        onCheckedChange = onToggleAlwaysListening,
                        modifier = Modifier.testTag("always_listening_switch"),
                        colors = SwitchDefaults.colors(
                            checkedThumbColor = ObsidianVoid,
                            checkedTrackColor = CalmMint,
                            uncheckedThumbColor = TextSecondary,
                            uncheckedTrackColor = ObsidianSurfaceHigh
                        )
                    )
                }
            }

            if (scheduledCalls.isNotEmpty()) {
                Spacer(modifier = Modifier.height(16.dp))

                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .border(1.dp, ObsidianOutline, RoundedCornerShape(20.dp))
                        .background(ObsidianSurface, RoundedCornerShape(20.dp))
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Alarm,
                            contentDescription = null,
                            tint = WarmAmber,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.scheduled_calls_title),
                            style = MaterialTheme.typography.titleMedium,
                            color = TextPrimary
                        )
                    }

                    scheduledCalls.forEach { call ->
                        Surface(
                            color = ObsidianSurfaceHigh,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(1.dp, ObsidianOutline, RoundedCornerShape(14.dp))
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = timeFormatter.format(Date(call.triggerAtMillis)),
                                        style = MaterialTheme.typography.titleSmall,
                                        color = TextPrimary
                                    )
                                    if (call.reason.isNotBlank()) {
                                        Spacer(modifier = Modifier.height(2.dp))
                                        Text(
                                            text = call.reason,
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = TextSecondary
                                        )
                                    }
                                }
                                IconButton(
                                    onClick = { onCancelScheduledCall(call.id) },
                                    modifier = Modifier
                                        .size(48.dp)
                                        .testTag("cancel_scheduled_call_${call.id}")
                                ) {
                                    Icon(
                                        imageVector = Icons.Rounded.Close,
                                        contentDescription = stringResource(R.string.scheduled_call_cancel),
                                        tint = CrimsonHangup,
                                        modifier = Modifier.size(20.dp)
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showVoiceDialog) {
        AlertDialog(
            onDismissRequest = { showVoiceDialog = false },
            containerColor = ObsidianSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextPrimary,
            title = {
                Text(
                    text = stringResource(R.string.setup_voice_label),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    AVAILABLE_LIVE_VOICES.forEach { option ->
                        val isSelected = option.name == selectedVoiceObj.name
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelectVoice(option.name)
                                    showVoiceDialog = false
                                }
                                .padding(horizontal = 6.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = {
                                    onSelectVoice(option.name)
                                    showVoiceDialog = false
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = CalmMint,
                                    unselectedColor = TextSecondary
                                )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "${option.name} (${option.description})",
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isSelected) CalmMint else TextPrimary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showVoiceDialog = false }) {
                    Text(text = stringResource(R.string.scheduled_call_cancel), color = TextSecondary)
                }
            }
        )
    }

    if (showPersonaDialog) {
        AlertDialog(
            onDismissRequest = { showPersonaDialog = false },
            containerColor = ObsidianSurface,
            titleContentColor = TextPrimary,
            textContentColor = TextPrimary,
            title = {
                Text(
                    text = stringResource(R.string.setup_persona_label),
                    style = MaterialTheme.typography.titleLarge
                )
            },
            text = {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    PersonaOption.entries.forEach { option ->
                        val isSelected = option == selectedPersona
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .clickable {
                                    onSelectPersona(option)
                                    showPersonaDialog = false
                                }
                                .padding(horizontal = 6.dp, vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = {
                                    onSelectPersona(option)
                                    showPersonaDialog = false
                                },
                                colors = RadioButtonDefaults.colors(
                                    selectedColor = CalmMint,
                                    unselectedColor = TextSecondary
                                )
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = option.displayLabel,
                                style = MaterialTheme.typography.bodyLarge,
                                color = if (isSelected) CalmMint else TextPrimary
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showPersonaDialog = false }) {
                    Text(text = stringResource(R.string.scheduled_call_cancel), color = TextSecondary)
                }
            }
        )
    }
}

@Composable
private fun SetupOptionRow(
    icon: ImageVector,
    iconTint: Color,
    title: String,
    subtitle: String,
    testTagName: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .testTag(testTagName)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(20.dp)
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = TextPrimary
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = TextSecondary
            )
        }
        Icon(
            imageVector = Icons.Rounded.ChevronLeft,
            contentDescription = null,
            tint = TextSecondary,
            modifier = Modifier.size(20.dp)
        )
    }
}
