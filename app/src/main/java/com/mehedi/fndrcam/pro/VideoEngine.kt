package com.mehedi.fndrcam.pro

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CaptureRequest
import android.hardware.camera2.params.StreamConfigurationMap
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.CamcorderProfile
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.MediaRecorder.OnErrorListener
import android.media.MediaRecorder.OnInfoListener
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.StatFs
import android.os.SystemClock
import android.util.Size
import android.view.Surface
import java.io.File
import java.io.FileDescriptor
import java.io.IOException
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * CKMRA pro video recording engine, built on [MediaRecorder] with a
 * [MediaRecorder.VideoSource.SURFACE] input so it can be added as an extra
 * output surface of an existing Camera2 capture session.
 *
 * Honesty notes on naming:
 *  - [VideoProfile.LOG_STYLE] is only a label for a flat, low-contrast look
 *    that the caller applies itself (for example in its GL pipeline) before
 *    frames reach the recorder surface. This engine does not read any
 *    wider-dynamic-range sensor output and does not add dynamic range that
 *    the camera pipeline did not already deliver.
 *  - Codec support is whatever the device actually exposes through
 *    [MediaCodecList] / [MediaRecorder]; nothing here emulates a codec the
 *    hardware or platform does not provide.
 *
 * Threading: all [VideoEngine] methods are expected to be called from one
 * thread (typically the camera thread). [AudioLevelMeter] callbacks arrive
 * on the meter's own thread.
 */

// ---------------------------------------------------------------------------
// Configuration types
// ---------------------------------------------------------------------------

/**
 * Video codecs this engine can ask [MediaRecorder] for. Named distinctly
 * from any profile-level codec type so both can live in this package;
 * map between them by entry name (H264 / HEVC / AV1) at the call site.
 */
enum class VideoCodec(
    /** MIME type used to look the codec up in [MediaCodecList]. */
    val mimeType: String,
    val displayName: String,
) {
    H264(MediaFormat.MIMETYPE_VIDEO_AVC, "H.264"),
    HEVC(MediaFormat.MIMETYPE_VIDEO_HEVC, "HEVC"),
    AV1(MediaFormat.MIMETYPE_VIDEO_AV1, "AV1"),
    ;

    /**
     * [MediaRecorder.VideoEncoder] value for this codec, or null when this
     * Android version cannot record it through [MediaRecorder] at all
     * (AV1 recording through MediaRecorder arrived in API 34).
     */
    val mediaRecorderEncoder: Int?
        get() = when (this) {
            H264 -> MediaRecorder.VideoEncoder.H264
            HEVC -> MediaRecorder.VideoEncoder.HEVC
            AV1 -> if (Build.VERSION.SDK_INT >= 34) MediaRecorder.VideoEncoder.AV1 else null
        }
}

/**
 * Intended look of the recorded video. This is metadata for the caller's
 * image pipeline; the recorder itself always encodes the frames it is given.
 */
enum class VideoProfile(val displayName: String, val description: String) {
    STANDARD(
        "Standard",
        "Normal contrast and colour, as previewed.",
    ),
    FLAT(
        "Flat",
        "Reduced contrast and saturation applied by the caller before encoding, " +
            "leaving more room to grade afterwards.",
    ),
    LOG_STYLE(
        "Flat (log-style curve)",
        "A log-style tone curve applied by the caller before encoding. It is a " +
            "look applied to the normal camera output, not extra sensor dynamic range.",
    ),
}

/**
 * Immutable recording configuration.
 *
 * [bitrateBps] is the video bitrate in bits per second; use
 * [VideoCapabilities.recommendedBitrateBps] for a sane starting value.
 * [orientationHintDegrees] must be 0, 90, 180 or 270.
 * [maxDurationMs] / [maxFileSizeBytes] of 0 mean "no limit"; reaching a
 * limit is reported through [VideoEngine.onInfo] and stops recording.
 */
