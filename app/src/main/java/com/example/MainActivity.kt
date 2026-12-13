package com.example

import android.Manifest
import android.app.Activity
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.calls.IncomingCallNotificationHelper
import com.example.listening.AlwaysListeningService
import com.example.screen.ScreenCaptureService
import com.example.screen.ScreenReaderService
import com.example.ui.AppScreen
import com.example.ui.CallViewModel
import com.example.ui.screens.CallScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.MemoryScreen
import com.example.ui.screens.SetupScreen
import com.example.ui.theme.MusaediTheme
import com.example.ui.theme.ObsidianVoid

private const val SETTINGS_PREFS = "musaedi_settings"
private const val KEY_ASKED_NOTIFICATIONS = "asked_notifications_once"
private const val KEY_ASKED_EXACT_ALARM = "asked_exact_alarm_once"

class MainActivity : ComponentActivity() {

    private var pendingIncomingCall by mutableStateOf(false)
    private var pendingIncomingCallReason by mutableStateOf("")
    private var pendingOpenChatFromBubble by mutableStateOf(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        IncomingCallNotificationHelper.ensureChannel(this)
        handleIncomingCallIntent(intent)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(AndroidColor.TRANSPARENT)
        )

        setContent {
            MusaediTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = ObsidianVoid
                ) {
                    val callViewModel: CallViewModel = viewModel()
                    val uiState by callViewModel.uiState.collectAsStateWithLifecycle()
                    val context = LocalContext.current
                    val lifecycleOwner = LocalLifecycleOwner.current
                    val micDeniedMessage = getString(R.string.call_mic_permission_needed)

                    var hasMicPermission by remember {
                        mutableStateOf(
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED
                        )
                    }
                    var hasCameraPermission by remember {
                        mutableStateOf(
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED
                        )
                    }

                    val settingsPrefs = remember {
                        context.getSharedPreferences(SETTINGS_PREFS, Context.MODE_PRIVATE)
                    }

                    fun maybeOpenExactAlarmSettingsOnce() {
                        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
                        if (settingsPrefs.getBoolean(KEY_ASKED_EXACT_ALARM, false)) return
                        val alarmManager =
                            context.getSystemService(Context.ALARM_SERVICE) as AlarmManager
                        settingsPrefs.edit().putBoolean(KEY_ASKED_EXACT_ALARM, true).apply()
                        if (!alarmManager.canScheduleExactAlarms()) {
                            try {
                                val intent = Intent(
                                    Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                                    Uri.parse("package:${context.packageName}")
                                )
                                context.startActivity(intent)
                            } catch (_: Exception) {}
                        }
                    }

                    val notificationPermissionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission()
                    ) { _ ->
                        maybeOpenExactAlarmSettingsOnce()
                    }

