package com.naman.anaya.audio

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.util.Base64
import com.naman.anaya.logging.AnayaLogger
import com.naman.anaya.logging.LogCategory
import com.naman.anaya.logging.LogLevel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.sqrt

/**
 * Reliable Android AudioRecord (16 kHz mono PCM16) and AudioTrack (24 kHz mono PCM16) manager.
 * Handles Android audio focus, sequential non-overlapping chunk playback, RMS level metering,
 * truthful playback tracking, and explicit teardown.
 */
class AnayaAudioManager(
    context: Context,
    private val scope: CoroutineScope,
    private val onPcmCaptured: (base64Pcm16: String) -> Unit,
    private val onMicRmsChanged: (Float) -> Unit,
    private val onSpeakingChanged: (Boolean) -> Unit,
    private val onChunkPlayed: () -> Unit
) {
    companion object {
        const val MIC_SAMPLE_RATE = 16000
        const val OUT_SAMPLE_RATE = 24000
    }

    private val audioManager = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var focusRequest: AudioFocusRequest? = null

    private var audioRecord: AudioRecord? = null
    private var captureJob: Job? = null

    private var audioTrack: AudioTrack? = null
    private var playbackJob: Job? = null
    private var pcmQueue = Channel<ByteArray>(capacity = 200)
    private val queuedChunks = AtomicInteger(0)

    @Volatile
    var isMuted: Boolean = false

    @Volatile
    var simulateOutputFailure: Boolean = false

    @Volatile
    var isRecording: Boolean = false
        private set

    @Volatile
    var isPlaying: Boolean = false
        private set

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                AnayaLogger.log(LogLevel.WARN, LogCategory.AUDIO, "Audio focus lost", "change=$change")
                stopPlayback("audio_focus_lost")
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                AnayaLogger.log(LogLevel.INFO, LogCategory.AUDIO, "Audio focus regained")
            }
        }
    }

    private fun requestAudioFocus(): Boolean {
        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener(focusListener)
            .build()
        focusRequest = req
        val granted = audioManager.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        AnayaLogger.log(
            if (granted) LogLevel.OK else LogLevel.WARN,
            LogCategory.AUDIO,
            "Audio focus request",
            if (granted) "granted" else "denied"
        )
        return granted
    }

    private fun abandonAudioFocus() {
        focusRequest?.let {
            try {
                audioManager.abandonAudioFocusRequest(it)
            } catch (_: Exception) {}
            focusRequest = null
        }
    }

    @SuppressLint("MissingPermission")
    fun startRecording(): Boolean {
        if (isRecording) return true

        val minBuf = AudioRecord.getMinBufferSize(
            MIC_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.MIC, "Invalid AudioRecord buffer size", "minBuf=$minBuf")
            return false
        }

        val bufferSize = maxOf(minBuf * 2, 4096)
        return try {
            val recorder = AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                MIC_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                bufferSize
            )
            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                AnayaLogger.log(LogLevel.ERROR, LogCategory.MIC, "AudioRecord failed to initialize")
                return false
            }

            requestAudioFocus()
            audioRecord = recorder
            recorder.startRecording()
            isRecording = true
            AnayaLogger.log(
                LogLevel.OK,
                LogCategory.MIC,
                "AudioRecord started",
                "rate=${MIC_SAMPLE_RATE}Hz, mono, PCM_16BIT, buffer=$bufferSize"
            )

            captureJob = scope.launch(Dispatchers.IO) {
                val readBuffer = ByteArray(2048) // ~64ms at 16kHz PCM16
                var chunkCount = 0
                while (isActive && isRecording) {
                    val read = recorder.read(readBuffer, 0, readBuffer.size)
                    if (read > 0) {
                        if (isMuted) {
                            onMicRmsChanged(0f)
                            continue
                        }
                        val payload = if (read == readBuffer.size) readBuffer.copyOf() else readBuffer.copyOf(read)
                        onMicRmsChanged(computePcm16Rms(payload))
                        val base64 = Base64.encodeToString(payload, Base64.NO_WRAP)
                        onPcmCaptured(base64)
                        chunkCount++
                        if (chunkCount == 1 || chunkCount % 50 == 0) {
                            AnayaLogger.log(LogLevel.INFO, LogCategory.MIC, "Audio captured & queued", "chunks=$chunkCount")
                        }
                    } else if (read < 0) {
                        AnayaLogger.log(LogLevel.ERROR, LogCategory.MIC, "AudioRecord.read error", "code=$read")
                    }
                }
            }
            true
        } catch (e: Exception) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.MIC, "AudioRecord start failed", e.message)
            false
        }
    }

    fun stopRecording() {
        isRecording = false
        captureJob?.cancel()
        captureJob = null
        audioRecord?.let { rec ->
            try {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
                rec.release()
            } catch (_: Exception) {}
        }
        audioRecord = null
        onMicRmsChanged(0f)
        abandonAudioFocus()
        AnayaLogger.log(LogLevel.INFO, LogCategory.MIC, "AudioRecord stopped and released")
    }

    fun initAudioTrack(): Boolean {
        if (audioTrack?.state == AudioTrack.STATE_INITIALIZED) return true
        val minBuf = AudioTrack.getMinBufferSize(
            OUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        )
        if (minBuf <= 0) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.AUDIO, "Invalid AudioTrack buffer size", "minBuf=$minBuf")
            return false
        }

        return try {
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OUT_SAMPLE_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build()
                )
                .setBufferSizeInBytes(maxOf(minBuf * 2, 8192))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build()

            if (track.state != AudioTrack.STATE_INITIALIZED) {
                track.release()
                AnayaLogger.log(LogLevel.ERROR, LogCategory.AUDIO, "AudioTrack failed to initialize")
                return false
            }

            audioTrack = track
            AnayaLogger.log(
                LogLevel.OK,
                LogCategory.AUDIO,
                "AudioTrack initialized",
                "rate=${OUT_SAMPLE_RATE}Hz, mono, PCM_16BIT"
            )
            ensurePlaybackLoop()
            true
        } catch (e: Exception) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.AUDIO, "AudioTrack initialization exception", e.message)
            false
        }
    }

    private fun ensurePlaybackLoop() {
        if (playbackJob?.isActive == true) return
        playbackJob = scope.launch(Dispatchers.IO) {
            for (chunk in pcmQueue) {
                queuedChunks.decrementAndGet().coerceAtLeast(0)
                val track = audioTrack ?: continue
                if (simulateOutputFailure) {
                    AnayaLogger.log(
                        LogLevel.ERROR,
                        LogCategory.AUDIO,
                        "Simulated AudioTrack failure (Test G)",
                        "Chunk dropped to trigger Hindi TTS fallback."
                    )
                    continue
                }
                try {
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        track.play()
                        isPlaying = true
                        onSpeakingChanged(true)
                        AnayaLogger.log(LogLevel.OK, LogCategory.AUDIO, "AudioTrack playback started")
                    }
                    val written = track.write(chunk, 0, chunk.size)
                    if (written > 0) {
                        onChunkPlayed()
                    } else {
                        AnayaLogger.log(LogLevel.ERROR, LogCategory.AUDIO, "AudioTrack.write failed", "code=$written")
                    }
                } catch (e: Exception) {
                    AnayaLogger.log(LogLevel.ERROR, LogCategory.AUDIO, "AudioTrack write exception", e.message)
                }

                if (queuedChunks.get() <= 0) {
                    isPlaying = false
                    onSpeakingChanged(false)
                    AnayaLogger.log(LogLevel.OK, LogCategory.AUDIO, "AudioTrack playback completed")
                }
            }
        }
    }

    /**
     * Enqueues a base64-encoded 24kHz PCM16 chunk. Returns false immediately if simulated failure
     * is active or AudioTrack is unavailable so caller triggers Hindi TTS fallback.
     */
    fun enqueuePcmChunk(base64Pcm: String): Boolean {
        if (simulateOutputFailure) {
            AnayaLogger.log(
                LogLevel.ERROR,
                LogCategory.AUDIO,
                "Simulated AudioTrack failure (Test G)",
                "Withholding Live PCM chunk for TTS fallback verification."
            )
            return false
        }
        if (!initAudioTrack()) return false
        return try {
            val bytes = Base64.decode(base64Pcm, Base64.DEFAULT)
            val sent = pcmQueue.trySend(bytes).isSuccess
            if (sent) queuedChunks.incrementAndGet()
            sent
        } catch (e: Exception) {
            AnayaLogger.log(LogLevel.ERROR, LogCategory.AUDIO, "Failed to decode incoming PCM chunk", e.message)
            false
        }
    }

    fun stopPlayback(reason: String) {
        pcmQueue.close()
        pcmQueue = Channel(capacity = 200)
        queuedChunks.set(0)
        playbackJob?.cancel()
        playbackJob = null
        audioTrack?.let { track ->
            try {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                }
            } catch (_: Exception) {}
        }
        isPlaying = false
        onSpeakingChanged(false)
        AnayaLogger.log(LogLevel.INFO, LogCategory.AUDIO, "AudioTrack playback stopped", reason)
        if (audioTrack?.state == AudioTrack.STATE_INITIALIZED) {
            ensurePlaybackLoop()
        }
    }

    fun releaseAll() {
        stopRecording()
        stopPlayback("release_all")
        audioTrack?.let {
            try { it.release() } catch (_: Exception) {}
        }
        audioTrack = null
        abandonAudioFocus()
    }

    private fun computePcm16Rms(bytes: ByteArray): Float {
        val sampleCount = bytes.size / 2
        if (sampleCount == 0) return 0f
        var sum = 0.0
        var i = 0
        while (i + 1 < bytes.size) {
            val lo = bytes[i].toInt() and 0xFF
            val hi = bytes[i + 1].toInt()
            val sample = (hi shl 8) or lo
            val norm = sample.toShort() / 32768.0
            sum += norm * norm
            i += 2
        }
        return (sqrt(sum / sampleCount).toFloat() * 3.8f).coerceIn(0f, 1f)
    }
}