data class VideoConfig(
    val width: Int,
    val height: Int,
    val fps: Int,
    val codec: VideoCodec = VideoCodec.H264,
    val bitrateBps: Int,
    val audioEnabled: Boolean = true,
    val profile: VideoProfile = VideoProfile.STANDARD,
    val audioBitrateBps: Int = 128_000,
    val audioSampleRateHz: Int = 48_000,
    val audioChannels: Int = 2,
    val orientationHintDegrees: Int = 0,
    val maxDurationMs: Int = 0,
    val maxFileSizeBytes: Long = 0L,
) {
    init {
        require(width > 0 && height > 0) { "Video size must be positive, was ${width}x$height" }
        require(fps > 0) { "fps must be positive, was $fps" }
        require(bitrateBps > 0) { "bitrateBps must be positive, was $bitrateBps" }
        require(audioBitrateBps > 0) { "audioBitrateBps must be positive, was $audioBitrateBps" }
        require(audioSampleRateHz > 0) { "audioSampleRateHz must be positive, was $audioSampleRateHz" }
        require(audioChannels == 1 || audioChannels == 2) { "audioChannels must be 1 or 2, was $audioChannels" }
        require(orientationHintDegrees in intArrayOf(0, 90, 180, 270)) {
            "orientationHintDegrees must be 0, 90, 180 or 270, was $orientationHintDegrees"
        }
        require(maxDurationMs >= 0) { "maxDurationMs must be >= 0, was $maxDurationMs" }
        require(maxFileSizeBytes >= 0L) { "maxFileSizeBytes must be >= 0, was $maxFileSizeBytes" }
    }

    /** Total (video + audio) bitrate in bits per second. */
    val totalBitrateBps: Int
        get() = bitrateBps + if (audioEnabled) audioBitrateBps else 0

    companion object {
        /** Convenience factory that fills in a recommended video bitrate. */
        fun recommended(
            width: Int,
            height: Int,
            fps: Int,
            codec: VideoCodec = VideoCodec.H264,
            audioEnabled: Boolean = true,
            profile: VideoProfile = VideoProfile.STANDARD,
        ): VideoConfig = VideoConfig(
            width = width,
            height = height,
            fps = fps,
            codec = codec,
            bitrateBps = VideoCapabilities.recommendedBitrateBps(width, height, fps, codec),
            audioEnabled = audioEnabled,
            profile = profile,
        )
    }
}

/** Failure to prepare, start or stop a recording. [cause] holds the platform error. */
class VideoEngineException(message: String, cause: Throwable? = null) : Exception(message, cause)

// ---------------------------------------------------------------------------
// Capability queries
// ---------------------------------------------------------------------------

/** A video size in pixels. */
data class VideoSize(val width: Int, val height: Int) {
    val pixelCount: Long get() = width.toLong() * height.toLong()
    override fun toString(): String = "${width}x$height"
}

/** Inclusive frame-rate range in frames per second. */
data class FpsRange(val minFps: Int, val maxFps: Int) {
    operator fun contains(fps: Int): Boolean = fps in minFps..maxFps
    override fun toString(): String = if (minFps == maxFps) "$minFps" else "$minFps-$maxFps"
}

/** What the device's encoders report for one [VideoCodec]. */
data class CodecSupport(
    val codec: VideoCodec,
    /** Names of encoder components that accept this codec's MIME type. */
    val encoderNames: List<String>,
    /** Widest / tallest frame any of those encoders claims, if reported. */
    val maxWidth: Int?,
    val maxHeight: Int?,
    /** Union of reported bitrate ranges, in bits per second, if reported. */
    val bitrateRangeBps: IntRange?,
    /** True when [MediaRecorder] on this Android version can record the codec. */
    val recordableViaMediaRecorder: Boolean,
) {
    val hasEncoder: Boolean get() = encoderNames.isNotEmpty()
}

/** One legacy [CamcorderProfile] the device reports for a camera. */
data class CamcorderProfileSummary(
    val quality: Int,
    val width: Int,
    val height: Int,
    val fps: Int,
    val videoBitrateBps: Int,
    val audioBitrateBps: Int,
)

/**
 * Read-only queries about what this device can record. Every answer comes
 * from the platform ([StreamConfigurationMap], [MediaCodecList],
 * [CamcorderProfile]); an empty result means "not reported", and callers
 * should fall back to trying [VideoEngine.prepare] and handling its error.
 */
object VideoCapabilities {

    /**
     * Sizes the camera can feed to a [MediaRecorder] surface, largest first.
     * Empty when the characteristics carry no stream configuration map.
     */
    fun supportedSizes(characteristics: CameraCharacteristics): List<VideoSize> {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return emptyList()
        val sizes: Array<Size> = try {
            map.getOutputSizes(MediaRecorder::class.java) ?: emptyArray()
        } catch (e: Exception) {
            emptyArray()
        }
        return sizes
            .map { VideoSize(it.width, it.height) }
            .distinct()
            .sortedByDescending { it.pixelCount }
    }

    /** Target FPS ranges the camera advertises for capture requests. */
    fun supportedFpsRanges(characteristics: CameraCharacteristics): List<FpsRange> {
        val ranges = characteristics.get(
            CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES,
        ) ?: return emptyList()
        return ranges
            .map { FpsRange(it.lower, it.upper) }
            .distinct()
            .sortedWith(compareBy({ it.maxFps }, { it.minFps }))
    }

    /** Sizes usable in a high-speed (constrained) session, largest first. */
    fun highSpeedSizes(characteristics: CameraCharacteristics): List<VideoSize> {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return emptyList()
        val sizes: Array<Size> = try {
            map.highSpeedVideoSizes ?: emptyArray()
        } catch (e: Exception) {
            emptyArray()
        }
        return sizes
            .map { VideoSize(it.width, it.height) }
            .distinct()
            .sortedByDescending { it.pixelCount }
    }

