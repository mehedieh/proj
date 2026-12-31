package com.mehedi.fndrcam.pro

import android.content.Context
import android.graphics.ImageFormat
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.media.MediaCodecInfo
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.os.Build
import android.util.Size

/**
 * CKMRA device capability detection. Functions only — no UI.
 *
 * [Capability.report] builds a [CapabilityReport] from a camera's
 * [CameraCharacteristics], the platform encoder list ([MediaCodecList]) and
 * [Build] version info. Use it to gate pro controls: show a control only when
 * its feature is [Support.FULL] (or [Support.PARTIAL] with the caveat in
 * [CapabilityReport.reasons]), and hide/disable it when [Support.UNSUPPORTED]
 * instead of letting the pipeline fail at capture time.
 *
 * Nothing here opens a camera or requires permissions; characteristics and
 * codec lists are readable without CAMERA permission.
 */

/** How well the device supports a feature. */
enum class Support {
    /** Fully supported; safe to offer. */
    FULL,

    /** Present with caveats — see [CapabilityReport.reasons] for the feature key. */
    PARTIAL,

    /** Not available on this device/camera; do not offer. */
    UNSUPPORTED;

    val isUsable: Boolean get() = this != UNSUPPORTED
}

data class SizeOption(val width: Int, val height: Int) {
    val label: String get() = "${width}x${height}"
    val megapixels: Float get() = width.toFloat() * height.toFloat() / 1_000_000f
    val aspect: Float get() = if (height == 0) 0f else width.toFloat() / height.toFloat()
}

data class FpsRangeOption(val lower: Int, val upper: Int) {
    val label: String get() = if (lower == upper) "$upper fps" else "$lower-$upper fps"
}

/** Encoder support for one video codec (H.264 / HEVC / AV1). */
data class CodecCapability(
    val codec: VideoCodec,
    val mimeType: String,
    val support: Support,
    val encoderNames: List<String> = emptyList(),
    /** e.g. "High", "Main10", "Main10HDR10" — union across encoders. */
    val profileNames: List<String> = emptyList(),
    /** True if any encoder advertises a 10-bit (or deeper) profile. */
    val tenBit: Boolean = false,
    val maxWidth: Int? = null,
    val maxHeight: Int? = null,
    val maxBitrateBps: Int? = null,
    val maxFps: Int? = null
)

/**
 * Snapshot of what one camera (plus the device's encoders) can do.
 * [reasons] explains every PARTIAL/UNSUPPORTED verdict, keyed by the
 * `FEATURE_*` constants in [Capability].
 */