                    val mediaProjectionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.StartActivityForResult()
                    ) { result ->
                        val resultData = result.data
                        if (result.resultCode == Activity.RESULT_OK && resultData != null) {
                            val serviceIntent = ScreenCaptureService.createStartIntent(
                                context = context,
                                resultCode = result.resultCode,
                                data = resultData
                            )
                            ContextCompat.startForegroundService(context, serviceIntent)
                        }
                    }

                    LaunchedEffect(Unit) {
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            val notifGranted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.POST_NOTIFICATIONS
                            ) == PackageManager.PERMISSION_GRANTED
                            val askedBefore = settingsPrefs.getBoolean(KEY_ASKED_NOTIFICATIONS, false)
                            if (!notifGranted && !askedBefore) {
                                settingsPrefs.edit().putBoolean(KEY_ASKED_NOTIFICATIONS, true).apply()
                                notificationPermissionLauncher.launch(
                                    Manifest.permission.POST_NOTIFICATIONS
                                )
                            } else {
                                maybeOpenExactAlarmSettingsOnce()
                            }
                        } else {
                            maybeOpenExactAlarmSettingsOnce()
                        }
                    }

                    DisposableEffect(lifecycleOwner) {
                        val observer = LifecycleEventObserver { _, event ->
                            if (event == Lifecycle.Event.ON_RESUME) {
                                hasMicPermission = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                hasCameraPermission = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.CAMERA
                                ) == PackageManager.PERMISSION_GRANTED
                                callViewModel.refreshSystemStateOnResume()
                            }
                        }
                        lifecycleOwner.lifecycle.addObserver(observer)
                        onDispose {
                            lifecycleOwner.lifecycle.removeObserver(observer)
                        }
                    }

                    val contactsPermissionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission()
                    ) { _ -> }

                    LaunchedEffect(uiState.pendingContactsPermissionRequest) {
                        if (uiState.pendingContactsPermissionRequest > 0) {
                            val granted = ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.READ_CONTACTS
                            ) == PackageManager.PERMISSION_GRANTED
                            if (!granted) {
                                contactsPermissionLauncher.launch(Manifest.permission.READ_CONTACTS)
                            }
                        }
                    }

                    val micOnlyPermissionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission()
                    ) { granted ->
                        hasMicPermission = granted || ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED

                        if (!hasMicPermission) {
                            callViewModel.onMicPermissionDenied(micDeniedMessage)
                        } else {
                            callViewModel.clearChatNotice()
                            if (uiState.isAlwaysListeningEnabled) {
                                AlwaysListeningService.start(context)
                            }
                        }
                    }

                    val cameraOnlyPermissionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestPermission()
                    ) { granted ->
                        val camOk = granted || ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        hasCameraPermission = camOk
                        if (camOk) {
                            callViewModel.toggleCameraEnabled(
                                lifecycleOwner = lifecycleOwner,
                                hasCameraPermission = true
                            )
                        }
                    }

                    val callPermissionLauncher = rememberLauncherForActivityResult(
                        contract = ActivityResultContracts.RequestMultiplePermissions()
                    ) { results ->
                        val micGranted = results[Manifest.permission.RECORD_AUDIO] == true ||
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.RECORD_AUDIO
                            ) == PackageManager.PERMISSION_GRANTED

                        hasMicPermission = micGranted

                        val cameraGranted = results[Manifest.permission.CAMERA] == true ||
                            ContextCompat.checkSelfPermission(
                                context,
                                Manifest.permission.CAMERA
                            ) == PackageManager.PERMISSION_GRANTED

                        hasCameraPermission = cameraGranted

                        if (micGranted) {
                            val reason = pendingIncomingCallReason
                            pendingIncomingCallReason = ""
                            callViewModel.startCall(
                                lifecycleOwner = lifecycleOwner,
                                hasCameraPermission = cameraGranted,
                                initialCallReason = reason
                            )
                        } else {
                            pendingIncomingCallReason = ""
                            callViewModel.onMicPermissionDenied(micDeniedMessage)
                        }
                    }

                    fun launchCallWithPermissionCheck(initialReason: String = "") {
                        callViewModel.clearChatNotice()
                        val micGranted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.RECORD_AUDIO
                        ) == PackageManager.PERMISSION_GRANTED
                        val cameraGranted = ContextCompat.checkSelfPermission(
                            context,
                            Manifest.permission.CAMERA
                        ) == PackageManager.PERMISSION_GRANTED
                        hasMicPermission = micGranted
                        hasCameraPermission = cameraGranted

                        if (micGranted && cameraGranted) {
                            callViewModel.startCall(
                                lifecycleOwner = lifecycleOwner,
                                hasCameraPermission = true,
                                initialCallReason = initialReason
                            )
                        } else {
                            pendingIncomingCallReason = initialReason
                            callPermissionLauncher.launch(
                                arrayOf(
                                    Manifest.permission.RECORD_AUDIO,
                                    Manifest.permission.CAMERA
                                )
                            )
                        }
                    }

                    LaunchedEffect(pendingIncomingCall) {
                        if (pendingIncomingCall) {
                            pendingIncomingCall = false
                            val reason = pendingIncomingCallReason
                            pendingIncomingCallReason = ""
                            launchCallWithPermissionCheck(reason)
                        }
                    }

                    LaunchedEffect(pendingOpenChatFromBubble) {
                        if (pendingOpenChatFromBubble) {
                            pendingOpenChatFromBubble = false
                            callViewModel.openChatFromBubble()
                        }
                    }

                    AnimatedContent(
                        targetState = uiState.currentScreen,
                        transitionSpec = {
                            fadeIn(animationSpec = tween(240)) togetherWith
                                fadeOut(animationSpec = tween(200))
                        },
                        label = "screen_transition"
                    ) { screen ->
                        when (screen) {
                            AppScreen.SETUP -> {
                                SetupScreen(
                                    initialKey = uiState.savedApiKey,
                                    initialAssistantName = uiState.assistantName,
                                    initialUserName = uiState.userName,
                                    canCancel = uiState.hasSavedKey,
                                    scheduledCalls = uiState.scheduledCalls,
                                    dailySummaryHour = uiState.dailySummaryHour,
                                    dailySummaryMinute = uiState.dailySummaryMinute,
                                    selectedVoiceName = uiState.selectedVoiceName,
                                    selectedPersona = uiState.selectedPersona,
                                    isNotificationAccessEnabled = uiState.isNotificationAccessEnabled,
                                    isScreenReaderEnabled = uiState.isScreenReaderEnabled,
                                    isFloatingBubbleEnabled = uiState.isFloatingBubbleEnabled,
                                    isAlwaysListeningEnabled = uiState.isAlwaysListeningEnabled,
                                    onSaveSetup = callViewModel::saveSetup,
                                    onOpenMemory = callViewModel::openMemoryScreen,
                                    onCancelScheduledCall = callViewModel::cancelScheduledCall,
                                    onUpdateDailySummaryTime = callViewModel::updateDailySummaryTime,
                                    onSelectVoice = callViewModel::selectVoice,
                                    onSelectPersona = callViewModel::selectPersona,
                                    onOpenNotificationAccessSettings = {
                                        try {
                                            context.startActivity(
                                                Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS)
                                            )
                                        } catch (_: Exception) {}
                                    },
                                    onOpenScreenReaderSettings = {
                                        try {
                                            context.startActivity(
                                                Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
                                            )
                                        } catch (_: Exception) {}
                                    },
                                    onToggleFloatingBubble = { enabled ->
                                        val started = callViewModel.setFloatingBubbleEnabled(enabled)
                                        if (enabled && !started) {
                                            try {
                                                val overlayIntent = Intent(
                                                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                                                    Uri.parse("package:${context.packageName}")
                                                )
                                                context.startActivity(overlayIntent)
                                            } catch (_: Exception) {}
                                        }
                                    },
                                    onToggleAlwaysListening = { enabled ->
                                        val micGranted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.RECORD_AUDIO
                                        ) == PackageManager.PERMISSION_GRANTED
                                        hasMicPermission = micGranted
                                        val started = callViewModel.setAlwaysListeningEnabled(
                                            enabled = enabled,
                                            hasMicPermission = micGranted
                                        )
                                        if (enabled && !started) {
                                            micOnlyPermissionLauncher.launch(
                                                Manifest.permission.RECORD_AUDIO
                                            )
                                        }
                                    },
                                    onCancel = callViewModel::cancelSetup
                                )
                            }

                            AppScreen.MEMORY -> {
                                MemoryScreen(
                                    facts = uiState.memoryFacts,
                                    onDeleteFact = callViewModel::deleteMemoryFact,
                                    onClearAll = callViewModel::clearAllMemories,
                                    onBack = callViewModel::closeMemoryScreen
                                )
                            }

                            AppScreen.CHAT -> {
                                ChatScreen(
                                    uiState = uiState,
                                    hasMicPermission = hasMicPermission,
                                    onRequestMicPermission = {
                                        micOnlyPermissionLauncher.launch(
                                            Manifest.permission.RECORD_AUDIO
                                        )
                                    },
                                    onOpenSetup = callViewModel::openSetupScreen,
                                    onImportantNotificationsClick = callViewModel::summarizeImportantNotifications,
                                    onToggleEnglishMode = callViewModel::toggleEnglishMode,
                                    onCallClick = { launchCallWithPermissionCheck() },
                                    onInputTextChanged = callViewModel::onInputTextChanged,
                                    onSendTextClick = callViewModel::sendTextMessage,
                                    onStartVoiceRecording = callViewModel::startRecordingVoiceNote,
                                    onStopAndSendVoiceRecording = callViewModel::finishAndSendVoiceNote,
                                    onCancelVoiceRecording = callViewModel::cancelRecordingVoiceNote,
                                    onToggleVoicePlayback = callViewModel::toggleVoiceNotePlayback
                                )
                            }

                            AppScreen.CALL -> {
                                CallScreen(
                                    uiState = uiState,
                                    hasCameraPermission = hasCameraPermission,
                                    onPreviewViewReady = callViewModel::bindCameraPreview,
                                    onToggleCameraEnabled = {
                                        val camGranted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.CAMERA
                                        ) == PackageManager.PERMISSION_GRANTED
                                        hasCameraPermission = camGranted
                                        if (camGranted) {
                                            callViewModel.toggleCameraEnabled(
                                                lifecycleOwner = lifecycleOwner,
                                                hasCameraPermission = true
                                            )
                                        } else {
                                            cameraOnlyPermissionLauncher.launch(
                                                Manifest.permission.CAMERA
                                            )
                                        }
                                    },
                                    onSwitchCamera = callViewModel::switchCamera,
                                    onToggleScreenShare = {
                                        if (uiState.isScreenSharing) {
                                            callViewModel.stopScreenShare()
                                        } else if (ScreenReaderService.instance != null &&
                                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
                                        ) {
                                            callViewModel.startAccessibilityScreenShare()
                                        } else {
                                            val mpManager = context.getSystemService(
                                                Context.MEDIA_PROJECTION_SERVICE
                                            ) as MediaProjectionManager
                                            mediaProjectionLauncher.launch(
                                                mpManager.createScreenCaptureIntent()
                                            )
                                        }
                                    },
                                    onToggleDrivingMode = {
                                        val camGranted = ContextCompat.checkSelfPermission(
                                            context,
                                            Manifest.permission.CAMERA
                                        ) == PackageManager.PERMISSION_GRANTED
                                        hasCameraPermission = camGranted
                                        callViewModel.toggleDrivingMode(
                                            lifecycleOwner = lifecycleOwner,
                                            hasCameraPermission = camGranted
                                        )
                                    },
                                    onToggleEnglishMode = callViewModel::toggleEnglishMode,
                                    onToggleMute = callViewModel::toggleMute,
                                    onHangUp = callViewModel::hangUp
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingCallIntent(intent)
    }

    private fun handleIncomingCallIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.getBooleanExtra(EXTRA_START_INCOMING_CALL, false)) {
            intent.removeExtra(EXTRA_START_INCOMING_CALL)
            val callId = intent.getIntExtra(EXTRA_INCOMING_CALL_ID, -1)
            if (callId >= 0) {
                IncomingCallNotificationHelper.cancelNotification(this, callId)
            }
            pendingIncomingCallReason = intent.getStringExtra(EXTRA_INCOMING_CALL_REASON).orEmpty()
            pendingIncomingCall = true
        } else if (intent.getBooleanExtra(EXTRA_START_CALL_FROM_BUBBLE, false)) {
            intent.removeExtra(EXTRA_START_CALL_FROM_BUBBLE)
            pendingIncomingCallReason = ""
            pendingIncomingCall = true
        } else if (intent.getBooleanExtra(EXTRA_OPEN_CHAT_FROM_BUBBLE, false)) {
            intent.removeExtra(EXTRA_OPEN_CHAT_FROM_BUBBLE)
            pendingOpenChatFromBubble = true
        }
    }

    companion object {
        const val EXTRA_START_INCOMING_CALL = "extra_start_incoming_call"
        const val EXTRA_INCOMING_CALL_ID = "extra_incoming_call_id"
        const val EXTRA_INCOMING_CALL_REASON = "extra_incoming_call_reason"
        const val EXTRA_OPEN_CHAT_FROM_BUBBLE = "extra_open_chat_from_bubble"
        const val EXTRA_START_CALL_FROM_BUBBLE = "extra_start_call_from_bubble"
    }
}