    /** High-speed FPS ranges for one [size]; empty when not a high-speed size. */
    fun highSpeedFpsRanges(
        characteristics: CameraCharacteristics,
        size: VideoSize,
    ): List<FpsRange> {
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
            ?: return emptyList()
        val ranges = try {
            map.getHighSpeedVideoFpsRangesFor(Size(size.width, size.height))
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        return ranges
            .map { FpsRange(it.lower, it.upper) }
            .distinct()
            .sortedWith(compareBy({ it.maxFps }, { it.minFps }))
    }

    /** Encoder support for every [VideoCodec], from [MediaCodecList]. */
    fun codecSupport(): List<CodecSupport> = VideoCodec.entries.map { codecSupport(it) }

    /** Encoder support for one [codec], from [MediaCodecList]. */
    fun codecSupport(codec: VideoCodec): CodecSupport {
        val names = mutableListOf<String>()
        var maxWidth: Int? = null
        var maxHeight: Int? = null
        var bitrateLow: Int? = null
        var bitrateHigh: Int? = null
        try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            for (info in list.codecInfos) {
                if (!info.isEncoder) continue
                if (codec.mimeType !in info.supportedTypes) continue
                names += info.name
                try {
                    val video = info.getCapabilitiesForType(codec.mimeType).videoCapabilities
                    if (video != null) {
                        maxWidth = max(maxWidth ?: 0, video.supportedWidths.upper)
                        maxHeight = max(maxHeight ?: 0, video.supportedHeights.upper)
                        val range = video.bitrateRange
                        bitrateLow = min(bitrateLow ?: Int.MAX_VALUE, range.lower)
                        bitrateHigh = max(bitrateHigh ?: 0, range.upper)
                    }
                } catch (e: Exception) {
                    // Encoder listed the MIME type but would not describe it;
                    // keep the name, skip the numbers.
                }
            }
        } catch (e: Exception) {
            // MediaCodecList itself failed: report no encoders rather than guess.
        }
        return CodecSupport(
            codec = codec,
            encoderNames = names,
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            bitrateRangeBps = if (bitrateLow != null && bitrateHigh != null && bitrateHigh >= bitrateLow) {
                bitrateLow..bitrateHigh
            } else {
                null
            },
            recordableViaMediaRecorder = codec.mediaRecorderEncoder != null,
        )
    }

