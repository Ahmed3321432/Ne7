package com.example

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Color as AndroidColor
import android.os.Bundle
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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.example.ui.AppScreen
import com.example.ui.CallViewModel
import com.example.ui.screens.CallScreen
import com.example.ui.screens.ChatScreen
import com.example.ui.screens.SetupScreen
import com.example.ui.theme.MusaediTheme
import com.example.ui.theme.ObsidianVoid

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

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

                        if (micGranted) {
                            callViewModel.startCall(
                                lifecycleOwner = lifecycleOwner,
                                hasCameraPermission = cameraGranted
                            )
                        } else {
                            callViewModel.onMicPermissionDenied(micDeniedMessage)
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
                                    canCancel = uiState.hasSavedKey,
                                    onSaveKey = callViewModel::saveApiKey,
                                    onCancel = callViewModel::cancelSetup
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
                                    onCallClick = {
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

                                        if (micGranted && cameraGranted) {
                                            callViewModel.startCall(
                                                lifecycleOwner = lifecycleOwner,
                                                hasCameraPermission = true
                                            )
                                        } else {
                                            callPermissionLauncher.launch(
                                                arrayOf(
                                                    Manifest.permission.RECORD_AUDIO,
                                                    Manifest.permission.CAMERA
                                                )
                                            )
                                        }
                                    },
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
}
