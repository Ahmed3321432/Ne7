package com.example.ui

sealed interface ChatMessage {
    val id: String
    val isFromUser: Boolean
    val timestampLabel: String

    data class TextMessage(
        override val id: String,
        override val isFromUser: Boolean,
        val text: String,
        override val timestampLabel: String,
        val isStreaming: Boolean = false,
        val showKeyButton: Boolean = false
    ) : ChatMessage

    data class VoiceNoteMessage(
        override val id: String,
        override val isFromUser: Boolean,
        val pcmBytes: ByteArray,
        val sampleRate: Int,
        val durationMs: Long,
        val waveform: List<Float>,
        override val timestampLabel: String
    ) : ChatMessage {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is VoiceNoteMessage) return false
            return id == other.id &&
                isFromUser == other.isFromUser &&
                sampleRate == other.sampleRate &&
                durationMs == other.durationMs &&
                waveform == other.waveform &&
                timestampLabel == other.timestampLabel &&
                pcmBytes.contentEquals(other.pcmBytes)
        }

        override fun hashCode(): Int {
            var result = id.hashCode()
            result = 31 * result + isFromUser.hashCode()
            result = 31 * result + pcmBytes.contentHashCode()
            result = 31 * result + sampleRate
            result = 31 * result + durationMs.hashCode()
            result = 31 * result + waveform.hashCode()
            result = 31 * result + timestampLabel.hashCode()
            return result
        }
    }
}