    /**
     * True when some encoder for [config]'s codec claims to handle its size
     * and frame rate. This is the encoder's claim, not a guarantee that a
     * full recording will succeed; [VideoEngine.prepare] can still fail.
     */
    fun isConfigSupportedByCodec(config: VideoConfig): Boolean {
        if (config.codec.mediaRecorderEncoder == null) return false
        return try {
            val list = MediaCodecList(MediaCodecList.REGULAR_CODECS)
            list.codecInfos.any { info ->
                if (!info.isEncoder || config.codec.mimeType !in info.supportedTypes) {
                    false
                } else {
                    try {
                        val video: MediaCodecInfo.VideoCapabilities? =
                            info.getCapabilitiesForType(config.codec.mimeType).videoCapabilities
                        val supported: Boolean = video?.areSizeAndRateSupported(
                            config.width, config.height, config.fps.toDouble(),
                        ) ?: false
                        supported
                    } catch (e: Exception) {
                        false
                    }
                }
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Legacy [CamcorderProfile]s for a camera. [cameraId] is the Camera2 id;
     * profiles are keyed by the old integer camera index, so a non-numeric id
     * yields an empty list. Treat results as hints, not as the source of truth.
     */
    fun camcorderProfiles(cameraId: String): List<CamcorderProfileSummary> {
        val index = cameraId.toIntOrNull() ?: return emptyList()
        val qualities = intArrayOf(
            CamcorderProfile.QUALITY_LOW,
            CamcorderProfile.QUALITY_QVGA,
            CamcorderProfile.QUALITY_CIF,
            CamcorderProfile.QUALITY_480P,
            CamcorderProfile.QUALITY_720P,
            CamcorderProfile.QUALITY_1080P,
            CamcorderProfile.QUALITY_2160P,
            CamcorderProfile.QUALITY_HIGH,
        )
        val result = mutableListOf<CamcorderProfileSummary>()
        for (quality in qualities) {
            try {
                if (!CamcorderProfile.hasProfile(index, quality)) continue
                val profile = CamcorderProfile.get(index, quality) ?: continue
                result += CamcorderProfileSummary(
                    quality = quality,
                    width = profile.videoFrameWidth,
                    height = profile.videoFrameHeight,
                    fps = profile.videoFrameRate,
                    videoBitrateBps = profile.videoBitRate,
                    audioBitrateBps = profile.audioBitRate,
                )
            } catch (e: Exception) {
                // Skip profiles the platform refuses to describe.
            }
        }
        return result.distinctBy { Triple(it.width, it.height, it.fps) }
    }

    /**
     * Sensible default video bitrate for a size/rate/codec, using a
     * bits-per-pixel heuristic (HEVC and AV1 need fewer bits than H.264 for
     * similar quality). Clamped to a practical range; users can override.
     */
    fun recommendedBitrateBps(width: Int, height: Int, fps: Int, codec: VideoCodec): Int {
        require(width > 0 && height > 0 && fps > 0) { "width, height and fps must be positive" }
        val bitsPerPixel = when (codec) {
            VideoCodec.H264 -> 0.12
            VideoCodec.HEVC -> 0.08
            VideoCodec.AV1 -> 0.06
        }
        val raw = width.toDouble() * height.toDouble() * fps.toDouble() * bitsPerPixel
        return raw.roundToInt().coerceIn(500_000, 200_000_000)
    }
}

// ---------------------------------------------------------------------------
// Stabilization request helper
// ---------------------------------------------------------------------------

/** Stabilization the caller would like applied to the capture request. */
enum class StabilizationMode {
    OFF,

    /** Lens optical stabilization only. */
    OPTICAL,

    /** Electronic (in-pipeline) video stabilization only; may crop the frame. */
    ELECTRONIC,

    /** Both optical and electronic, where the device allows the combination. */
    OPTICAL_AND_ELECTRONIC,
}

/**
 * Applies [StabilizationMode] to a Camera2 [CaptureRequest.Builder] using
 * the standard request keys. The camera HAL decides what it can actually
 * honour; [supportedModes] reports what the characteristics advertise.
 */
object VideoStabilization {

    /** Modes the characteristics say this camera can do. Always contains OFF. */
    fun supportedModes(characteristics: CameraCharacteristics): Set<StabilizationMode> {
        val modes = mutableSetOf(StabilizationMode.OFF)
        val opticalValues = characteristics.get(
            CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION,
        )
        val optical = opticalValues != null &&
            opticalValues.contains(CameraCharacteristics.LENS_OPTICAL_STABILIZATION_MODE_ON)
        val videoValues = characteristics.get(
            CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES,
        )
        val electronic = videoValues != null &&
            videoValues.contains(CameraCharacteristics.CONTROL_VIDEO_STABILIZATION_MODE_ON)
        if (optical) modes += StabilizationMode.OPTICAL
        if (electronic) modes += StabilizationMode.ELECTRONIC
        if (optical && electronic) modes += StabilizationMode.OPTICAL_AND_ELECTRONIC
        return modes
    }

    /**
     * Sets the stabilization keys on [builder] and returns the mode that was
     * actually requested. When [characteristics] is supplied, an unsupported
     * request is downgraded to the closest supported mode instead of asking
     * the HAL for something it never advertised.
     */
    fun applyTo(
        builder: CaptureRequest.Builder,
        mode: StabilizationMode,
        characteristics: CameraCharacteristics? = null,
    ): StabilizationMode {
        val effective = if (characteristics == null) {
            mode
        } else {
            downgrade(mode, supportedModes(characteristics))
        }
        val opticalOn = effective == StabilizationMode.OPTICAL ||
            effective == StabilizationMode.OPTICAL_AND_ELECTRONIC
        val electronicOn = effective == StabilizationMode.ELECTRONIC ||
            effective == StabilizationMode.OPTICAL_AND_ELECTRONIC
        builder.set(
            CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
            if (opticalOn) {
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_ON
            } else {
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE_OFF
            },
        )
        builder.set(
            CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
            if (electronicOn) {
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_ON
            } else {
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE_OFF
            },
        )
        return effective
    }

    private fun downgrade(
        mode: StabilizationMode,
        supported: Set<StabilizationMode>,
    ): StabilizationMode {
        if (mode in supported) return mode
        return when (mode) {
            StabilizationMode.OPTICAL_AND_ELECTRONIC -> when {
                StabilizationMode.OPTICAL in supported -> StabilizationMode.OPTICAL
                StabilizationMode.ELECTRONIC in supported -> StabilizationMode.ELECTRONIC
                else -> StabilizationMode.OFF
            }
            else -> StabilizationMode.OFF
        }
    }
}

// ---------------------------------------------------------------------------
// Storage / time helpers
// ---------------------------------------------------------------------------

/** Pure helpers for estimating recording size and formatting readouts. */
object VideoStorage {

    /** Estimated bytes for [durationMs] of recording at [config]'s bitrates. */
    fun estimateFileSizeBytes(config: VideoConfig, durationMs: Long): Long {
        if (durationMs <= 0L) return 0L
        // 2% container overhead on top of the raw stream estimate.
        val raw = config.totalBitrateBps.toDouble() / 8.0 * (durationMs / 1000.0)
        return (raw * 1.02).toLong()
    }

    /** Estimated bytes per second of recording at [config]'s bitrates. */
    fun estimateBytesPerSecond(config: VideoConfig): Long =
        estimateFileSizeBytes(config, 1_000L)

    /**
     * Estimated recording time that fits in [availableBytes], or
     * [Long.MAX_VALUE] when the estimate would overflow.
     */
    fun estimatedRemainingMs(config: VideoConfig, availableBytes: Long): Long {
        if (availableBytes <= 0L) return 0L
        val bytesPerSecond = config.totalBitrateBps.toDouble() / 8.0 * 1.02
        if (bytesPerSecond <= 0.0) return Long.MAX_VALUE
        val seconds = availableBytes / bytesPerSecond
        return if (seconds > Long.MAX_VALUE / 1_000L) {
            Long.MAX_VALUE
        } else {
            (seconds * 1_000.0).toLong()
        }
    }

    /** Free bytes on the volume holding [file] (or its parent), -1 if unknown. */
    fun availableBytesFor(file: File): Long {
        val path = if (file.isDirectory) file else file.parentFile ?: file
        return try {
            StatFs(path.absolutePath).availableBytes
        } catch (e: Exception) {
            -1L
        }
    }

    /** "01:23:45" for an elapsed recording time; hours grow past 99 if needed. */
    fun formatElapsedMs(elapsedMs: Long): String {
        val totalSeconds = max(0L, elapsedMs) / 1_000L
        val hours = totalSeconds / 3_600L
        val minutes = (totalSeconds % 3_600L) / 60L
        val seconds = totalSeconds % 60L
        return "%02d:%02d:%02d".format(hours, minutes, seconds)
    }

    /** Short human-readable size, e.g. "812 MB" or "1.4 GB". */
    fun formatBytes(bytes: Long): String {
        if (bytes < 0L) return "unknown"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unit = 0
        while (value >= 1_000.0 && unit < units.lastIndex) {
            value /= 1_000.0
            unit++
        }
        return if (unit == 0 || value >= 100.0) {
            "${value.roundToInt()} ${units[unit]}"
        } else {
            "%.1f %s".format(value, units[unit])
        }
    }
}

// ---------------------------------------------------------------------------
// Audio level meter
// ---------------------------------------------------------------------------

/** One audio level reading. Levels are dBFS: 0 is full scale, silence is very negative. */
data class AudioLevel(
    val rmsDbFs: Double,
    val peakDbFs: Double,
    /** RMS amplitude as a linear fraction of full scale, 0.0..1.0. */
    val rmsLinear: Double,
)

/**
 * Microphone level meter on its own thread, for showing levels before (or,
 * where the device allows a second capture client, during) recording.
 *
 * [start] is gated on the RECORD_AUDIO permission: without it, [start]
 * returns false and nothing is opened. Note that while [MediaRecorder] is
 * recording audio, some devices refuse a second microphone client, in which
 * case [start] also returns false; callers should treat the meter as
 * best-effort and never let it block recording.
 */
class AudioLevelMeter(
    private val sampleRateHz: Int = 48_000,
) {
    @Volatile
    private var running: Boolean = false

    private var thread: Thread? = null
    private var record: AudioRecord? = null

    val isRunning: Boolean get() = running

    /**
     * Starts metering. [callback] is invoked roughly every 50 ms on the
     * meter thread. Returns false when permission is missing or the
     * microphone could not be opened.
     */
    fun start(context: Context, callback: (AudioLevel) -> Unit): Boolean {
        if (running) return true
        val appContext = context.applicationContext
        if (appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            return false
        }
        val audioRecord = try {
            createAudioRecord()
        } catch (e: SecurityException) {
            return false
        } ?: return false
        if (audioRecord.state != AudioRecord.STATE_INITIALIZED) {
            audioRecord.release()
            return false
        }
        record = audioRecord
        running = true
        val worker = Thread({ meterLoop(audioRecord, callback) }, "ckmra-audio-meter")
        worker.isDaemon = true
        thread = worker
        worker.start()
        return true
    }

    /** Stops metering and releases the microphone. Safe to call when stopped. */
    fun stop() {
        running = false
        val worker = thread
        thread = null
        // Stopping the record unblocks a pending read on most devices.
        try {
            record?.stop()
        } catch (e: IllegalStateException) {
            // Already stopped; the loop will exit on the running flag.
        }
        if (worker != null && worker !== Thread.currentThread()) {
            try {
                worker.join(500L)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
            }
        }
        record?.release()
        record = null
    }

    private fun createAudioRecord(): AudioRecord? {
        // Try the requested rate first, then the rates every device supports.
        val rates = intArrayOf(sampleRateHz, 48_000, 44_100, 16_000).distinct()
        for (rate in rates) {
            val minBuffer = AudioRecord.getMinBufferSize(
                rate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            )
            if (minBuffer <= 0) continue
            // ~50 ms of samples per read, but never below the platform minimum.
            val bufferBytes = max(minBuffer, rate / 20 * 2)
            val candidate = try {
                AudioRecord.Builder()
                    .setAudioSource(MediaRecorder.AudioSource.MIC)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(rate)
                            .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                            .build(),
                    )
                    .setBufferSizeInBytes(bufferBytes)
                    .build()
            } catch (e: Exception) {
                null
            }
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                return candidate
            }
            candidate?.release()
        }
        return null
    }

    private fun meterLoop(audioRecord: AudioRecord, callback: (AudioLevel) -> Unit) {
        // 50 ms worth of 16-bit mono samples at the highest rate we try.
        val samples = ShortArray(48_000 / 20)
        try {
            audioRecord.startRecording()
        } catch (e: IllegalStateException) {
            running = false
            return
        }
        var lastCallbackMs = 0L
        while (running) {
            val read = try {
                audioRecord.read(samples, 0, samples.size)
            } catch (e: Exception) {
                break
            }
            if (read < 0) break
            if (read == 0) continue
            val now = SystemClock.elapsedRealtime()
            if (now - lastCallbackMs >= 50L) {
                lastCallbackMs = now
                try {
                    callback(computeLevel(samples, read))
                } catch (e: Exception) {
                    // A broken callback must not kill the meter thread silently
                    // mid-recording; stop metering instead.
                    break
                }
            }
        }
        running = false
    }

    companion object {
        /** dBFS value reported for digital silence. */
        const val SILENCE_DBFS: Double = -120.0

        /**
         * Pure RMS/peak level of the first [count] 16-bit samples.
         * Exposed for unit tests and for reuse with other sample sources.
         */
        fun computeLevel(samples: ShortArray, count: Int): AudioLevel {
            val n = min(count, samples.size)
            if (n <= 0) return AudioLevel(SILENCE_DBFS, SILENCE_DBFS, 0.0)
            var sumSquares = 0.0
            var peak = 0
            for (i in 0 until n) {
                val sample = samples[i].toInt()
                sumSquares += sample.toDouble() * sample.toDouble()
                val magnitude = if (sample < 0) -sample else sample
                if (magnitude > peak) peak = magnitude
            }
            val rms = sqrt(sumSquares / n.toDouble())
            val rmsLinear = (rms / 32_768.0).coerceIn(0.0, 1.0)
            return AudioLevel(
                rmsDbFs = amplitudeToDbFs(rms),
                peakDbFs = amplitudeToDbFs(peak.toDouble()),
                rmsLinear = rmsLinear,
            )
        }

        private fun amplitudeToDbFs(amplitude: Double): Double {
            if (amplitude <= 0.0) return SILENCE_DBFS
            val db = 20.0 * log10(amplitude / 32_768.0)
            return max(db, SILENCE_DBFS)
        }
    }
}

// ---------------------------------------------------------------------------
// Recording engine
// ---------------------------------------------------------------------------

/** Lifecycle state of a [VideoEngine]. */
enum class VideoEngineState {
    IDLE,
    PREPARED,
    RECORDING,
    PAUSED,
    ERROR,
}

/** Outcome of [VideoEngine.stop]. [fileSizeBytes] is -1 when not known (descriptor output). */
data class VideoStopResult(
    val success: Boolean,
    val durationMs: Long,
    val fileSizeBytes: Long,
    val errorMessage: String? = null,
)

/**
 * [MediaRecorder]-based recording engine for a Camera2 session.
 *
 * Typical flow:
 *  1. [prepare] with a [VideoConfig] and an output file/descriptor; it
 *     returns the [Surface] to add to the capture session's output list.
 *  2. Create the session including that surface, start the repeating
 *     request, then call [start].
 *  3. [stop] when done, then [release]. The returned surface is owned by
 *     the recorder and becomes invalid after [stop]/[release]; rebuild the
 *     session without it before recording again.
 *
 * When [VideoConfig.audioEnabled] is true, RECORD_AUDIO must already be
 * granted; [prepare] throws [SecurityException] otherwise so the caller can
 * request it. The engine never requests permissions itself.
 */
class VideoEngine {

