package com.example.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.speech.tts.TextToSpeech
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

private const val TAG = "LiveAudioEngine"
const val INPUT_SAMPLE_RATE = 16000
const val OUTPUT_SAMPLE_RATE = 24000
private const val TAIL_UNMUTE_DELAY_MS = 280L

data class RecordedVoiceNote(
    val pcmBytes: ByteArray,
    val wavBytes: ByteArray,
    val sampleRate: Int,
    val durationMs: Long,
    val waveform: List<Float>
)

class LiveAudioEngine(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null

    private var recordJob: Job? = null
    private var playbackMonitorJob: Job? = null

    // Voice note recording (chat mode)
    private var voiceNoteRecord: AudioRecord? = null
    private var voiceNoteRecordJob: Job? = null
    private var voiceNoteStream: ByteArrayOutputStream? = null
    private var voiceNoteStartTimeMs: Long = 0L

    // Voice note playback (chat mode)
    private var voiceNotePlayerTrack: AudioTrack? = null
    private var voiceNotePlaybackJob: Job? = null

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousAudioMode: Int = AudioManager.MODE_NORMAL
    private var previousSpeakerphoneOn: Boolean = false

    private val _userVoiceLevel = MutableStateFlow(0f)
    val userVoiceLevel: StateFlow<Float> = _userVoiceLevel.asStateFlow()

    private val _assistantVoiceLevel = MutableStateFlow(0f)
    val assistantVoiceLevel: StateFlow<Float> = _assistantVoiceLevel.asStateFlow()

    private val _isAssistantSpeaking = MutableStateFlow(false)
    val isAssistantSpeaking: StateFlow<Boolean> = _isAssistantSpeaking.asStateFlow()

    private val _isMuted = MutableStateFlow(false)
    val isMuted: StateFlow<Boolean> = _isMuted.asStateFlow()

    private val _isRecordingVoiceNote = MutableStateFlow(false)
    val isRecordingVoiceNote: StateFlow<Boolean> = _isRecordingVoiceNote.asStateFlow()

    private val _recordingDurationMs = MutableStateFlow(0L)
    val recordingDurationMs: StateFlow<Long> = _recordingDurationMs.asStateFlow()

    private val _playingVoiceNoteId = MutableStateFlow<String?>(null)
    val playingVoiceNoteId: StateFlow<String?> = _playingVoiceNoteId.asStateFlow()

    private val _playingProgress = MutableStateFlow(0f)
    val playingProgress: StateFlow<Float> = _playingProgress.asStateFlow()

    @Volatile
    private var isMicPausedForAssistant = false

    @Volatile
    private var totalBytesWritten: Long = 0L

    @Volatile
    private var serverTurnComplete: Boolean = true

    @Volatile
    private var lastAudioChunkTimeMs: Long = 0L

    private var tts: TextToSpeech? = null
    private var ttsReady = false

    init {
        initLocalTts()
    }

    private fun initLocalTts() {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    val egyptian = Locale("ar", "EG")
                    val result = tts?.setLanguage(egyptian)
                    if (result == TextToSpeech.LANG_MISSING_DATA ||
                        result == TextToSpeech.LANG_NOT_SUPPORTED
                    ) {
                        tts?.setLanguage(Locale("ar"))
                    }
                    tts?.setSpeechRate(1.05f)
                    ttsReady = true
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Local TTS initialization skipped", e)
        }
    }

    fun speakLocalReconnectingPrompt() {
        if (!ttsReady) return
        try {
            tts?.speak("ثانية واحدة", TextToSpeech.QUEUE_FLUSH, null, "reconnect_prompt")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to speak local prompt", e)
        }
    }

    fun speakArabicText(text: String) {
        if (!ttsReady || text.isBlank()) return
        try {
            tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, "assistant_tts_${System.currentTimeMillis()}")
        } catch (e: Exception) {
            Log.w(TAG, "Failed to speak Arabic text", e)
        }
    }

    fun setMuted(muted: Boolean) {
        _isMuted.value = muted
        if (muted) {
            _userVoiceLevel.value = 0f
        }
    }

    // --- Call Mode Continuous Audio ---

    @SuppressLint("MissingPermission")
    fun start(onMicChunk: (ByteArray) -> Unit) {
        stopVoiceNotePlayback()
        cancelVoiceNoteRecording()
        stop()
        _isMuted.value = false
        configureCallAudioRouting()
        startPlaybackTrack()
        startMicRecording(onMicChunk)
        startPlaybackTailMonitor()
    }

    private var preDrivingSpeakerphoneOn: Boolean = false
    private var preDrivingCommunicationDevice: android.media.AudioDeviceInfo? = null
    private var drivingSpeakerApplied: Boolean = false

    private fun configureCallAudioRouting() {
        try {
            previousAudioMode = audioManager.mode
            @Suppress("DEPRECATION")
            previousSpeakerphoneOn = audioManager.isSpeakerphoneOn
            audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val speaker = audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                if (speaker != null) {
                    audioManager.setCommunicationDevice(speaker)
                }
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = true
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not configure speakerphone routing", e)
        }
    }

    fun setDrivingSpeakerRouting(enabled: Boolean) {
        try {
            if (enabled) {
                if (!drivingSpeakerApplied) {
                    @Suppress("DEPRECATION")
                    preDrivingSpeakerphoneOn = audioManager.isSpeakerphoneOn
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        preDrivingCommunicationDevice = audioManager.communicationDevice
                    }
                    drivingSpeakerApplied = true
                }
                audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val speaker = audioManager.availableCommunicationDevices.firstOrNull {
                        it.type == android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                    }
                    if (speaker != null) {
                        audioManager.setCommunicationDevice(speaker)
                    }
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = true
                }
            } else if (drivingSpeakerApplied) {
                drivingSpeakerApplied = false
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val prevDevice = preDrivingCommunicationDevice
                    preDrivingCommunicationDevice = null
                    if (prevDevice != null) {
                        audioManager.setCommunicationDevice(prevDevice)
                    } else {
                        configureCallAudioRouting()
                    }
                } else {
                    @Suppress("DEPRECATION")
                    audioManager.isSpeakerphoneOn = preDrivingSpeakerphoneOn
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Could not update driving speakerphone routing", e)
        }
    }

    private fun restoreAudioRouting() {
        try {
            drivingSpeakerApplied = false
            preDrivingCommunicationDevice = null
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audioManager.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audioManager.isSpeakerphoneOn = previousSpeakerphoneOn
            }
            audioManager.mode = previousAudioMode
        } catch (e: Exception) {
            Log.w(TAG, "Could not restore audio routing", e)
        }
    }

    private fun startPlaybackTrack() {
        val minBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(OUTPUT_SAMPLE_RATE / 5 * 2)

        val attributes = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()

        val format = AudioFormat.Builder()
            .setSampleRate(OUTPUT_SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        audioTrack = AudioTrack.Builder()
            .setAudioAttributes(attributes)
            .setAudioFormat(format)
            .setBufferSizeInBytes(minBuf * 2)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()

        totalBytesWritten = 0L
        serverTurnComplete = true
        audioTrack?.play()
    }

    @SuppressLint("MissingPermission")
    private fun startMicRecording(onMicChunk: (ByteArray) -> Unit) {
        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val chunkBytes = 1280 // 40ms at 16kHz 16-bit mono
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "AudioRecord failed to initialize")
            recorder.release()
            return
        }

        val sessionId = recorder.audioSessionId
        if (AcousticEchoCanceler.isAvailable()) {
            echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
        }
        if (NoiseSuppressor.isAvailable()) {
            noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
        }

        audioRecord = recorder
        recorder.startRecording()

        recordJob = scope.launch {
            val buffer = ByteArray(chunkBytes)
            while (isActive) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    if (_isMuted.value || isMicPausedForAssistant || _isAssistantSpeaking.value) {
                        _userVoiceLevel.value = 0f
                    } else {
                        val copy = buffer.copyOf(read)
                        _userVoiceLevel.value = computeNormalizedRms(copy)
                        onMicChunk(copy)
                    }
                } else {
                    delay(10)
                }
            }
        }
    }

    private fun startPlaybackTailMonitor() {
        playbackMonitorJob = scope.launch {
            while (isActive) {
                val track = audioTrack
                if (track != null && _isAssistantSpeaking.value) {
                    val framesWritten = totalBytesWritten / 2L
                    val headPos = try {
                        track.playbackHeadPosition.toLong() and 0xFFFFFFFFL
                    } catch (_: Exception) {
                        framesWritten
                    }
                    val elapsedSinceChunk = System.currentTimeMillis() - lastAudioChunkTimeMs
                    val finishedPlaying = serverTurnComplete &&
                        (headPos >= framesWritten || elapsedSinceChunk > 750L)

                    if (finishedPlaying) {
                        delay(TAIL_UNMUTE_DELAY_MS)
                        if (serverTurnComplete &&
                            (System.currentTimeMillis() - lastAudioChunkTimeMs) >= TAIL_UNMUTE_DELAY_MS
                        ) {
                            _isAssistantSpeaking.value = false
                            _assistantVoiceLevel.value = 0f
                            isMicPausedForAssistant = false
                        }
                    }
                }
                delay(45)
            }
        }
    }

    fun enqueueAssistantAudio(pcmBytes: ByteArray) {
        if (pcmBytes.isEmpty()) return
        serverTurnComplete = false
        lastAudioChunkTimeMs = System.currentTimeMillis()
        isMicPausedForAssistant = true
        _isAssistantSpeaking.value = true
        _assistantVoiceLevel.value = computeNormalizedRms(pcmBytes)

        val track = audioTrack ?: return
        try {
            val written = track.write(pcmBytes, 0, pcmBytes.size, AudioTrack.WRITE_BLOCKING)
            if (written > 0) {
                totalBytesWritten += written
            }
        } catch (e: Exception) {
            Log.e(TAG, "Error writing audio chunk to AudioTrack", e)
        }
    }

    fun onAssistantTurnComplete() {
        serverTurnComplete = true
    }

    fun onAssistantInterrupted() {
        serverTurnComplete = true
        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.play()
            totalBytesWritten = 0L
        } catch (e: Exception) {
            Log.w(TAG, "Failed flushing AudioTrack", e)
        }
        _isAssistantSpeaking.value = false
        _assistantVoiceLevel.value = 0f
        isMicPausedForAssistant = false
    }

    fun stop() {
        recordJob?.cancel()
        recordJob = null
        playbackMonitorJob?.cancel()
        playbackMonitorJob = null

        try {
            echoCanceler?.release()
        } catch (_: Exception) {}
        echoCanceler = null

        try {
            noiseSuppressor?.release()
        } catch (_: Exception) {}
        noiseSuppressor = null

        try {
            audioRecord?.stop()
            audioRecord?.release()
        } catch (_: Exception) {}
        audioRecord = null

        try {
            audioTrack?.pause()
            audioTrack?.flush()
            audioTrack?.stop()
            audioTrack?.release()
        } catch (_: Exception) {}
        audioTrack = null

        _isAssistantSpeaking.value = false
        _assistantVoiceLevel.value = 0f
        _userVoiceLevel.value = 0f
        _isMuted.value = false
        isMicPausedForAssistant = false
        totalBytesWritten = 0L
        serverTurnComplete = true

        restoreAudioRouting()
    }

    // --- Chat Mode Hold-to-Record Voice Note ---

    @SuppressLint("MissingPermission")
    fun startChatVoiceNoteRecording(): Boolean {
        stopVoiceNotePlayback()
        cancelVoiceNoteRecording()

        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2048)

        val recorder = AudioRecord(
            MediaRecorder.AudioSource.MIC,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )

        if (recorder.state != AudioRecord.STATE_INITIALIZED) {
            Log.e(TAG, "VoiceNote AudioRecord failed to initialize")
            recorder.release()
            return false
        }

        val stream = ByteArrayOutputStream()
        voiceNoteStream = stream
        voiceNoteRecord = recorder
        voiceNoteStartTimeMs = System.currentTimeMillis()
        _recordingDurationMs.value = 0L
        _isRecordingVoiceNote.value = true

        recorder.startRecording()

        voiceNoteRecordJob = scope.launch {
            val buffer = ByteArray(1280)
            while (isActive) {
                val read = recorder.read(buffer, 0, buffer.size)
                if (read > 0) {
                    synchronized(stream) {
                        stream.write(buffer, 0, read)
                    }
                    _userVoiceLevel.value = computeNormalizedRms(buffer.copyOf(read))
                    _recordingDurationMs.value = System.currentTimeMillis() - voiceNoteStartTimeMs
                } else {
                    delay(10)
                }
            }
        }
        return true
    }

    fun stopChatVoiceNoteRecording(): RecordedVoiceNote? {
        if (!_isRecordingVoiceNote.value) return null
        _isRecordingVoiceNote.value = false
        _userVoiceLevel.value = 0f

        voiceNoteRecordJob?.cancel()
        voiceNoteRecordJob = null

        try {
            voiceNoteRecord?.stop()
            voiceNoteRecord?.release()
        } catch (_: Exception) {}
        voiceNoteRecord = null

        val pcmBytes = voiceNoteStream?.let { stream ->
            synchronized(stream) { stream.toByteArray() }
        } ?: ByteArray(0)
        voiceNoteStream = null

        val durationMs = (pcmBytes.size.toLong() * 1000L) / (INPUT_SAMPLE_RATE * 2L)
        if (pcmBytes.size < 3200 || durationMs < 250L) {
            _recordingDurationMs.value = 0L
            return null
        }

        _recordingDurationMs.value = 0L
        return RecordedVoiceNote(
            pcmBytes = pcmBytes,
            wavBytes = pcm16ToWav(pcmBytes, INPUT_SAMPLE_RATE),
            sampleRate = INPUT_SAMPLE_RATE,
            durationMs = durationMs,
            waveform = extractWaveform(pcmBytes)
        )
    }

    fun cancelVoiceNoteRecording() {
        _isRecordingVoiceNote.value = false
        _recordingDurationMs.value = 0L
        _userVoiceLevel.value = 0f
        voiceNoteRecordJob?.cancel()
        voiceNoteRecordJob = null
        try {
            voiceNoteRecord?.stop()
            voiceNoteRecord?.release()
        } catch (_: Exception) {}
        voiceNoteRecord = null
        voiceNoteStream = null
    }

    // --- Chat Mode Voice Note Playback ---

    fun toggleVoiceNotePlayback(
        noteId: String,
        pcmBytes: ByteArray,
        sampleRate: Int
    ) {
        if (_playingVoiceNoteId.value == noteId) {
            stopVoiceNotePlayback()
            return
        }
        playVoiceNote(noteId, pcmBytes, sampleRate)
    }

    fun playVoiceNote(
        noteId: String,
        pcmBytes: ByteArray,
        sampleRate: Int
    ) {
        if (pcmBytes.isEmpty()) return
        stopVoiceNotePlayback()

        _playingVoiceNoteId.value = noteId
        _playingProgress.value = 0f

        voiceNotePlaybackJob = scope.launch {
            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(sampleRate / 5 * 2)

                val attributes = AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()

                val format = AudioFormat.Builder()
                    .setSampleRate(sampleRate)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()

                track = AudioTrack.Builder()
                    .setAudioAttributes(attributes)
                    .setAudioFormat(format)
                    .setBufferSizeInBytes(minBuf * 2)
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .build()

                if (track.state != AudioTrack.STATE_INITIALIZED) {
                    return@launch
                }
                voiceNotePlayerTrack = track
                track.play()

                val totalFrames = (pcmBytes.size / 2L).coerceAtLeast(1L)
                val chunkSize = 2048
                var offset = 0
                while (isActive && offset < pcmBytes.size) {
                    val len = minOf(chunkSize, pcmBytes.size - offset)
                    val written = track.write(pcmBytes, offset, len, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                    offset += written
                    val head = (track.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
                    _playingProgress.value = (head.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
                }

                // Wait for remaining buffered frames to finish playing
                while (isActive) {
                    val head = (track.playbackHeadPosition.toLong() and 0xFFFFFFFFL)
                    _playingProgress.value = (head.toFloat() / totalFrames.toFloat()).coerceIn(0f, 1f)
                    if (head >= totalFrames - 128L) break
                    delay(40)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Voice note playback error", e)
            } finally {
                try {
                    track?.pause()
                    track?.flush()
                    track?.stop()
                    track?.release()
                } catch (_: Exception) {}
                if (voiceNotePlayerTrack === track) {
                    voiceNotePlayerTrack = null
                }
                if (_playingVoiceNoteId.value == noteId) {
                    _playingVoiceNoteId.value = null
                    _playingProgress.value = 0f
                }
            }
        }
    }

    fun stopVoiceNotePlayback() {
        voiceNotePlaybackJob?.cancel()
        voiceNotePlaybackJob = null
        try {
            voiceNotePlayerTrack?.pause()
            voiceNotePlayerTrack?.flush()
            voiceNotePlayerTrack?.stop()
            voiceNotePlayerTrack?.release()
        } catch (_: Exception) {}
        voiceNotePlayerTrack = null
        _playingVoiceNoteId.value = null
        _playingProgress.value = 0f
    }

    fun release() {
        stop()
        cancelVoiceNoteRecording()
        stopVoiceNotePlayback()
        try {
            tts?.stop()
            tts?.shutdown()
        } catch (_: Exception) {}
        tts = null
    }

    companion object {
        fun computeDurationMs(pcmBytes: ByteArray, sampleRate: Int): Long {
            if (pcmBytes.isEmpty() || sampleRate <= 0) return 0L
            return (pcmBytes.size.toLong() * 1000L) / (sampleRate * 2L)
        }

        fun extractWaveform(pcmBytes: ByteArray, barCount: Int = 26): List<Float> {
            val sampleCount = pcmBytes.size / 2
            if (sampleCount <= 0) return List(barCount) { 0.25f }

            val shortBuffer = ByteBuffer.wrap(pcmBytes)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()

            val step = (sampleCount / barCount).coerceAtLeast(1)
            val peaks = ArrayList<Float>(barCount)
            for (b in 0 until barCount) {
                val start = b * step
                val end = minOf(sampleCount, start + step)
                var maxAmp = 0
                for (i in start until end) {
                    val v = abs(shortBuffer.get(i).toInt())
                    if (v > maxAmp) maxAmp = v
                }
                val normalized = (maxAmp.toFloat() / 16000f).coerceIn(0.15f, 1f)
                peaks.add(normalized)
            }
            return peaks
        }

        fun pcm16ToWav(pcmBytes: ByteArray, sampleRate: Int): ByteArray {
            val totalDataLen = pcmBytes.size + 36
            val byteRate = sampleRate * 2
            val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(totalDataLen)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16) // PCM chunk size
            header.putShort(1) // PCM format
            header.putShort(1) // mono
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(2) // block align
            header.putShort(16) // bits per sample
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(pcmBytes.size)
            return header.array() + pcmBytes
        }

        private fun computeNormalizedRms(pcm16Bytes: ByteArray): Float {
            if (pcm16Bytes.size < 2) return 0f
            val shortBuffer = ByteBuffer.wrap(pcm16Bytes)
                .order(ByteOrder.LITTLE_ENDIAN)
                .asShortBuffer()
            val count = shortBuffer.remaining()
            if (count == 0) return 0f

            var sumSquares = 0.0
            for (i in 0 until count) {
                val sample = shortBuffer.get(i).toDouble()
                sumSquares += sample * sample
            }
            val rms = sqrt(sumSquares / count)
            return ((rms - 250.0) / 7000.0).toFloat().coerceIn(0f, 1f)
        }
    }
}