data class CapabilityReport(
    val cameraId: String,
    val sdkInt: Int,
    val deviceModel: String,
    val lensFacing: String,
    val hardwareLevel: String,
    val manualSensor: Support,
    val manualPostProcessing: Support,
    val readSensorSettings: Support,
    val raw: Support,
    val rawSizes: List<SizeOption> = emptyList(),
    val heif: Support,
    val heifSizes: List<SizeOption> = emptyList(),
    val variableAperture: Support,
    /** All advertised f-numbers; size > 1 means a variable aperture. */
    val apertures: List<Float> = emptyList(),
    val focalLengthsMm: List<Float> = emptyList(),
    val isoRange: IntRange? = null,
    val exposureTimeRangeNs: LongRange? = null,
    val evRange: IntRange? = null,
    /** EV compensation step in stops (e.g. 1/3), null if not advertised. */
    val evStep: Float? = null,
    val focusDistance: Support,
    /** Minimum focus distance in diopters; 0/null = fixed focus. */
    val minFocusDiopters: Float? = null,
    val focusCalibration: String = "unknown",
    val aeLock: Support,
    val awbLock: Support,
    val flashAvailable: Boolean = false,
    val afModes: List<Int> = emptyList(),
    val aeModes: List<Int> = emptyList(),
    val awbModes: List<Int> = emptyList(),
    val opticalStabilization: Support,
    val opticalStabilizationModes: List<String> = emptyList(),
    val videoStabilization: Support,
    val videoStabilizationModes: List<String> = emptyList(),
    val jpegSizes: List<SizeOption> = emptyList(),
    val videoSizes: List<SizeOption> = emptyList(),
    val fpsRanges: List<FpsRangeOption> = emptyList(),
    val highSpeedVideoSizes: List<SizeOption> = emptyList(),
    val highSpeedFpsRanges: List<FpsRangeOption> = emptyList(),
    val codecs: List<CodecCapability> = emptyList(),
    val tenBitVideo: Support,
    val logicalMultiCamera: Support,
    val physicalCameraIds: List<String> = emptyList(),
    /** HDMI / clean-feed output. Android Camera2 exposes no such API. */
    val hdmiOutput: Support,
    val reasons: Map<String, String> = emptyMap()
) {
    fun codec(codec: VideoCodec): CodecCapability? = codecs.firstOrNull { it.codec == codec }

    fun supportFor(feature: String): Support? = when (feature) {
        Capability.FEATURE_MANUAL_SENSOR -> manualSensor
        Capability.FEATURE_MANUAL_POST_PROCESSING -> manualPostProcessing
        Capability.FEATURE_RAW -> raw
        Capability.FEATURE_HEIF -> heif
        Capability.FEATURE_VARIABLE_APERTURE -> variableAperture
        Capability.FEATURE_FOCUS_DISTANCE -> focusDistance
        Capability.FEATURE_AE_LOCK -> aeLock
        Capability.FEATURE_AWB_LOCK -> awbLock
        Capability.FEATURE_OPTICAL_STABILIZATION -> opticalStabilization
        Capability.FEATURE_VIDEO_STABILIZATION -> videoStabilization
        Capability.FEATURE_TEN_BIT_VIDEO -> tenBitVideo
        Capability.FEATURE_LOGICAL_MULTI_CAMERA -> logicalMultiCamera
        Capability.FEATURE_HDMI_OUTPUT -> hdmiOutput
        else -> null
    }

    fun reasonFor(feature: String): String? = reasons[feature]

    /** One-line-per-feature summary, handy for a diagnostics/about screen or logs. */
    fun summaryLines(): List<String> {
        val features = listOf(
            Capability.FEATURE_MANUAL_SENSOR,
            Capability.FEATURE_MANUAL_POST_PROCESSING,
            Capability.FEATURE_RAW,
            Capability.FEATURE_HEIF,
            Capability.FEATURE_VARIABLE_APERTURE,
            Capability.FEATURE_FOCUS_DISTANCE,
            Capability.FEATURE_AE_LOCK,
            Capability.FEATURE_AWB_LOCK,
            Capability.FEATURE_OPTICAL_STABILIZATION,
            Capability.FEATURE_VIDEO_STABILIZATION,
            Capability.FEATURE_TEN_BIT_VIDEO,
            Capability.FEATURE_LOGICAL_MULTI_CAMERA,
            Capability.FEATURE_HDMI_OUTPUT
        )
        return features.map { feature ->
            val support = supportFor(feature)?.name ?: "?"
            val reason = reasons[feature]
            if (reason.isNullOrBlank()) "$feature: $support" else "$feature: $support ($reason)"
        }
    }
}

object Capability {

    const val FEATURE_MANUAL_SENSOR = "manual_sensor"
    const val FEATURE_MANUAL_POST_PROCESSING = "manual_post_processing"
    const val FEATURE_RAW = "raw"
    const val FEATURE_HEIF = "heif"
    const val FEATURE_VARIABLE_APERTURE = "variable_aperture"
    const val FEATURE_FOCUS_DISTANCE = "focus_distance"
    const val FEATURE_AE_LOCK = "ae_lock"
    const val FEATURE_AWB_LOCK = "awb_lock"
    const val FEATURE_OPTICAL_STABILIZATION = "optical_stabilization"
    const val FEATURE_VIDEO_STABILIZATION = "video_stabilization"
    const val FEATURE_TEN_BIT_VIDEO = "ten_bit_video"
    const val FEATURE_LOGICAL_MULTI_CAMERA = "logical_multi_camera"
    const val FEATURE_HDMI_OUTPUT = "hdmi_output"

    /** Report for one camera id, or null if the id is unknown/unreadable. */
    fun report(context: Context, cameraId: String): CapabilityReport? {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return null
        val characteristics = try {
            manager.getCameraCharacteristics(cameraId)
        } catch (e: Exception) {
            return null
        }
        return report(characteristics, cameraId)
    }