    var state: VideoEngineState = VideoEngineState.IDLE
        private set

    var config: VideoConfig? = null
        private set

    /** Recorder surface while prepared/recording, null otherwise. Do not release it directly. */
    var surface: Surface? = null
        private set

    /** Forwarded [MediaRecorder] errors: (what, extra) as delivered by the platform. */
    var onError: ((what: Int, extra: Int) -> Unit)? = null

    /**
     * Forwarded [MediaRecorder] info events, e.g.
     * [MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED] or
     * [MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED].
     */
    var onInfo: ((what: Int, extra: Int) -> Unit)? = null

    private var recorder: MediaRecorder? = null
    private var outputFile: File? = null
    private var recordingStarted: Boolean = false
    private var startedAtMs: Long = 0L
    private var accumulatedMs: Long = 0L
    private var lastDurationMs: Long = 0L

    val isRecording: Boolean
        get() = state == VideoEngineState.RECORDING || state == VideoEngineState.PAUSED

    /**
     * Prepares recording into [outputFile] and returns the surface for the
     * capture session. Parent directories are created when missing.
     *
     * @throws SecurityException if audio is enabled without RECORD_AUDIO.
     * @throws VideoEngineException if the codec or configuration is rejected.
     */
    fun prepare(context: Context, config: VideoConfig, outputFile: File): Surface {
        return prepareInternal(context, config, outputFile) { mediaRecorder ->
            mediaRecorder.setOutputFile(outputFile.absolutePath)
        }
    }