    /** Reports for every camera the device exposes, in system order. */
    fun reports(context: Context): List<CapabilityReport> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return emptyList()
        val ids = try {
            manager.cameraIdList.toList()
        } catch (e: Exception) {
            return emptyList()
        }
        val codecs = codecCapabilities()
        return ids.mapNotNull { id ->
            try {
                report(manager.getCameraCharacteristics(id), id, codecs = codecs)
            } catch (e: Exception) {
                null
            }
        }
    }

    /** Ids of external (USB/UVC) cameras, if the device exposes any. */
    fun externalCameraIds(context: Context): List<String> {
        val manager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
            ?: return emptyList()
        val ids = try {
            manager.cameraIdList.toList()
        } catch (e: Exception) {
            return emptyList()
        }
        return ids.filter { id ->
            try {
                val facing = manager.getCameraCharacteristics(id)
                    .get(CameraCharacteristics.LENS_FACING)
                facing == CameraMetadata.LENS_FACING_EXTERNAL
            } catch (e: Exception) {
                false
            }
        }
    }

    /**
     * Core probe. [sdkInt] and [codecs] are injectable for tests; production
     * callers use the defaults.
     */
    fun report(
        characteristics: CameraCharacteristics,
        cameraId: String = "",
        sdkInt: Int = Build.VERSION.SDK_INT,
        codecs: List<CodecCapability> = codecCapabilities()
    ): CapabilityReport {
        val reasons = mutableMapOf<String, String>()
        val caps = characteristics
            .get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            ?.toList() ?: emptyList()
        val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)
        val outputFormats = try {
            map?.outputFormats?.toList() ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

        fun sizesForFormat(format: Int): List<SizeOption> = try {
            map?.getOutputSizes(format)?.map { it.toOption() }?.sortedByDescending { it.width.toLong() * it.height }
                ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

        // ---- Manual sensor / post-processing -------------------------------
        val isoRange = characteristics
            .get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            ?.let { it.lower..it.upper }
        val exposureRange = characteristics
            .get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            ?.let { it.lower..it.upper }
        val hasManualSensorCap =
            caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_SENSOR)
        val manualSensor = when {
            hasManualSensorCap && isoRange != null && exposureRange != null -> Support.FULL
            hasManualSensorCap || (isoRange != null && exposureRange != null) -> {
                reasons[FEATURE_MANUAL_SENSOR] =
                    "Manual sensor advertised incompletely (capability=$hasManualSensorCap, " +
                        "ISO range=${isoRange != null}, exposure range=${exposureRange != null}); " +
                        "verify per-control before offering full manual."
                Support.PARTIAL
            }
            else -> {
                reasons[FEATURE_MANUAL_SENSOR] =
                    "No MANUAL_SENSOR capability; ISO/shutter stay under auto exposure."
                Support.UNSUPPORTED
            }
        }
        val manualPostProcessing =
            if (caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_MANUAL_POST_PROCESSING)) {
                Support.FULL
            } else {
                reasons[FEATURE_MANUAL_POST_PROCESSING] =
                    "No MANUAL_POST_PROCESSING capability; manual WB/tonemap gains may be ignored."
                Support.UNSUPPORTED
            }
        val readSensorSettings =
            if (caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_READ_SENSOR_SETTINGS)) {
                Support.FULL
            } else {
                Support.UNSUPPORTED
            }

        // ---- RAW ------------------------------------------------------------
        val rawSizes = sizesForFormat(ImageFormat.RAW_SENSOR)
        val hasRawCap = caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW)
        val raw = when {
            hasRawCap && rawSizes.isNotEmpty() -> Support.FULL
            hasRawCap || rawSizes.isNotEmpty() || outputFormats.contains(ImageFormat.RAW_SENSOR) -> {
                reasons[FEATURE_RAW] =
                    "RAW advertised incompletely (capability=$hasRawCap, RAW_SENSOR sizes=${rawSizes.size})."
                Support.PARTIAL
            }
            else -> {
                reasons[FEATURE_RAW] = "No RAW capability or RAW_SENSOR output sizes."
                Support.UNSUPPORTED
            }
        }

        // ---- HEIF -----------------------------------------------------------
        // Direct HEIC streams are only probed on API 33+; on older versions a
        // HEIF file can still be written from a YUV/JPEG stream (HeifWriter),
        // which is a different pipeline, hence PARTIAL rather than FULL.
        var heifSizes: List<SizeOption> = emptyList()
        val heif: Support
        if (sdkInt >= 33) {
            heifSizes = sizesForFormat(ImageFormat.HEIC)
            heif = when {
                outputFormats.contains(ImageFormat.HEIC) && heifSizes.isNotEmpty() -> Support.FULL
                outputFormats.contains(ImageFormat.HEIC) || heifSizes.isNotEmpty() -> {
                    reasons[FEATURE_HEIF] =
                        "HEIC listed in output formats but no HEIC stream sizes were returned."
                    Support.PARTIAL
                }
                else -> {
                    reasons[FEATURE_HEIF] = "Camera does not advertise HEIC output."
                    Support.UNSUPPORTED
                }
            }
        } else {
            heif = Support.PARTIAL
            reasons[FEATURE_HEIF] =
                "Direct HEIC capture streams require API 33+ (device is API $sdkInt); " +
                    "HEIF is only possible by re-encoding a captured frame."
        }

        // ---- Aperture / focal lengths --------------------------------------
        val apertures = characteristics
            .get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)
            ?.toList() ?: emptyList()
        val variableAperture = when {
            apertures.size > 1 -> Support.FULL
            apertures.size == 1 -> {
                reasons[FEATURE_VARIABLE_APERTURE] =
                    "Fixed aperture f/${apertures.first()}; no aperture control to offer."
                Support.UNSUPPORTED
            }
            else -> {
                reasons[FEATURE_VARIABLE_APERTURE] =
                    "Device does not report available apertures."
                Support.PARTIAL
            }
        }
        val focalLengths = characteristics
            .get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)
            ?.toList() ?: emptyList()

        // ---- Focus ----------------------------------------------------------
        val minFocus = characteristics.get(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE)
        val calibration = characteristics
            .get(CameraCharacteristics.LENS_INFO_FOCUS_DISTANCE_CALIBRATION)
        val afModes = characteristics
            .get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES)
            ?.toList() ?: emptyList()
        val focusDistance = when {
            minFocus != null && minFocus > 0f &&
                afModes.contains(CameraMetadata.CONTROL_AF_MODE_OFF) &&
                calibration != null &&
                calibration != CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED ->
                Support.FULL
            minFocus != null && minFocus > 0f -> {
                reasons[FEATURE_FOCUS_DISTANCE] =
                    "Manual focus distance is uncalibrated or AF-off is not advertised; " +
                        "diopters are approximate."
                Support.PARTIAL
            }
            else -> {
                reasons[FEATURE_FOCUS_DISTANCE] =
                    "Fixed-focus lens (minimum focus distance not reported or zero)."
                Support.UNSUPPORTED
            }
        }

        // ---- AE / AWB lock --------------------------------------------------
        val aeLockAvailable = characteristics.get(CameraCharacteristics.CONTROL_AE_LOCK_AVAILABLE)
        val aeLock = when (aeLockAvailable) {
            true -> Support.FULL
            false -> {
                reasons[FEATURE_AE_LOCK] = "CONTROL_AE_LOCK_AVAILABLE is false."
                Support.UNSUPPORTED
            }
            null -> {
                reasons[FEATURE_AE_LOCK] = "AE lock availability not reported."
                Support.PARTIAL
            }
        }
        val awbLockAvailable = characteristics.get(CameraCharacteristics.CONTROL_AWB_LOCK_AVAILABLE)
        val awbLock = when (awbLockAvailable) {
            true -> Support.FULL
            false -> {
                reasons[FEATURE_AWB_LOCK] = "CONTROL_AWB_LOCK_AVAILABLE is false."
                Support.UNSUPPORTED
            }
            null -> {
                reasons[FEATURE_AWB_LOCK] = "AWB lock availability not reported."
                Support.PARTIAL
            }
        }

        // ---- Stabilization --------------------------------------------------
        val opticalModes = characteristics
            .get(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
            ?.toList() ?: emptyList()
        val opticalStabilization =
            if (opticalModes.any { it != CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF }) {
                Support.FULL
            } else {
                reasons[FEATURE_OPTICAL_STABILIZATION] = "No optical stabilization mode advertised."
                Support.UNSUPPORTED
            }
        val videoModes = characteristics
            .get(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
            ?.toList() ?: emptyList()
        val videoStabilization =
            if (videoModes.any { it != CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF }) {
                Support.FULL
            } else {
                reasons[FEATURE_VIDEO_STABILIZATION] = "No video stabilization mode advertised."
                Support.UNSUPPORTED
            }

        // ---- Sizes / frame rates -------------------------------------------
        val jpegSizes = sizesForFormat(ImageFormat.JPEG)
        val videoSizes = try {
            map?.getOutputSizes(MediaRecorder::class.java)
                ?.map { it.toOption() }
                ?.sortedByDescending { it.width.toLong() * it.height }
                ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val fpsRanges = characteristics
            .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_TARGET_FPS_RANGES)
            ?.map { FpsRangeOption(it.lower, it.upper) }
            ?.distinct()
            ?.sortedBy { it.upper }
            ?: emptyList()
        val highSpeedSizes = try {
            map?.highSpeedVideoSizes
                ?.map { it.toOption() }
                ?.sortedByDescending { it.width.toLong() * it.height }
                ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }
        val highSpeedFps = try {
            map?.highSpeedVideoFpsRanges
                ?.map { FpsRangeOption(it.lower, it.upper) }
                ?.distinct()
                ?.sortedBy { it.upper }
                ?: emptyList()
        } catch (e: Exception) {
            emptyList()
        }

        // ---- Codecs / 10-bit ------------------------------------------------
        val tenBitVideo = when {
            codecs.any { it.tenBit } -> Support.FULL
            codecs.any { it.support.isUsable && (it.codec == VideoCodec.HEVC || it.codec == VideoCodec.AV1) } -> {
                reasons[FEATURE_TEN_BIT_VIDEO] =
                    "HEVC/AV1 encoder present but no 10-bit profile advertised; record 8-bit."
                Support.PARTIAL
            }
            else -> {
                reasons[FEATURE_TEN_BIT_VIDEO] =
                    "No HEVC/AV1 encoder with a 10-bit profile on this device."
                Support.UNSUPPORTED
            }
        }

        // ---- Logical multi-camera / external --------------------------------
        val physicalIds = try {
            characteristics.physicalCameraIds.toList().sorted()
        } catch (e: Exception) {
            emptyList()
        }
        val hasLogicalCap =
            caps.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_LOGICAL_MULTI_CAMERA)
        val logicalMultiCamera = when {
            hasLogicalCap && physicalIds.isNotEmpty() -> Support.FULL
            hasLogicalCap || physicalIds.isNotEmpty() -> {
                reasons[FEATURE_LOGICAL_MULTI_CAMERA] =
                    "Logical multi-camera advertised incompletely " +
                        "(capability=$hasLogicalCap, physical ids=${physicalIds.size})."
                Support.PARTIAL
            }
            else -> {
                reasons[FEATURE_LOGICAL_MULTI_CAMERA] =
                    "Single physical camera; no logical multi-camera grouping."
                Support.UNSUPPORTED
            }
        }
        reasons[FEATURE_HDMI_OUTPUT] =
            "Android Camera2 has no HDMI/clean-feed output API. External USB/UVC cameras, " +
                "when supported by the device, appear as separate camera ids " +
                "(see Capability.externalCameraIds) rather than as an output."

        val evRange = characteristics
            .get(CameraCharacteristics.CONTROL_AE_COMPENSATION_RANGE)
            ?.let { it.lower..it.upper }
        val evStep = characteristics
            .get(CameraCharacteristics.CONTROL_AE_COMPENSATION_STEP)
            ?.toFloat()

        return CapabilityReport(
            cameraId = cameraId,
            sdkInt = sdkInt,
            deviceModel = "${Build.MANUFACTURER} ${Build.MODEL}".trim(),
            lensFacing = lensFacingName(
                characteristics.get(CameraCharacteristics.LENS_FACING)
            ),
            hardwareLevel = hardwareLevelName(
                characteristics.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL)
            ),
            manualSensor = manualSensor,
            manualPostProcessing = manualPostProcessing,
            readSensorSettings = readSensorSettings,
            raw = raw,
            rawSizes = rawSizes,
            heif = heif,
            heifSizes = heifSizes,
            variableAperture = variableAperture,
            apertures = apertures,
            focalLengthsMm = focalLengths,
            isoRange = isoRange,
            exposureTimeRangeNs = exposureRange,
            evRange = evRange,
            evStep = evStep,
            focusDistance = focusDistance,
            minFocusDiopters = minFocus,
            focusCalibration = focusCalibrationName(calibration),
            aeLock = aeLock,
            awbLock = awbLock,
            flashAvailable = characteristics
                .get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true,
            afModes = afModes,
            aeModes = characteristics
                .get(CameraCharacteristics.CONTROL_AE_AVAILABLE_MODES)
                ?.toList() ?: emptyList(),
            awbModes = characteristics
                .get(CameraCharacteristics.CONTROL_AWB_AVAILABLE_MODES)
                ?.toList() ?: emptyList(),
            opticalStabilization = opticalStabilization,
            opticalStabilizationModes = opticalModes.map { opticalStabilizationName(it) },
            videoStabilization = videoStabilization,
            videoStabilizationModes = videoModes.map { videoStabilizationName(it) },
            jpegSizes = jpegSizes,
            videoSizes = videoSizes,
            fpsRanges = fpsRanges,
            highSpeedVideoSizes = highSpeedSizes,
            highSpeedFpsRanges = highSpeedFps,
            codecs = codecs,
            tenBitVideo = tenBitVideo,
            logicalMultiCamera = logicalMultiCamera,
            physicalCameraIds = physicalIds,
            hdmiOutput = Support.UNSUPPORTED,
            reasons = reasons
        )
    }

    /**
     * Encoder capabilities for H.264, HEVC and AV1 from [MediaCodecList].
     * Always returns one entry per codec, [Support.UNSUPPORTED] when no
     * encoder for that mime type exists.
     */
    fun codecCapabilities(): List<CodecCapability> {
        val infos = try {
            MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos
                .filter { it.isEncoder }
        } catch (e: Exception) {
            emptyList()
        }
        return VideoCodec.entries.map { codec -> codecCapability(codec, infos) }
    }

    fun codecCapability(codec: VideoCodec): CodecCapability =
        codecCapabilities().firstOrNull { it.codec == codec }
            ?: CodecCapability(codec, codec.mimeType, Support.UNSUPPORTED)

    private fun codecCapability(
        codec: VideoCodec,
        encoders: List<MediaCodecInfo>
    ): CodecCapability {
        val mime = when (codec) {
            VideoCodec.H264 -> MediaFormat.MIMETYPE_VIDEO_AVC
            VideoCodec.HEVC -> MediaFormat.MIMETYPE_VIDEO_HEVC
            VideoCodec.AV1 -> MediaFormat.MIMETYPE_VIDEO_AV1
        }
        val matching = encoders.filter { info ->
            try {
                info.supportedTypes.any { it.equals(mime, ignoreCase = true) }
            } catch (e: Exception) {
                false
            }
        }
        if (matching.isEmpty()) {
            return CodecCapability(codec, mime, Support.UNSUPPORTED)
        }

        val profileNames = sortedSetOf<String>()
        var tenBit = false
        var maxWidth: Int? = null
        var maxHeight: Int? = null
        var maxBitrate: Int? = null
        var maxFps: Int? = null
        var sawVideoCapabilities = false

        for (info in matching) {
            val capabilities = try {
                info.getCapabilitiesForType(mime)
            } catch (e: Exception) {
                null
            } ?: continue
            for (profileLevel in capabilities.profileLevels ?: emptyArray()) {
                profileNames.add(profileName(codec, profileLevel.profile))
                if (isTenBitProfile(codec, profileLevel.profile)) tenBit = true
            }
            val video = capabilities.videoCapabilities
            if (video != null) {
                sawVideoCapabilities = true
                maxWidth = maxOfNullable(maxWidth, video.supportedWidths?.upper)
                maxHeight = maxOfNullable(maxHeight, video.supportedHeights?.upper)
                maxBitrate = maxOfNullable(maxBitrate, video.bitrateRange?.upper)
                maxFps = maxOfNullable(maxFps, video.supportedFrameRates?.upper)
            }
        }

        return CodecCapability(
            codec = codec,
            mimeType = mime,
            support = if (sawVideoCapabilities) Support.FULL else Support.PARTIAL,
            encoderNames = matching.map { it.name },
            profileNames = profileNames.toList(),
            tenBit = tenBit,
            maxWidth = maxWidth,
            maxHeight = maxHeight,
            maxBitrateBps = maxBitrate,
            maxFps = maxFps
        )
    }

    private fun isTenBitProfile(codec: VideoCodec, profile: Int): Boolean = when (codec) {
        VideoCodec.H264 ->
            profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10 ||
                profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh422 ||
                profile == MediaCodecInfo.CodecProfileLevel.AVCProfileHigh444
        VideoCodec.HEVC ->
            profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 ||
                profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 ||
                profile == MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus
        // Android only defines AV1 Main8/Main10 (+HDR10 variants); there are
        // no Main12/High profile constants, so unknown vendor profile ints
        // are not claimed as 10-bit.
        VideoCodec.AV1 ->
            profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 ||
                profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 ||
                profile == MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus
    }

    private fun profileName(codec: VideoCodec, profile: Int): String = when (codec) {
        VideoCodec.H264 -> when (profile) {
            MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline -> "Baseline"
            MediaCodecInfo.CodecProfileLevel.AVCProfileMain -> "Main"
            MediaCodecInfo.CodecProfileLevel.AVCProfileExtended -> "Extended"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh -> "High"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh10 -> "High10"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh422 -> "High422"
            MediaCodecInfo.CodecProfileLevel.AVCProfileHigh444 -> "High444"
            MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedBaseline -> "ConstrainedBaseline"
            MediaCodecInfo.CodecProfileLevel.AVCProfileConstrainedHigh -> "ConstrainedHigh"
            else -> "Profile$profile"
        }
        VideoCodec.HEVC -> when (profile) {
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain -> "Main"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10 -> "Main10"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMainStill -> "MainStill"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10 -> "Main10HDR10"
            MediaCodecInfo.CodecProfileLevel.HEVCProfileMain10HDR10Plus -> "Main10HDR10Plus"
            else -> "Profile$profile"
        }
        VideoCodec.AV1 -> when (profile) {
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain8 -> "Main8"
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10 -> "Main10"
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10 -> "Main10HDR10"
            MediaCodecInfo.CodecProfileLevel.AV1ProfileMain10HDR10Plus -> "Main10HDR10Plus"
            else -> "Profile$profile"
        }
    }

    private fun lensFacingName(facing: Int?): String = when (facing) {
        CameraMetadata.LENS_FACING_FRONT -> "front"
        CameraMetadata.LENS_FACING_BACK -> "back"
        CameraMetadata.LENS_FACING_EXTERNAL -> "external"
        else -> "unknown"
    }

    private fun hardwareLevelName(level: Int?): String = when (level) {
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "limited"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "full"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "legacy"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "level_3"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "external"
        else -> "unknown"
    }

    private fun focusCalibrationName(calibration: Int?): String = when (calibration) {
        CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_UNCALIBRATED -> "uncalibrated"
        CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_APPROXIMATE -> "approximate"
        CameraMetadata.LENS_INFO_FOCUS_DISTANCE_CALIBRATION_CALIBRATED -> "calibrated"
        else -> "unknown"
    }

    private fun opticalStabilizationName(mode: Int): String = when (mode) {
        CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_OFF -> "off"
        CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON -> "on"
        else -> "mode_$mode"
    }

    private fun videoStabilizationName(mode: Int): String = when (mode) {
        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_OFF -> "off"
        CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON -> "on"
        // CONTROL_VIDEO_STABILIZATION_MODE_PREVIEW_STABILIZATION (API 33+).
        2 -> "preview"
        else -> "mode_$mode"
    }

    private fun Size.toOption(): SizeOption = SizeOption(width, height)

    private fun maxOfNullable(current: Int?, candidate: Int?): Int? = when {
        current == null -> candidate
        candidate == null -> current
        else -> maxOf(current, candidate)
    }
}