    /**
     * Prepares recording into an already-open [output] descriptor (for
     * example from MediaStore). Ownership stays with the caller: the engine
     * does not close [output]; close it after [stop]/[release].
     */
    fun prepare(
        context: Context,
        config: VideoConfig,
        output: ParcelFileDescriptor,
    ): Surface {
        return prepareInternal(context, config, null) { mediaRecorder ->
            mediaRecorder.setOutputFile(output.fileDescriptor)
        }
    }

    /** Prepares recording into a raw [output] file descriptor. Caller keeps ownership. */
    fun prepare(context: Context, config: VideoConfig, output: FileDescriptor): Surface {
        return prepareInternal(context, config, null) { mediaRecorder ->
            mediaRecorder.setOutputFile(output)
        }
    }

    private fun prepareInternal(
        context: Context,
        config: VideoConfig,
        file: File?,
        setOutput: (MediaRecorder) -> Unit,
    ): Surface {
        check(state == VideoEngineState.IDLE || state == VideoEngineState.ERROR) {
            "VideoEngine must be released before preparing again (state=$state)"
        }
        val encoder = config.codec.mediaRecorderEncoder
            ?: throw VideoEngineException(
                "${config.codec.displayName} cannot be recorded through MediaRecorder " +
                    "on Android ${Build.VERSION.SDK_INT}; it needs API 34 or newer.",
            )
        val appContext = context.applicationContext
        if (config.audioEnabled &&
            appContext.checkSelfPermission(Manifest.permission.RECORD_AUDIO) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            throw SecurityException(
                "RECORD_AUDIO permission is required when audioEnabled is true",
            )
        }
        if (file != null) {
            val parent = file.absoluteFile.parentFile
            if (parent != null && !parent.exists()) {
                parent.mkdirs()
            }
        }

        val mediaRecorder = if (Build.VERSION.SDK_INT >= 31) {
            MediaRecorder(appContext)
        } else {
            @Suppress("DEPRECATION")
            MediaRecorder()
        }
        try {
            // Order matters to MediaRecorder: sources, format, output, then
            // encoder parameters, then prepare().
            if (config.audioEnabled) {
                mediaRecorder.setAudioSource(MediaRecorder.AudioSource.CAMCORDER)
            }
            mediaRecorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            mediaRecorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setOutput(mediaRecorder)
            mediaRecorder.setVideoSize(config.width, config.height)
            mediaRecorder.setVideoFrameRate(config.fps)
            mediaRecorder.setVideoEncodingBitRate(config.bitrateBps)
            mediaRecorder.setVideoEncoder(encoder)
            if (config.audioEnabled) {
                mediaRecorder.setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
                mediaRecorder.setAudioEncodingBitRate(config.audioBitrateBps)
                mediaRecorder.setAudioSamplingRate(config.audioSampleRateHz)
                mediaRecorder.setAudioChannels(config.audioChannels)
            }
            mediaRecorder.setOrientationHint(config.orientationHintDegrees)
            if (config.maxDurationMs > 0) {
                mediaRecorder.setMaxDuration(config.maxDurationMs)
            }
            if (config.maxFileSizeBytes > 0L) {
                mediaRecorder.setMaxFileSize(config.maxFileSizeBytes)
            }
            mediaRecorder.setOnErrorListener(
                OnErrorListener { _, what, extra ->
                    state = VideoEngineState.ERROR
                    onError?.invoke(what, extra)
                },
            )
            mediaRecorder.setOnInfoListener(
                OnInfoListener { _, what, extra ->
                    onInfo?.invoke(what, extra)
                },
            )
            mediaRecorder.prepare()
        } catch (e: IOException) {
            releaseRecorderQuietly(mediaRecorder)
            state = VideoEngineState.ERROR
            throw VideoEngineException("Failed to prepare recording output", e)
        } catch (e: IllegalStateException) {
            releaseRecorderQuietly(mediaRecorder)
            state = VideoEngineState.ERROR
            throw VideoEngineException(
                "MediaRecorder rejected the configuration " +
                    "(${config.width}x${config.height}@${config.fps} ${config.codec.displayName})",
                e,
            )
        } catch (e: RuntimeException) {
            releaseRecorderQuietly(mediaRecorder)
            state = VideoEngineState.ERROR
            throw VideoEngineException("Failed to prepare MediaRecorder", e)
        }

        recorder = mediaRecorder
        this.config = config
        outputFile = file
        accumulatedMs = 0L
        lastDurationMs = 0L
        startedAtMs = 0L
        state = VideoEngineState.PREPARED
        val preparedSurface = mediaRecorder.surface
            ?: run {
                release()
                throw VideoEngineException("MediaRecorder returned no input surface")
            }
        surface = preparedSurface
        return preparedSurface
    }

    /**
     * Starts recording. The capture session containing [surface] should
     * already be running; starting before frames arrive can fail on some
     * devices and is reported as [VideoEngineException].
     */
    fun start() {
        check(state == VideoEngineState.PREPARED) {
            "VideoEngine.start() requires PREPARED state, was $state"
        }
        val mediaRecorder = recorder
            ?: throw VideoEngineException("No prepared MediaRecorder")
        try {
            mediaRecorder.start()
        } catch (e: IllegalStateException) {
            state = VideoEngineState.ERROR
            throw VideoEngineException("MediaRecorder.start() failed", e)
        } catch (e: RuntimeException) {
            state = VideoEngineState.ERROR
            throw VideoEngineException(
                "MediaRecorder.start() failed; the session may not be delivering frames yet",
                e,
            )
        }
        startedAtMs = SystemClock.elapsedRealtime()
        accumulatedMs = 0L
        recordingStarted = true
        state = VideoEngineState.RECORDING
    }

    /** Pauses recording (API 24+ platform behaviour). No-op unless recording. */
    fun pause() {
        if (state != VideoEngineState.RECORDING) return
        val mediaRecorder = recorder ?: return
        try {
            mediaRecorder.pause()
            accumulatedMs += SystemClock.elapsedRealtime() - startedAtMs
            state = VideoEngineState.PAUSED
        } catch (e: IllegalStateException) {
            state = VideoEngineState.ERROR
            throw VideoEngineException("MediaRecorder.pause() failed", e)
        }
    }

    /** Resumes a paused recording. No-op unless paused. */
    fun resume() {
        if (state != VideoEngineState.PAUSED) return
        val mediaRecorder = recorder ?: return
        try {
            mediaRecorder.resume()
            startedAtMs = SystemClock.elapsedRealtime()
            state = VideoEngineState.RECORDING
        } catch (e: IllegalStateException) {
            state = VideoEngineState.ERROR
            throw VideoEngineException("MediaRecorder.resume() failed", e)
        }
    }

    /**
     * Stops recording and finalizes the file. A very short recording (or one
     * that received no frames) makes the platform throw; that is reported as
     * `success=false` in the result instead of an exception, and the output
     * file may be missing or unplayable, so callers should delete it then.
     * After [stop] the engine must be [release]d before preparing again.
     */
    fun stop(): VideoStopResult {
        val mediaRecorder = recorder
        if (mediaRecorder == null || !recordingStarted) {
            return VideoStopResult(
                success = false,
                durationMs = lastDurationMs,
                fileSizeBytes = currentFileSizeBytes(),
                errorMessage = "Not recording (state=$state)",
            )
        }
        val durationMs = elapsedMs()
        var success = true
        var errorMessage: String? = null
        try {
            mediaRecorder.stop()
        } catch (e: RuntimeException) {
            success = false
            errorMessage = e.message ?: "MediaRecorder.stop() failed"
        }
        lastDurationMs = durationMs
        recordingStarted = false
        state = if (success) VideoEngineState.IDLE else VideoEngineState.ERROR
        val sizeBytes = currentFileSizeBytes()
        releaseRecorderQuietly(mediaRecorder)
        recorder = null
        surface = null
        return VideoStopResult(
            success = success,
            durationMs = durationMs,
            fileSizeBytes = sizeBytes,
            errorMessage = errorMessage,
        )
    }

    /**
     * Releases the recorder and its surface. Idempotent; safe in any state.
     * If called while recording, the recording is abandoned without
     * finalizing, so prefer [stop] first when the file matters.
     */
    fun release() {
        val mediaRecorder = recorder
        recorder = null
        surface = null
        config = null
        outputFile = null
        recordingStarted = false
        accumulatedMs = 0L
        startedAtMs = 0L
        state = VideoEngineState.IDLE
        if (mediaRecorder != null) {
            releaseRecorderQuietly(mediaRecorder)
        }
    }

    /**
     * Elapsed recording time in milliseconds: live while recording, frozen
     * while paused, and the last recording's duration after [stop].
     */
    fun elapsedMs(): Long = when {
        state == VideoEngineState.RECORDING ->
            accumulatedMs + (SystemClock.elapsedRealtime() - startedAtMs)
        state == VideoEngineState.PAUSED -> accumulatedMs
        // Platform error mid-recording: report time up to now until stop().
        state == VideoEngineState.ERROR && recordingStarted ->
            accumulatedMs + (SystemClock.elapsedRealtime() - startedAtMs)
        else -> lastDurationMs
    }

    /** Current output file size in bytes, or -1 for descriptor output / unknown. */
    fun currentFileSizeBytes(): Long {
        val file = outputFile ?: return -1L
        return try {
            if (file.exists()) file.length() else -1L
        } catch (e: SecurityException) {
            -1L
        }
    }

    private fun releaseRecorderQuietly(mediaRecorder: MediaRecorder) {
        try {
            mediaRecorder.reset()
        } catch (e: Exception) {
            // Reset can throw after platform errors; release still must run.
        }
        try {
            mediaRecorder.release()
        } catch (e: Exception) {
            // Nothing useful left to do; the recorder is discarded either way.
        }
    }
}
