package com.aicam.pro

import android.Manifest
import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.hardware.camera2.CameraMetadata
import android.hardware.camera2.CaptureRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.speech.tts.TextToSpeech
import android.util.Base64
import android.util.Range
import android.view.Gravity
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.View
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.camera2.interop.Camera2CameraControl
import androidx.camera.camera2.interop.Camera2CameraInfo
import androidx.camera.camera2.interop.CaptureRequestOptions
import androidx.camera.camera2.interop.ExperimentalCamera2Interop
import androidx.camera.core.Camera
import androidx.camera.core.CameraSelector
import androidx.camera.core.ExperimentalGetImage
import androidx.camera.core.FocusMeteringAction
import androidx.camera.core.ImageAnalysis
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.ImageProxy
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.camera.video.FallbackStrategy
import androidx.camera.video.MediaStoreOutputOptions
import androidx.camera.video.Quality
import androidx.camera.video.QualitySelector
import androidx.camera.video.Recorder
import androidx.camera.video.Recording
import androidx.camera.video.VideoCapture
import androidx.camera.video.VideoRecordEvent
import androidx.camera.view.PreviewView
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.face.Face
import com.google.mlkit.vision.face.FaceDetection
import com.google.mlkit.vision.face.FaceDetector
import com.google.mlkit.vision.face.FaceDetectorOptions
import com.google.mlkit.vision.objects.DetectedObject
import com.google.mlkit.vision.objects.ObjectDetection
import com.google.mlkit.vision.objects.ObjectDetector
import com.google.mlkit.vision.objects.defaults.ObjectDetectorOptions
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.atan2

class MainActivity : AppCompatActivity(), SensorEventListener {

    private enum class CamMode { AUTOPILOT, PANORAMA, VIDEO, MANUAL }

    private enum class WbPreset(val label: String, val mode: Int) {
        AUTO("WB: AUTO", CameraMetadata.CONTROL_AWB_MODE_AUTO),
        DAYLIGHT("WB: 5500K", CameraMetadata.CONTROL_AWB_MODE_DAYLIGHT),
        CLOUDY("WB: 6500K", CameraMetadata.CONTROL_AWB_MODE_CLOUDY_DAYLIGHT),
        SHADE("WB: 7500K", CameraMetadata.CONTROL_AWB_MODE_SHADE),
        WARM("WB: 3200K", CameraMetadata.CONTROL_AWB_MODE_INCANDESCENT)
    }

    private data class SceneMetrics(
        val avgLuma: Int,
        val centerLuma: Int,
        val highlightRatio: Float,
        val histBins: IntArray
    )

    private lateinit var previewView: PreviewView
    private lateinit var overlayView: OverlayView
    private lateinit var topPillBar: LinearLayout
    private lateinit var tvBadge: TextView
    private lateinit var tvRecTimer: TextView
    private lateinit var tvAiStatus: TextView
    private lateinit var tvCoach: TextView
    private lateinit var tvIso: TextView
    private lateinit var tvShutter: TextView
    private lateinit var tvFocus: TextView
    private lateinit var tvZoom: TextView
    private lateinit var bottomDeck: LinearLayout
    private lateinit var manualPanel: LinearLayout
    private lateinit var chipScroll: HorizontalScrollView
    private lateinit var seekIso: SeekBar
    private lateinit var seekShutter: SeekBar
    private lateinit var seekFocus: SeekBar

    private lateinit var btnFlash: TextView
    private lateinit var btnGemini: TextView
    private lateinit var btnSpecs: TextView
    private lateinit var btnFlip: TextView
    private lateinit var btnWb: TextView
    private lateinit var btnStyle: TextView
    private lateinit var btnAperture: TextView
    private lateinit var btnHdrNight: TextView
    private lateinit var btnHist: TextView
    private lateinit var btnAutoClick: TextView
    private lateinit var btnVoice: TextView
    private lateinit var btnAiStudio: TextView
    private lateinit var btnDirector: TextView
    private lateinit var btnZUW: TextView
    private lateinit var btnZ1: TextView
    private lateinit var btnZ15: TextView
    private lateinit var btnZ2: TextView
    private lateinit var btnZ3: TextView
    private lateinit var tabAutopilot: TextView
    private lateinit var tabPano: TextView
    private lateinit var tabVideo: TextView
    private lateinit var tabManual: TextView
    private lateinit var btnGalleryWrap: FrameLayout
    private lateinit var ivGalleryThumb: ImageView
    private lateinit var btnCaptureOuter: FrameLayout
    private lateinit var vCaptureInner: View

    private var camera: Camera? = null
    private var imageCapture: ImageCapture? = null
    private var videoCapture: VideoCapture<Recorder>? = null
    private var activeRecording: Recording? = null

    private var lensFacing = CameraSelector.LENS_FACING_BACK
    private var currentMode = CamMode.AUTOPILOT
    private var currentStyle = PhotoStyle.TRUE_PRO
    private var currentAperture = ApertureSetting.AUTO
    private var currentWb = WbPreset.AUTO
    private var isRecording = false
    private var isFusionEnabled = true
    private var isHistogramEnabled = true
    private var isAutoClickEnabled = true
    private var isVoiceEnabled = true
    private var isAiStudioApiEnabled = false
    private var flashMode = ImageCapture.FLASH_MODE_AUTO
    private var torchEnabled = false

    private var isoRange: Range<Int>? = null
    private var exposureRange: Range<Long>? = null
    private var minFocusDistance: Float = 0f
    private var minZoomRatio: Float = 1.0f
    private var hasUltraWide: Boolean = false
    private var activeShutterSteps: List<Pair<String, Long>> = emptyList()
    private var hasOis = false
    private var hasEis = false
    private var supportsHqNoiseReduction = false
    private var supportsHqEdge = false
    private var supportsHqAberration = false
    private var hardwareReport: String = "Scanning..."
    private var lastSavedUri: Uri? = null

    // Panorama capture state
    @Volatile private var isPanoRunning = false
    @Volatile private var stopPanoRequested = false
    private val panoFiles = mutableListOf<File>()

    private val mainHandler = Handler(Looper.getMainLooper())
    private lateinit var analysisExecutor: ExecutorService
    private lateinit var ioExecutor: ExecutorService
    private lateinit var apiExecutor: ExecutorService
    private lateinit var faceDetector: FaceDetector
    private lateinit var objectDetector: ObjectDetector
    private lateinit var photoEngine: AiPhotoEngine
    private lateinit var sensorManager: SensorManager
    private var accelerometer: Sensor? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false

    @Volatile private var currentRollDeg = 0f
    @Volatile private var currentPitchZ = 0f
    @Volatile private var shakeIntensity = 0f
    @Volatile private var tripodSteadyTicks = 0
    @Volatile private var latestAvgLuma = 128
    @Volatile private var latestHighlightRatio = 0f
    @Volatile private var latestHasHuman = false
    @Volatile private var usedUltraWideLens = false
    private var lastAx = 0f
    private var lastAy = 0f
    private var lastAz = 0f

    private var lastVoiceTime = 0L
    private var lastVoiceTip = ""
    private var lastAutoClickTime = 0L
    private var lastObjectAutoClickSig = ""
    private var lastAutoFocusTime = 0L
    private var lastEvAdjustTime = 0L
    private var lastManualZoomTime = 0L
    private var lastAutoLensTime = 0L
    private var lastHardwareProfileTime = 0L
    private var lastStatusHoldUntil = 0L
    private var lastAppliedEnvTag = ""
    private var currentEvIndex = 0
    private var stablePerfectFrames = 0
    @Volatile private var isCapturingPhoto = false
    @Volatile private var pendingApiJobs = 0

    private val allShutterPresets = listOf(
        "1/4000s" to 250_000L,
        "1/2000s" to 500_000L,
        "1/1000s" to 1_000_000L,
        "1/500s" to 2_000_000L,
        "1/250s" to 4_000_000L,
        "1/125s" to 8_000_000L,
        "1/60s" to 16_666_666L,
        "1/30s" to 33_333_333L,
        "1/15s" to 66_666_666L,
        "1/8s" to 125_000_000L,
        "1/4s" to 250_000_000L,
        "1/2s" to 500_000_000L,
        "1s" to 1_000_000_000L,
        "2s" to 2_000_000_000L,
        "4s" to 4_000_000_000L
    )

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            if (results[Manifest.permission.CAMERA] == true) {
                hardwareReport = scanAllCameraHardware()
                startCamera()
            } else {
                Toast.makeText(this, "Camera permission zaroori hai", Toast.LENGTH_LONG).show()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        window.navigationBarColor = Color.parseColor("#CC09090B")
        setContentView(R.layout.activity_main)

        bindViews()
        applyGenZStyling()

        analysisExecutor = Executors.newSingleThreadExecutor()
        ioExecutor = Executors.newSingleThreadExecutor()
        apiExecutor = Executors.newSingleThreadExecutor()

        val faceOptions = FaceDetectorOptions.Builder()
            .setPerformanceMode(FaceDetectorOptions.PERFORMANCE_MODE_FAST)
            .setClassificationMode(FaceDetectorOptions.CLASSIFICATION_MODE_ALL)
            .setMinFaceSize(0.10f)
            .enableTracking()
            .build()
        faceDetector = FaceDetection.getClient(faceOptions)

        val objectOptions = ObjectDetectorOptions.Builder()
            .setDetectorMode(ObjectDetectorOptions.STREAM_MODE)
            .enableMultipleObjects()
            .build()
        objectDetector = ObjectDetection.getClient(objectOptions)

        photoEngine = AiPhotoEngine(this, faceDetector)

        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        accelerometer = sensorManager.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)

        tts = TextToSpeech(this) { status ->
            if (status == TextToSpeech.SUCCESS) {
                val res = tts?.setLanguage(Locale("hi", "IN"))
                if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale("en", "IN"))
                }
                tts?.setSpeechRate(1.06f)
                ttsReady = true
            }
        }

        setupButtons()
        setupSliders()
        setupGestures()
        updateUIState()

        if (ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            == PackageManager.PERMISSION_GRANTED
        ) {
            hardwareReport = scanAllCameraHardware()
            startCamera()
        } else {
            permissionLauncher.launch(
                arrayOf(Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO)
            )
        }
    }

    private fun bindViews() {
        previewView = findViewById(R.id.previewView)
        overlayView = findViewById(R.id.overlayView)
        topPillBar = findViewById(R.id.topPillBar)
        tvBadge = findViewById(R.id.tvBadge)
        tvRecTimer = findViewById(R.id.tvRecTimer)
        tvAiStatus = findViewById(R.id.tvAiStatus)
        tvCoach = findViewById(R.id.tvCoach)
        tvIso = findViewById(R.id.tvIso)
        tvShutter = findViewById(R.id.tvShutter)
        tvFocus = findViewById(R.id.tvFocus)
        tvZoom = findViewById(R.id.tvZoom)
        bottomDeck = findViewById(R.id.bottomDeck)
        manualPanel = findViewById(R.id.manualPanel)
        chipScroll = findViewById(R.id.chipScroll)
        seekIso = findViewById(R.id.seekIso)
        seekShutter = findViewById(R.id.seekShutter)
        seekFocus = findViewById(R.id.seekFocus)
        btnFlash = findViewById(R.id.btnFlash)
        btnGemini = findViewById(R.id.btnGemini)
        btnSpecs = findViewById(R.id.btnSpecs)
        btnFlip = findViewById(R.id.btnFlip)
        btnWb = findViewById(R.id.btnWb)
        btnStyle = findViewById(R.id.btnStyle)
        btnAperture = findViewById(R.id.btnAperture)
        btnHdrNight = findViewById(R.id.btnHdrNight)
        btnHist = findViewById(R.id.btnHist)
        btnAutoClick = findViewById(R.id.btnAutoClick)
        btnVoice = findViewById(R.id.btnVoice)
        btnAiStudio = findViewById(R.id.btnAiStudio)
        btnDirector = findViewById(R.id.btnDirector)
        btnZUW = findViewById(R.id.btnZUW)
        btnZ1 = findViewById(R.id.btnZ1)
        btnZ15 = findViewById(R.id.btnZ15)
        btnZ2 = findViewById(R.id.btnZ2)
        btnZ3 = findViewById(R.id.btnZ3)
        tabAutopilot = findViewById(R.id.tabAutopilot)
        tabPano = findViewById(R.id.tabPano)
        tabVideo = findViewById(R.id.tabVideo)
        tabManual = findViewById(R.id.tabManual)
        btnGalleryWrap = findViewById(R.id.btnGalleryWrap)
        ivGalleryThumb = findViewById(R.id.ivGalleryThumb)
        btnCaptureOuter = findViewById(R.id.btnCaptureOuter)
        vCaptureInner = findViewById(R.id.vCaptureInner)
    }

    // ==================== GEN-Z FLAGSHIP UI ENGINE ====================

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun makePill(
        fillHex: String,
        strokeHex: String = "#2AFFFFFF",
        radiusDp: Int = 22,
        strokeDp: Int = 1
    ): GradientDrawable = GradientDrawable().apply {
        shape = GradientDrawable.RECTANGLE
        cornerRadius = dp(radiusDp).toFloat()
        setColor(Color.parseColor(fillHex))
        if (strokeDp > 0) setStroke(dp(strokeDp), Color.parseColor(strokeHex))
    }

    private fun applyGenZStyling() {
        topPillBar.background = makePill("#A6101015", "#26FFFFFF", 24, 1)
        tvCoach.background = makePill("#BA0E0E12", "#22FFFFFF", 20, 1)
        tvRecTimer.background = makePill("#E6FF2E4D", "#44FFFFFF", 18, 1)
        tvAiStatus.background = makePill("#EECCFF00", "#FFFFFF", 18, 1)
        manualPanel.background = makePill("#CC121218", "#2BFFFFFF", 18, 1)

        bottomDeck.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(Color.TRANSPARENT, Color.parseColor("#C809090B"), Color.parseColor("#F509090B"))
        )

        btnFlash.background = makePill("#22FFFFFF", "#1FFFFFFF", 15, 1)
        btnGemini.background = makePill("#26CCFF00", "#55CCFF00", 15, 1)
        btnSpecs.background = makePill("#18FFFFFF", "#18FFFFFF", 15, 1)
        btnWb.background = makePill("#2238BDF8", "#4438BDF8", 13, 1)
        btnFlip.background = makePill("#B316161C", "#33FFFFFF", 25, 1)
        btnGalleryWrap.background = makePill("#B316161C", "#44FFFFFF", 14, 1)
        ivGalleryThumb.clipToOutline = true

        listOf(btnZUW, btnZ1, btnZ15, btnZ2, btnZ3).forEach {
            it.background = makePill("#8014141A", "#22FFFFFF", 14, 1)
        }
    }

    private fun styleChip(view: TextView, active: Boolean, activeFill: String = "#CCFF00", activeText: String = "#09090B") {
        if (active) {
            view.background = makePill(activeFill, "#00000000", 18, 0)
            view.setTextColor(Color.parseColor(activeText))
        } else {
            view.background = makePill("#9914141B", "#26FFFFFF", 18, 1)
            view.setTextColor(Color.parseColor("#E4E4E7"))
        }
    }

    private fun styleShutterButton() {
        val ringColor = when {
            isRecording -> "#FF2E4D"
            isPanoRunning -> "#38BDF8"
            currentMode == CamMode.AUTOPILOT -> "#CCFF00"
            currentMode == CamMode.PANORAMA -> "#38BDF8"
            else -> "#FFFFFF"
        }
        btnCaptureOuter.background = makePill("#26000000", ringColor, 38, 3)

        val lp = vCaptureInner.layoutParams as FrameLayout.LayoutParams
        when {
            (currentMode == CamMode.VIDEO && isRecording) || isPanoRunning -> {
                lp.width = dp(28); lp.height = dp(28)
                vCaptureInner.background = makePill(if (isPanoRunning) "#38BDF8" else "#FF2E4D", "#00000000", 8, 0)
            }
            currentMode == CamMode.VIDEO -> {
                lp.width = dp(58); lp.height = dp(58)
                vCaptureInner.background = makePill("#FF2E4D", "#00000000", 29, 0)
            }
            isCapturingPhoto -> {
                lp.width = dp(48); lp.height = dp(48)
                vCaptureInner.background = makePill("#CCFF00", "#00000000", 24, 0)
            }
            else -> {
                lp.width = dp(58); lp.height = dp(58)
                vCaptureInner.background = makePill("#FFFFFF", "#00000000", 29, 0)
            }
        }
        lp.gravity = Gravity.CENTER
        vCaptureInner.layoutParams = lp
    }

    private fun updateUIState() {
        val isAuto = currentMode == CamMode.AUTOPILOT
        val isVideo = currentMode == CamMode.VIDEO
        val isPano = currentMode == CamMode.PANORAMA
        val isManual = currentMode == CamMode.MANUAL

        manualPanel.visibility = if (isManual) View.VISIBLE else View.GONE
        chipScroll.visibility = if (isAuto || isVideo) View.VISIBLE else View.GONE
        tvCoach.visibility = if (isManual) View.GONE else View.VISIBLE

        btnStyle.visibility = if (isAuto) View.VISIBLE else View.GONE
        btnAperture.visibility = if (isAuto) View.VISIBLE else View.GONE
        btnHdrNight.visibility = if (isAuto) View.VISIBLE else View.GONE
        btnAutoClick.visibility = if (isAuto) View.VISIBLE else View.GONE
        btnAiStudio.visibility = if (isAuto) View.VISIBLE else View.GONE
        btnZUW.visibility = if (hasUltraWide) View.VISIBLE else View.GONE

        tvFocus.visibility = if (minFocusDistance > 0f) View.VISIBLE else View.GONE
        seekFocus.visibility = if (minFocusDistance > 0f) View.VISIBLE else View.GONE

        if (isVideo) {
            btnFlash.text = if (torchEnabled) "⚡ON" else "⚡OFF"
        } else {
            btnFlash.text = when (flashMode) {
                ImageCapture.FLASH_MODE_AUTO -> "⚡A"
                ImageCapture.FLASH_MODE_ON -> "⚡ON"
                else -> "⚡OFF"
            }
        }

        btnStyle.text = currentStyle.label
        styleChip(btnStyle, true, if (currentStyle == PhotoStyle.S26_VIVID) "#38BDF8" else "#CCFF00", "#09090B")

        btnAperture.text = currentAperture.label
        styleChip(btnAperture, currentAperture != ApertureSetting.AUTO, "#C084FC", "#09090B")

        btnHdrNight.text = if (isFusionEnabled) "DEEP FUSION" else "SINGLE HQ"
        styleChip(btnHdrNight, isFusionEnabled, "#27272A", "#CCFF00")

        styleChip(btnHist, isHistogramEnabled, "#27272A", "#CCFF00")
        styleChip(btnAutoClick, isAutoClickEnabled, "#27272A", "#CCFF00")
        styleChip(btnVoice, isVoiceEnabled, "#27272A", "#CCFF00")

        btnAiStudio.text = if (isAiStudioApiEnabled) "✦ API ON" else "✦ API"
        styleChip(btnAiStudio, isAiStudioApiEnabled, "#CCFF00", "#09090B")
        styleChip(btnDirector, false)

        btnWb.text = currentWb.label

        styleChip(tabAutopilot, isAuto, "#CCFF00", "#09090B")
        styleChip(tabPano, isPano, "#38BDF8", "#09090B")
        styleChip(tabVideo, isVideo, "#FF2E4D", "#FFFFFF")
        styleChip(tabManual, isManual, "#CCFF00", "#09090B")

        tvAiStatus.visibility = if (pendingApiJobs > 0 || isCapturingPhoto || isPanoRunning) View.VISIBLE else View.GONE
        if (isPanoRunning) {
            tvAiStatus.text = "✦ PANORAMA (${panoFiles.size}/5) — PAN RIGHT →"
        } else if (isCapturingPhoto) {
            tvAiStatus.text = "✦ DEEP FUSION DENOISING..."
        } else if (pendingApiJobs > 0) {
            tvAiStatus.text = "✦ API STUDIO ($pendingApiJobs)..."
        }

        styleShutterButton()
    }

    // ==================== BUTTON & GESTURE INTERACTIONS ====================

    private fun setupButtons() {
        btnSpecs.setOnClickListener {
            AlertDialog.Builder(this)
                .setTitle("Phone Camera DNA Report")
                .setMessage(hardwareReport)
                .setPositiveButton("OK", null)
                .show()
        }

        btnGemini.setOnClickListener { sendLastPhotoToGeminiProApp() }
        btnGemini.setOnLongClickListener { showApiSettingsDialog(); true }

        btnFlip.setOnClickListener {
            if (isRecording || isCapturingPhoto || isPanoRunning) return@setOnClickListener
            lensFacing = if (lensFacing == CameraSelector.LENS_FACING_BACK) {
                CameraSelector.LENS_FACING_FRONT
            } else {
                CameraSelector.LENS_FACING_BACK
            }
            if (currentMode == CamMode.MANUAL || currentMode == CamMode.PANORAMA) {
                currentMode = CamMode.AUTOPILOT
            }
            stablePerfectFrames = 0
            lastObjectAutoClickSig = ""
            currentEvIndex = 0
            torchEnabled = false
            updateUIState()
            startCamera()
        }

        tabAutopilot.setOnClickListener { switchMode(CamMode.AUTOPILOT) }
        tabPano.setOnClickListener {
            if (lensFacing == CameraSelector.LENS_FACING_FRONT) {
                lensFacing = CameraSelector.LENS_FACING_BACK
                switchMode(CamMode.PANORAMA, forceRestart = true)
            } else {
                switchMode(CamMode.PANORAMA)
            }
        }
        tabVideo.setOnClickListener { switchMode(CamMode.VIDEO) }
        tabManual.setOnClickListener {
            if (isoRange == null || activeShutterSteps.isEmpty()) {
                Toast.makeText(this, "Ye lens manual ISO/Shutter support nahi karta", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            switchMode(CamMode.MANUAL)
        }

        btnFlash.setOnClickListener {
            if (currentMode == CamMode.VIDEO) {
                torchEnabled = !torchEnabled
                camera?.cameraControl?.enableTorch(torchEnabled)
            } else {
                flashMode = when (flashMode) {
                    ImageCapture.FLASH_MODE_AUTO -> ImageCapture.FLASH_MODE_ON
                    ImageCapture.FLASH_MODE_ON -> ImageCapture.FLASH_MODE_OFF
                    else -> ImageCapture.FLASH_MODE_AUTO
                }
                imageCapture?.flashMode = flashMode
            }
            updateUIState()
        }

        btnStyle.setOnClickListener {
            val all = PhotoStyle.values()
            currentStyle = all[(currentStyle.ordinal + 1) % all.size]
            updateUIState()
            Toast.makeText(this, "Style: ${currentStyle.label}", Toast.LENGTH_SHORT).show()
        }

        btnAperture.setOnClickListener {
            val all = ApertureSetting.values()
            currentAperture = all[(currentAperture.ordinal + 1) % all.size]
            updateUIState()
            Toast.makeText(this, "Aperture: ${currentAperture.label}", Toast.LENGTH_SHORT).show()
        }

        btnHdrNight.setOnClickListener {
            isFusionEnabled = !isFusionEnabled
            updateUIState()
            val msg = if (isFusionEnabled) "Deep Fusion Denoise & Smart HDR 5 ON" else "Fast Single HQ Mode"
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        btnHist.setOnClickListener {
            isHistogramEnabled = !isHistogramEnabled
            updateUIState()
        }

        btnAutoClick.setOnClickListener {
            isAutoClickEnabled = !isAutoClickEnabled
            lastObjectAutoClickSig = ""
            updateUIState()
        }

        btnVoice.setOnClickListener {
            isVoiceEnabled = !isVoiceEnabled
            updateUIState()
        }

        btnWb.setOnClickListener {
            val all = WbPreset.values()
            currentWb = all[(currentWb.ordinal + 1) % all.size]
            updateUIState()
            if (currentMode == CamMode.MANUAL) applyManualOrAutoControl()
        }

        btnAiStudio.setOnClickListener {
            if (getGeminiKey().isBlank()) {
                showApiSettingsDialog()
                return@setOnClickListener
            }
            isAiStudioApiEnabled = !isAiStudioApiEnabled
            updateUIState()
        }
        btnAiStudio.setOnLongClickListener { showApiSettingsDialog(); true }

        btnDirector.setOnClickListener {
            val key = getGeminiKey()
            if (key.isBlank()) showApiSettingsDialog() else askGeminiCreativeDirector(key)
        }

        btnZUW.setOnClickListener { setQuickZoom(minZoomRatio, "13mm", userInitiated = true) }
        btnZ1.setOnClickListener { setQuickZoom(1.0f, "24mm", userInitiated = true) }
        btnZ15.setOnClickListener { setQuickZoom(1.5f, "35mm", userInitiated = true) }
        btnZ2.setOnClickListener { setQuickZoom(2.0f, "48mm", userInitiated = true) }
        btnZ3.setOnClickListener { setQuickZoom(3.0f, "72mm", userInitiated = true) }

        btnGalleryWrap.setOnClickListener { openLastPhotoInGallery() }

        btnCaptureOuter.setOnClickListener {
            when (currentMode) {
                CamMode.VIDEO -> if (isRecording) stopVideoRecording() else startVideoRecording()
                CamMode.PANORAMA -> {
                    if (isPanoRunning) {
                        stopPanoRequested = true
                    } else {
                        startPanoramaCapture()
                    }
                }
                else -> triggerCapture(isAuto = false)
            }
        }
    }

    private fun switchMode(target: CamMode, forceRestart: Boolean = false) {
        if (isCapturingPhoto || isPanoRunning) return
        if (isRecording) stopVideoRecording()
        val wasVideo = (currentMode == CamMode.VIDEO)
        val willBeVideo = (target == CamMode.VIDEO)
        currentMode = target
        torchEnabled = false
        lastObjectAutoClickSig = ""
        updateUIState()
        if (target == CamMode.PANORAMA) {
            tvBadge.text = "✦ PANORAMA • WIDE STITCH"
            showCoachStatus("Shutter dabao aur phone dheere RIGHT → ghumao", "#38BDF8", 4500L)
        }
        if (forceRestart || wasVideo != willBeVideo) {
            startCamera()
        } else {
            applyManualOrAutoControl()
        }
    }

    private fun sendLastPhotoToGeminiProApp() {
        val uri = lastSavedUri
        if (uri == null) {
            Toast.makeText(this, "Pehle ek photo click karo, phir ✦ GEMINI dabao", Toast.LENGTH_SHORT).show()
            return
        }
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("AI Studio Prompt", AiPhotoEngine.DEFAULT_STUDIO_PROMPT))
        Toast.makeText(this, "Prompt copied! Gemini me paste karke Send dabao", Toast.LENGTH_LONG).show()

        val shareIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/*"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, AiPhotoEngine.DEFAULT_STUDIO_PROMPT)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            startActivity(Intent.createChooser(shareIntent, "Send Photo to Gemini Pro"))
        } catch (_: Exception) {
            Toast.makeText(this, "Share sheet nahi khuli — prompt clipboard me copied hai", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setQuickZoom(ratio: Float, eqLabel: String, userInitiated: Boolean) {
        val cam = camera ?: return
        val zState = cam.cameraInfo.zoomState.value ?: return
        val clamped = ratio.coerceIn(zState.minZoomRatio, zState.maxZoomRatio.coerceAtMost(10f))
        cam.cameraControl.setZoomRatio(clamped)
        usedUltraWideLens = clamped < 0.95f
        if (userInitiated) lastManualZoomTime = System.currentTimeMillis()
        tvZoom.text = eqLabel
    }

    private fun autoSwitchLensIfSupported(wantUltraWide: Boolean) {
        if (!hasUltraWide) return
        val now = System.currentTimeMillis()
        // Respect user's manual zoom for 10 seconds
        if (now - lastManualZoomTime < 10_000L || now - lastAutoLensTime < 2200L) return
        if (wantUltraWide == usedUltraWideLens) return
        lastAutoLensTime = now
        runOnUiThread {
            if (wantUltraWide) {
                setQuickZoom(minZoomRatio, "13mm UW", userInitiated = false)
            } else {
                setQuickZoom(1.0f, "24mm", userInitiated = false)
            }
        }
    }

    private fun openLastPhotoInGallery() {
        try {
            val intent = if (lastSavedUri != null) {
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(lastSavedUri, "image/*")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
            } else {
                Intent(Intent.ACTION_VIEW, MediaStore.Images.Media.EXTERNAL_CONTENT_URI)
            }
            startActivity(intent)
        } catch (_: Exception) {
            Toast.makeText(this, "Gallery me Pictures/AICam-Pro check karo", Toast.LENGTH_SHORT).show()
        }
    }

    private fun updateGalleryThumbnail(uri: Uri?) {
        if (uri == null) return
        lastSavedUri = uri
        ioExecutor.execute {
            try {
                val opts = BitmapFactory.Options().apply { inSampleSize = 8 }
                val bmp = contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
                if (bmp != null) {
                    runOnUiThread { ivGalleryThumb.setImageBitmap(bmp) }
                }
            } catch (_: Exception) {}
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    private fun setupGestures() {
        val scaleDetector = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(detector: ScaleGestureDetector): Boolean {
                val cam = camera ?: return false
                val zState = cam.cameraInfo.zoomState.value ?: return false
                val nextZoom = (zState.zoomRatio * detector.scaleFactor)
                    .coerceIn(zState.minZoomRatio, zState.maxZoomRatio.coerceAtMost(10f))
                cam.cameraControl.setZoomRatio(nextZoom)
                usedUltraWideLens = nextZoom < 0.95f
                lastManualZoomTime = System.currentTimeMillis()
                tvZoom.text = String.format(Locale.US, "%.1fx", nextZoom)
                return true
            }
        })

        previewView.setOnTouchListener { _, event ->
            scaleDetector.onTouchEvent(event)
            if (event.action == MotionEvent.ACTION_UP && !scaleDetector.isInProgress) {
                val cam = camera ?: return@setOnTouchListener true
                val point = previewView.meteringPointFactory.createPoint(event.x, event.y)
                val action = FocusMeteringAction.Builder(
                    point,
                    FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
                ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
                cam.cameraControl.startFocusAndMetering(action)
                overlayView.showFocusRing(event.x, event.y)
                lastObjectAutoClickSig = ""
            }
            true
        }
    }

    private fun setupSliders() {
        val listener = object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && currentMode == CamMode.MANUAL) applyManualOrAutoControl()
            }
            override fun onStartTrackingTouch(sb: SeekBar?) {}
            override fun onStopTrackingTouch(sb: SeekBar?) {}
        }
        seekIso.setOnSeekBarChangeListener(listener)
        seekShutter.setOnSeekBarChangeListener(listener)
        seekFocus.setOnSeekBarChangeListener(listener)
    }

    override fun onResume() {
        super.onResume()
        accelerometer?.let {
            sensorManager.registerListener(this, it, SensorManager.SENSOR_DELAY_UI)
        }
    }

    override fun onPause() {
        super.onPause()
        sensorManager.unregisterListener(this)
    }

    override fun onDestroy() {
        super.onDestroy()
        activeRecording?.stop()
        analysisExecutor.shutdown()
        ioExecutor.shutdown()
        apiExecutor.shutdown()
        photoEngine.close()
        faceDetector.close()
        objectDetector.close()
        tts?.stop()
        tts?.shutdown()
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (event.sensor.type == Sensor.TYPE_ACCELEROMETER) {
            val ax = event.values[0]
            val ay = event.values[1]
            val az = event.values[2]
            currentRollDeg = Math.toDegrees(atan2(ax.toDouble(), ay.toDouble())).toFloat()
            currentPitchZ = az
            val delta = abs(ax - lastAx) + abs(ay - lastAy) + abs(az - lastAz)
            shakeIntensity = shakeIntensity * 0.65f + delta * 0.35f
            tripodSteadyTicks = if (shakeIntensity < 0.16f) (tripodSteadyTicks + 1).coerceAtMost(100) else 0
            lastAx = ax; lastAy = ay; lastAz = az
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}

    // ==================== HARDWARE-ADAPTIVE CAMERA PIPELINE ====================

    @OptIn(ExperimentalCamera2Interop::class)
    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener({
            val cameraProvider = cameraProviderFuture.get()
            val preview = Preview.Builder().build().also {
                it.setSurfaceProvider(previewView.surfaceProvider)
            }

            val imageAnalysis = ImageAnalysis.Builder()
                .setBackpressureStrategy(ImageAnalysis.STRATEGY_KEEP_ONLY_LATEST)
                .build()
            imageAnalysis.setAnalyzer(analysisExecutor) { imageProxy ->
                analyzeFrame(imageProxy)
            }

            val cameraSelector = CameraSelector.Builder()
                .requireLensFacing(lensFacing)
                .build()

            try {
                cameraProvider.unbindAll()
                val boundCamera: Camera = if (currentMode == CamMode.VIDEO) {
                    imageCapture = null
                    val recorder = Recorder.Builder()
                        .setQualitySelector(
                            QualitySelector.from(
                                Quality.FHD,
                                FallbackStrategy.lowerQualityOrHigherThan(Quality.HD)
                            )
                        )
                        .build()
                    videoCapture = VideoCapture.withOutput(recorder)
                    try {
                        cameraProvider.bindToLifecycle(
                            this, cameraSelector, preview, videoCapture, imageAnalysis
                        )
                    } catch (_: Exception) {
                        cameraProvider.unbindAll()
                        cameraProvider.bindToLifecycle(this, cameraSelector, preview, videoCapture)
                    }
                } else {
                    videoCapture = null
                    // CRITICAL V8 CLARITY FIX: MAXIMIZE_QUALITY restores full hardware ISP MFNR & sharpening!
                    imageCapture = ImageCapture.Builder()
                        .setCaptureMode(ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY)
                        .setFlashMode(flashMode)
                        .build()
                    cameraProvider.bindToLifecycle(
                        this, cameraSelector, preview, imageCapture, imageAnalysis
                    )
                }

                camera = boundCamera
                val zState = boundCamera.cameraInfo.zoomState.value
                minZoomRatio = zState?.minZoomRatio ?: 1.0f
                hasUltraWide = (minZoomRatio < 0.95f && lensFacing == CameraSelector.LENS_FACING_BACK)
                usedUltraWideLens = false
                if (hasUltraWide) {
                    btnZUW.text = String.format(Locale.US, "%.1fx", minZoomRatio)
                }

                val c2Info = Camera2CameraInfo.from(boundCamera.cameraInfo)
                isoRange = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
                exposureRange = c2Info.getCameraCharacteristic(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
                minFocusDistance = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_MINIMUM_FOCUS_DISTANCE) ?: 0f
                val oisModes = c2Info.getCameraCharacteristic(CameraCharacteristics.LENS_INFO_AVAILABLE_OPTICAL_STABILIZATION)
                val eisModes = c2Info.getCameraCharacteristic(CameraCharacteristics.CONTROL_AVAILABLE_VIDEO_STABILIZATION_MODES)
                val nrModes = c2Info.getCameraCharacteristic(CameraCharacteristics.NOISE_REDUCTION_AVAILABLE_NOISE_REDUCTION_MODES)
                val edgeModes = c2Info.getCameraCharacteristic(CameraCharacteristics.EDGE_AVAILABLE_EDGE_MODES)
                val abModes = c2Info.getCameraCharacteristic(CameraCharacteristics.COLOR_CORRECTION_AVAILABLE_ABERRATION_MODES)

                hasOis = oisModes?.contains(CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON) == true
                hasEis = eisModes?.contains(CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON) == true
                supportsHqNoiseReduction = nrModes?.contains(CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY) == true
                supportsHqEdge = edgeModes?.contains(CameraMetadata.EDGE_MODE_HIGH_QUALITY) == true
                supportsHqAberration = abModes?.contains(CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY) == true

                activeShutterSteps = exposureRange?.let { range ->
                    allShutterPresets.filter { it.second in range.lower..range.upper }
                } ?: emptyList()

                if (activeShutterSteps.isNotEmpty()) {
                    seekShutter.max = activeShutterSteps.size - 1
                    seekShutter.progress = activeShutterSteps.size / 2
                }

                seekFocus.progress = 0
                currentEvIndex = 0
                lastAppliedEnvTag = ""
                updateUIState()
                applyManualOrAutoControl()
            } catch (e: Exception) {
                Toast.makeText(this, "Camera start error: ${e.message}", Toast.LENGTH_LONG).show()
            }
        }, ContextCompat.getMainExecutor(this))
    }

    // ==================== LIVE ENVIRONMENT & AUTO-LENS BRAIN ====================

    @OptIn(ExperimentalGetImage::class)
    private fun analyzeFrame(imageProxy: ImageProxy) {
        if (isCapturingPhoto || isPanoRunning) {
            imageProxy.close()
            return
        }
        val mediaImage = imageProxy.image
        if (mediaImage == null) {
            imageProxy.close()
            return
        }

        val metrics = computeSceneMetrics(imageProxy)
        latestAvgLuma = metrics.avgLuma
        latestHighlightRatio = metrics.highlightRatio

        if (currentMode == CamMode.MANUAL || currentMode == CamMode.PANORAMA) {
            runOnUiThread {
                overlayView.updateOverlay(
                    boxes = emptyList(),
                    score = 0,
                    roll = currentRollDeg,
                    aiActive = (currentMode == CamMode.PANORAMA),
                    recording = isRecording,
                    histogramBins = metrics.histBins,
                    clipWarning = metrics.highlightRatio > 0.12f,
                    showHist = isHistogramEnabled && currentMode == CamMode.MANUAL
                )
            }
            imageProxy.close()
            return
        }

        val rotation = imageProxy.imageInfo.rotationDegrees
        val uprightW = if (rotation == 90 || rotation == 270) imageProxy.height else imageProxy.width
        val uprightH = if (rotation == 90 || rotation == 270) imageProxy.width else imageProxy.height
        val inputImage = InputImage.fromMediaImage(mediaImage, rotation)

        faceDetector.process(inputImage)
            .addOnSuccessListener { rawFaces ->
                val validFaces = rawFaces.filter { f ->
                    val b = f.boundingBox
                    val fw = b.width().toFloat()
                    val fh = b.height().toFloat()
                    val aspect = if (fh > 0f) fw / fh else 0f
                    val hasEyes = f.leftEyeOpenProbability != null && f.rightEyeOpenProbability != null
                    aspect in 0.55f..1.65f && (fw / uprightW) >= 0.07f && hasEyes
                }

                if (validFaces.isNotEmpty()) {
                    latestHasHuman = true
                    evaluateHumanAutopilot(validFaces, uprightW.toFloat(), uprightH.toFloat(), metrics)
                    imageProxy.close()
                } else {
                    latestHasHuman = false
                    objectDetector.process(inputImage)
                        .addOnSuccessListener { objects ->
                            evaluateObjectOrSceneAutopilot(objects, uprightW.toFloat(), uprightH.toFloat(), metrics)
                        }
                        .addOnCompleteListener {
                            imageProxy.close()
                        }
                }
            }
            .addOnFailureListener { imageProxy.close() }
            .addOnCanceledListener { imageProxy.close() }
    }

    private fun computeSceneMetrics(imageProxy: ImageProxy): SceneMetrics {
        val plane = imageProxy.planes[0]
        val yBuf = plane.buffer
        val w = imageProxy.width
        val h = imageProxy.height
        val rowStride = plane.rowStride

        val rawBins = IntArray(24)
        var totalSum = 0L; var totalCount = 0
        var centerSum = 0L; var centerCount = 0
        var brightPx = 0

        val xMin = w / 4; val xMax = (3 * w) / 4
        val yMin = h / 4; val yMax = (3 * h) / 4

        var y = 0
        while (y < h) {
            val rowOff = y * rowStride
            var x = 0
            while (x < w) {
                val idx = rowOff + x
                if (idx < yBuf.limit()) {
                    val v = yBuf.get(idx).toInt() and 0xFF
                    totalSum += v; totalCount++
                    rawBins[(v * 24) / 256]++
                    if (v > 236) brightPx++
                    if (x in xMin..xMax && y in yMin..yMax) {
                        centerSum += v; centerCount++
                    }
                }
                x += 8
            }
            y += 8
        }

        val maxBin = rawBins.maxOrNull()?.coerceAtLeast(1) ?: 1
        val normBins = IntArray(24) { i -> ((rawBins[i] * 100) / maxBin).coerceIn(0, 100) }
        val avgLuma = if (totalCount > 0) (totalSum / totalCount).toInt() else 128
        val centerLuma = if (centerCount > 0) (centerSum / centerCount).toInt() else avgLuma
        val hiRatio = if (totalCount > 0) brightPx.toFloat() / totalCount else 0f
        return SceneMetrics(avgLuma, centerLuma, hiRatio, normBins)
    }

    private fun evaluateHumanAutopilot(
        faces: List<Face>,
        imgW: Float,
        imgH: Float,
        m: SceneMetrics
    ) {
        val isVideoMode = (currentMode == CamMode.VIDEO)
        val isFront = lensFacing == CameraSelector.LENS_FACING_FRONT
        val roll = currentRollDeg
        val pitchZ = currentPitchZ
        val isOnTripod = tripodSteadyTicks >= 18
        val isShaking = shakeIntensity > 1.35f
        val isSolo = faces.size == 1

        val normBoxes = faces.map { face ->
            val b = face.boundingBox
            val rawLeft = (b.left / imgW).coerceIn(0f, 1f)
            val rawRight = (b.right / imgW).coerceIn(0f, 1f)
            val top = (b.top / imgH).coerceIn(0f, 1f)
            val bottom = (b.bottom / imgH).coerceIn(0f, 1f)
            if (isFront) RectF(1f - rawRight, top, 1f - rawLeft, bottom)
            else RectF(rawLeft, top, rawRight, bottom)
        }

        val mainIdx = normBoxes.indices.maxByOrNull { normBoxes[it].width() * normBoxes[it].height() } ?: 0
        val mainBox = normBoxes[mainIdx]
        val mainFace = faces[mainIdx]

        // Distance-aware auto-mode: Close/Mid = Portrait; Full-Body/Far = Wide Full; 2+ = Group Wide
        val isClosePortrait = isSolo && (isFront || mainBox.width() >= 0.165f)
        val isIndoorLowLight = m.avgLuma < 110
        val isNight = m.avgLuma < 52
        val isBacklit = m.highlightRatio > 0.16f && m.centerLuma < 122
        val isHarshSun = m.highlightRatio > 0.22f && m.avgLuma > 170

        // Auto-switch to Ultra-Wide on supported phones for big groups
        autoSwitchLensIfSupported(wantUltraWide = faces.size >= 3)

        val planTag = when {
            isVideoMode && isRecording -> "SUPER STEADY REC"
            isVideoMode -> "CINEMA VIDEO"
            isNight -> "NIGHT FUSION"
            !isSolo -> if (usedUltraWideLens) "UW GROUP" else "GROUP WIDE"
            !isClosePortrait -> "WIDE FULL • SHARP"
            isFront -> "SELFIE ${currentAperture.label}"
            else -> "PORTRAIT ${currentAperture.label}"
        }

        autoAdjustEnvironmentExposure(m, isBacklit, isHarshSun, isNight)
        applyEnvironmentHardwareProfile(isNight, isOnTripod)
        autoFocusOnPoint(mainBox.centerX(), mainBox.centerY())

        var allEyesOpen = true
        for (f in faces) {
            val le = f.leftEyeOpenProbability ?: 1f
            val re = f.rightEyeOpenProbability ?: 1f
            if ((le < 0.36f && re < 0.36f) || le < 0.18f || re < 0.18f) {
                allEyesOpen = false
                break
            }
        }
        val smile = mainFace.smilingProbability ?: 0.5f

        val lightScore = when {
            isBacklit -> 17
            m.centerLuma in 68..195 && m.highlightRatio < 0.15f -> 20
            else -> 13
        }
        val horizonScore = when {
            abs(roll) <= 5.0f -> 15
            abs(roll) <= 10f -> 12
            else -> 4
        }
        val stabilityScore = if (isOnTripod) 10 else if (!isShaking) 9 else 2

        var framingScore = 30
        var coachingTip = when {
            isVideoMode -> "Super Steady tracking locked"
            !isSolo -> "✦ Group Wide Mode — sab sharp aayenge"
            !isClosePortrait -> "✦ Full-Body Wide Mode — Zero fake blur"
            isIndoorLowLight -> "✦ Deep Fusion Denoise Ready — hold steady"
            else -> "✦ Portrait Ready • ${currentStyle.label}"
        }
        var voiceMsg = ""

        if (mainBox.top < 0.03f) {
            framingScore -= 14
            coachingTip = "Sir cut raha hai, thoda peeche hato"
            voiceMsg = "Thoda peeche hato"
        } else if (mainBox.width() > 0.72f) {
            framingScore -= 14
            coachingTip = "Bahut paas ho, thoda peeche hato"
            voiceMsg = "Thoda peeche hato"
        } else if (mainBox.centerX() < 0.16f || mainBox.centerX() > 0.84f) {
            framingScore -= 12
            coachingTip = "Thoda center me aao"
            voiceMsg = "Center me aao"
        }

        var expressionScore = 25
        if (!allEyesOpen && !isVideoMode) {
            expressionScore -= 18
            coachingTip = "Aankhein kholo"
            voiceMsg = "Aankhein kholo"
        } else if (isShaking) {
            coachingTip = "Haath steady rakho"
            voiceMsg = "Haath steady rakho"
        } else if (isFront && !isOnTripod && pitchZ < -4.2f) {
            expressionScore -= 6
            coachingTip = "Phone eye-level par upar lao"
            voiceMsg = "Phone thoda upar lao"
        } else if (smile > 0.55f && framingScore >= 26) {
            coachingTip = if (isOnTripod) "✦ Tripod Locked • Clicking..." else "✦ Perfect! Clicking..."
        }

        val totalScore = (framingScore + expressionScore + lightScore + horizonScore + stabilityScore).coerceIn(0, 100)
        val faceTag = when {
            !allEyesOpen && !isVideoMode -> "BLINK"
            isShaking -> "SHAKE"
            !isClosePortrait && isSolo -> "WIDE $totalScore%"
            totalScore >= 82 -> "✦ LOCKED $totalScore%"
            else -> "$totalScore%"
        }

        if (voiceMsg.isNotEmpty() && totalScore < 78 && !isRecording) speakTip(voiceMsg)

        val triggerThreshold = if (isOnTripod) 80 else 84
        val cooldownMs = if (isOnTripod) 5500L else 4200L
        if (!isVideoMode && isAutoClickEnabled && !isCapturingPhoto && totalScore >= triggerThreshold && allEyesOpen && !isShaking) {
            stablePerfectFrames++
            val now = System.currentTimeMillis()
            if (stablePerfectFrames >= 3 && now - lastAutoClickTime > cooldownMs) {
                lastAutoClickTime = now
                stablePerfectFrames = 0
                speakTip("Perfect!")
                runOnUiThread { triggerCapture(isAuto = true) }
            }
        } else {
            stablePerfectFrames = 0
        }

        runOnUiThread {
            overlayView.updateOverlay(
                boxes = normBoxes,
                score = totalScore,
                roll = roll,
                aiActive = true,
                recording = isRecording,
                tag = faceTag,
                guide45 = isClosePortrait && !isVideoMode,
                objectTarget = false,
                histogramBins = m.histBins,
                clipWarning = m.highlightRatio > 0.12f,
                showHist = isHistogramEnabled
            )
            tvBadge.text = "✦ $planTag • $totalScore%"
            if (System.currentTimeMillis() > lastStatusHoldUntil) {
                tvCoach.text = coachingTip
                tvCoach.setTextColor(if (totalScore >= 82) Color.parseColor("#CCFF00") else Color.WHITE)
            }
        }
    }

    private fun evaluateObjectOrSceneAutopilot(
        objects: List<DetectedObject>,
        imgW: Float,
        imgH: Float,
        m: SceneMetrics
    ) {
        val isVideoMode = (currentMode == CamMode.VIDEO)
        val isFront = lensFacing == CameraSelector.LENS_FACING_FRONT
        val roll = currentRollDeg
        val isLandscapeHeld = abs(roll) > 55f
        val isOnTripod = tripodSteadyTicks >= 18
        val isShaking = shakeIntensity > 1.20f

        val isNight = m.avgLuma < 52
        val isBacklit = m.highlightRatio > 0.18f && m.centerLuma < 118
        val isHarshSun = m.highlightRatio > 0.24f && m.avgLuma > 175

        val normObjBoxes = objects.mapNotNull { obj ->
            val b = obj.boundingBox
            val rawLeft = (b.left / imgW).coerceIn(0f, 1f)
            val rawRight = (b.right / imgW).coerceIn(0f, 1f)
            val top = (b.top / imgH).coerceIn(0f, 1f)
            val bottom = (b.bottom / imgH).coerceIn(0f, 1f)
            val rect = if (isFront) RectF(1f - rawRight, top, 1f - rawLeft, bottom)
            else RectF(rawLeft, top, rawRight, bottom)
            val area = rect.width() * rect.height()
            if (area in 0.04f..0.86f) rect else null
        }

        val mainObj = normObjBoxes.maxByOrNull { it.width() * it.height() }
        val hasObject = mainObj != null
        val objArea = if (mainObj != null) mainObj.width() * mainObj.height() else 0f
        val isMacro = objArea >= 0.24f

        // Auto-switch to Ultra-Wide on supported phones for wide open landscapes!
        autoSwitchLensIfSupported(wantUltraWide = (!hasObject && (isLandscapeHeld || m.avgLuma > 110)))

        val planTag = when {
            isVideoMode && isRecording -> "SUPER STEADY REC"
            isVideoMode -> "CINEMA VIDEO"
            isNight -> "NIGHT FUSION"
            isMacro -> "MACRO DETAIL"
            hasObject -> "OBJECT 4:5"
            isLandscapeHeld -> if (usedUltraWideLens) "UW 16:9" else "WIDE 16:9"
            else -> if (usedUltraWideLens) "ULTRA-WIDE" else "WIDE SCENE"
        }

        autoAdjustEnvironmentExposure(m, isBacklit, isHarshSun, isNight)
        applyEnvironmentHardwareProfile(isNight, isOnTripod)

        if (mainObj != null) autoFocusOnPoint(mainObj.centerX(), mainObj.centerY())
        else autoFocusOnPoint(0.5f, 0.5f)

        val lightScore = if (m.centerLuma in 60..200) 35 else 24
        val horizonScore = if (abs(roll) <= 8f || isLandscapeHeld) 25 else 12
        val stabilityScore = if (isOnTripod) 25 else if (!isShaking) 20 else 5
        val framingScore = if (mainObj != null) {
            if (mainObj.centerX() in 0.18f..0.82f && mainObj.centerY() in 0.18f..0.82f) 15 else 9
        } else 15

        val totalScore = (lightScore + horizonScore + stabilityScore + framingScore).coerceIn(0, 100)
        val objSig = if (mainObj != null) {
            "OBJ_${(mainObj.centerX() * 5).toInt()}_${(mainObj.centerY() * 5).toInt()}_${(mainObj.width() * 5).toInt()}"
        } else {
            "SCN_${m.avgLuma / 20}_${(roll / 10).toInt()}"
        }

        val tip = when {
            isShaking -> "Haath steady rakho"
            hasObject && objSig == lastObjectAutoClickSig -> "✦ Captured ✓ Naya angle ya object lao"
            isMacro -> "✦ Macro Close-Up Locked — Ultra Crisp"
            hasObject -> "✦ Object Locked • Crisp Studio Framing"
            isLandscapeHeld -> "✦ Wide 16:9 Landscape Ready (PANO try karo extra wide ke liye)"
            else -> "✦ Wide Scene Ready — Zero Blur"
        }

        val allowAutoClick = !isVideoMode &&
            isAutoClickEnabled &&
            !isCapturingPhoto &&
            !isShaking &&
            totalScore >= 82 &&
            (hasObject || isOnTripod) &&
            objSig != lastObjectAutoClickSig

        if (allowAutoClick) {
            stablePerfectFrames++
            val now = System.currentTimeMillis()
            if (stablePerfectFrames >= 4 && now - lastAutoClickTime > 4500L) {
                lastAutoClickTime = now
                lastObjectAutoClickSig = objSig
                stablePerfectFrames = 0
                speakTip("Captured")
                runOnUiThread { triggerCapture(isAuto = true) }
            }
        } else if (isShaking) {
            stablePerfectFrames = 0
        }

        runOnUiThread {
            val drawBoxes = if (mainObj != null) listOf(mainObj) else emptyList()
            overlayView.updateOverlay(
                boxes = drawBoxes,
                score = totalScore,
                roll = roll,
                aiActive = true,
                recording = isRecording,
                tag = if (isMacro) "MACRO $totalScore%" else if (hasObject) "OBJECT $totalScore%" else "",
                guide45 = hasObject && !isVideoMode,
                objectTarget = true,
                histogramBins = m.histBins,
                clipWarning = m.highlightRatio > 0.12f,
                showHist = isHistogramEnabled
            )
            tvBadge.text = "✦ $planTag • $totalScore%"
            if (System.currentTimeMillis() > lastStatusHoldUntil) {
                tvCoach.text = tip
                tvCoach.setTextColor(if (hasObject) Color.parseColor("#38BDF8") else Color.parseColor("#CCFF00"))
            }
        }
    }

    // ==================== V8 AUTO-STITCH PANORAMA CAPTURE ====================

    private fun startPanoramaCapture() {
        val capture = imageCapture ?: return
        if (isPanoRunning || isCapturingPhoto) return
        isPanoRunning = true
        stopPanoRequested = false
        panoFiles.forEach { if (it.exists()) it.delete() }
        panoFiles.clear()
        updateUIState()
        speakTip("Phone dheere right ghumao")
        capturePanoStep(0, maxFrames = 5)
    }

    private fun capturePanoStep(step: Int, maxFrames: Int) {
        val capture = imageCapture
        if (capture == null || isFinishing || isDestroyed) {
            finishPanoramaStitch()
            return
        }

        showCoachStatus("✦ PANO ${step + 1}/$maxFrames — Dheere RIGHT → ghumao (Stop ke liye tap)", "#38BDF8", 4000L)
        updateUIState()

        val tempFile = File(cacheDir, "v8_pano_${System.currentTimeMillis()}_$step.jpg")
        val outOpts = ImageCapture.OutputFileOptions.Builder(tempFile).build()

        capture.takePicture(
            outOpts,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                    panoFiles.add(tempFile)
                    updateUIState()
                    if (step + 1 < maxFrames && !stopPanoRequested) {
                        mainHandler.postDelayed({ capturePanoStep(step + 1, maxFrames) }, 750L)
                    } else {
                        finishPanoramaStitch()
                    }
                }

                override fun onError(exc: ImageCaptureException) {
                    tempFile.delete()
                    finishPanoramaStitch()
                }
            }
        )
    }

    private fun finishPanoramaStitch() {
        val snapshot = panoFiles.toList()
        panoFiles.clear()
        isPanoRunning = false
        stopPanoRequested = false
        isCapturingPhoto = true
        updateUIState()

        if (snapshot.isEmpty()) {
            isCapturingPhoto = false
            updateUIState()
            return
        }

        showCoachStatus("✦ Stitching Wide Panorama (${snapshot.size} shots)...", "#38BDF8", 8000L)
        val fileName = "AICAM_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(System.currentTimeMillis())

        ioExecutor.execute {
            try {
                val res = photoEngine.stitchPanoramaAndSave(snapshot, fileName)
                updateGalleryThumbnail(res.uri)
                runOnUiThread {
                    showCoachStatus(res.summary, "#CCFF00", 4000L)
                    Toast.makeText(this, res.summary, Toast.LENGTH_SHORT).show()
                    speakTip("Panorama ready hai")
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Pano error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                snapshot.forEach { if (it.exists()) it.delete() }
                runOnUiThread {
                    isCapturingPhoto = false
                    updateUIState()
                }
            }
        }
    }

    // ==================== V8 DEEP FUSION & SMART HDR CAPTURE ENGINE ====================

    private fun triggerCapture(isAuto: Boolean) {
        val capture = imageCapture ?: return
        if (isCapturingPhoto || isPanoRunning) return
        isCapturingPhoto = true
        updateUIState()

        val rollSnapshot = currentRollDeg
        val isFrontSnapshot = (lensFacing == CameraSelector.LENS_FACING_FRONT)
        val isAutopilot = (currentMode == CamMode.AUTOPILOT)
        val styleSnapshot = currentStyle
        val apertureSnapshot = currentAperture
        val uwSnapshot = usedUltraWideLens
        val runStudioApi = isAutopilot && isAiStudioApiEnabled && getGeminiKey().isNotBlank()
        val isOnTripod = tripodSteadyTicks >= 18
        val isSteady = shakeIntensity < 0.55f

        // Automatic Strategy Selection for ZERO Indoor Noise & Flagship Clarity!
        val strategy = when {
            !isAutopilot -> CaptureStrategy.SINGLE_HQ
            !isFusionEnabled -> CaptureStrategy.SINGLE_HQ
            (isOnTripod || (!latestHasHuman && isSteady)) && latestHighlightRatio > 0.08f ->
                CaptureStrategy.SMART_HDR_FUSION
            latestAvgLuma < 118 && isSteady ->
                CaptureStrategy.DEEP_FUSION_DENOISE // Indoor & Night multi-frame ghost-rejected denoise!
            else -> CaptureStrategy.BURST_BEST
        }

        val evBrackets: List<Int> = when (strategy) {
            CaptureStrategy.SINGLE_HQ -> listOf(currentEvIndex)
            CaptureStrategy.SMART_HDR_FUSION -> {
                val r = camera?.cameraInfo?.exposureState?.exposureCompensationRange
                if (r != null && r.lower <= -2 && r.upper >= 2) {
                    listOf(
                        (currentEvIndex - 2).coerceIn(r.lower, r.upper),
                        currentEvIndex.coerceIn(r.lower, r.upper),
                        (currentEvIndex + 2).coerceIn(r.lower, r.upper)
                    )
                } else {
                    listOf(currentEvIndex, currentEvIndex, currentEvIndex)
                }
            }
            CaptureStrategy.DEEP_FUSION_DENOISE -> {
                // 3 frames in dark night, 2 fast HQ frames in normal indoor rooms
                if (latestAvgLuma < 58) listOf(currentEvIndex, currentEvIndex, currentEvIndex)
                else listOf(currentEvIndex, currentEvIndex)
            }
            CaptureStrategy.BURST_BEST -> listOf(currentEvIndex, currentEvIndex)
        }

        val prefix = if (isAuto) "AICAM_AUTO_" else "AICAM_"
        val fileName = prefix + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(System.currentTimeMillis())

        val capturedFiles = mutableListOf<File>()
        captureSequenceStep(
            step = 0,
            evBrackets = evBrackets,
            strategy = strategy,
            capturedFiles = capturedFiles,
            fileName = fileName,
            rollSnapshot = rollSnapshot,
            isFront = isFrontSnapshot,
            isAutopilot = isAutopilot,
            style = styleSnapshot,
            aperture = apertureSnapshot,
            uwSnapshot = uwSnapshot,
            runStudioApi = runStudioApi,
            restoreEv = currentEvIndex
        )
    }

    private fun captureSequenceStep(
        step: Int,
        evBrackets: List<Int>,
        strategy: CaptureStrategy,
        capturedFiles: MutableList<File>,
        fileName: String,
        rollSnapshot: Float,
        isFront: Boolean,
        isAutopilot: Boolean,
        style: PhotoStyle,
        aperture: ApertureSetting,
        uwSnapshot: Boolean,
        runStudioApi: Boolean,
        restoreEv: Int
    ) {
        val capture = imageCapture
        if (capture == null || isFinishing || isDestroyed) {
            capturedFiles.forEach { it.delete() }
            isCapturingPhoto = false
            updateUIState()
            return
        }

        val total = evBrackets.size
        val stepLabel = when (strategy) {
            CaptureStrategy.SMART_HDR_FUSION -> "✦ Smart HDR 5 (${step + 1}/$total) • Hold still"
            CaptureStrategy.DEEP_FUSION_DENOISE -> "✦ Deep Fusion Denoise (${step + 1}/$total) • Hold still"
            CaptureStrategy.BURST_BEST -> if (total > 1) "✦ HQ Sharp Burst (${step + 1}/$total)" else "✦ Capturing HQ..."
            CaptureStrategy.SINGLE_HQ -> "✦ Capturing HQ..."
        }
        showCoachStatus(stepLabel, "#CCFF00", 2500L)

        val isBracketed = (strategy == CaptureStrategy.SMART_HDR_FUSION && total > 1)
        val delayMs = if (isBracketed) {
            camera?.cameraControl?.setExposureCompensationIndex(evBrackets[step])
            160L
        } else {
            0L
        }

        mainHandler.postDelayed({
            val activeCapture = imageCapture ?: return@postDelayed
            val tempFile = File(cacheDir, "v8_shot_${System.currentTimeMillis()}_$step.jpg")
            val outOpts = ImageCapture.OutputFileOptions.Builder(tempFile).build()

            activeCapture.takePicture(
                outOpts,
                ContextCompat.getMainExecutor(this),
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(output: ImageCapture.OutputFileResults) {
                        capturedFiles.add(tempFile)
                        if (step + 1 < total) {
                            captureSequenceStep(
                                step + 1, evBrackets, strategy, capturedFiles, fileName,
                                rollSnapshot, isFront, isAutopilot, style, aperture, uwSnapshot, runStudioApi, restoreEv
                            )
                        } else {
                            if (isBracketed) camera?.cameraControl?.setExposureCompensationIndex(restoreEv)
                            finishFlagshipPipeline(
                                capturedFiles, strategy, fileName, rollSnapshot, isFront,
                                isAutopilot, style, aperture, uwSnapshot, runStudioApi
                            )
                        }
                    }

                    override fun onError(exc: ImageCaptureException) {
                        tempFile.delete()
                        if (isBracketed) camera?.cameraControl?.setExposureCompensationIndex(restoreEv)
                        if (capturedFiles.isNotEmpty()) {
                            finishFlagshipPipeline(
                                capturedFiles, CaptureStrategy.SINGLE_HQ, fileName, rollSnapshot, isFront,
                                isAutopilot, style, aperture, uwSnapshot, runStudioApi
                            )
                        } else {
                            isCapturingPhoto = false
                            updateUIState()
                            Toast.makeText(this@MainActivity, "Capture failed: ${exc.message}", Toast.LENGTH_LONG).show()
                        }
                    }
                }
            )
        }, delayMs)
    }

    private fun finishFlagshipPipeline(
        files: List<File>,
        strategy: CaptureStrategy,
        fileName: String,
        rollSnapshot: Float,
        isFront: Boolean,
        isAutopilot: Boolean,
        style: PhotoStyle,
        aperture: ApertureSetting,
        uwSnapshot: Boolean,
        runStudioApi: Boolean
    ) {
        showCoachStatus("✦ Cleaning Noise + Flagship Clarity...", "#CCFF00", 6000L)

        ioExecutor.execute {
            try {
                if (runStudioApi && files.isNotEmpty()) {
                    val midFile = files[files.size / 2]
                    if (midFile.exists()) {
                        val apiCopy = File(cacheDir, "ai_queue_${System.currentTimeMillis()}.jpg")
                        midFile.copyTo(apiCopy, overwrite = true)
                        enqueueAiStudioJob(apiCopy, fileName)
                    }
                }

                if (isAutopilot) {
                    val result = photoEngine.processFlagshipAndSave(
                        files = files,
                        strategy = strategy,
                        fileName = fileName,
                        rollDeg = rollSnapshot,
                        isFrontCamera = isFront,
                        style = style,
                        aperture = aperture,
                        usedUltraWideLens = uwSnapshot
                    )
                    updateGalleryThumbnail(result.uri)
                    runOnUiThread {
                        showCoachStatus(result.summary, "#CCFF00", 3500L)
                        Toast.makeText(this, result.summary, Toast.LENGTH_SHORT).show()
                    }
                } else {
                    val uri = photoEngine.saveManualPhoto(files.first(), "${fileName}_PRO")
                    updateGalleryThumbnail(uri)
                    runOnUiThread {
                        showCoachStatus("Pro Manual Photo Saved", "#FFFFFF", 2000L)
                        Toast.makeText(this, "Pro Manual Photo Saved", Toast.LENGTH_SHORT).show()
                    }
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Save error: ${e.message}", Toast.LENGTH_LONG).show()
                }
            } finally {
                files.forEach { if (it.exists()) it.delete() }
                runOnUiThread {
                    isCapturingPhoto = false
                    updateUIState()
                }
            }
        }
    }

    private fun enqueueAiStudioJob(queuedFile: File, fileName: String) {
        val apiKey = getGeminiKey()
        val modelId = getStudioModelId()
        pendingApiJobs++
        runOnUiThread { updateUIState() }

        apiExecutor.execute {
            try {
                val result = photoEngine.enhanceWithAiStudioApi(queuedFile, fileName, apiKey, modelId)
                if (result.success) {
                    updateGalleryThumbnail(result.uri)
                    runOnUiThread {
                        showCoachStatus(result.message, "#CCFF00", 4000L)
                        Toast.makeText(this, result.message, Toast.LENGTH_LONG).show()
                        speakTip("AI Studio photo ready hai")
                    }
                } else {
                    runOnUiThread {
                        showCoachStatus("API: ${result.message}", "#FF4D6D", 4500L)
                        Toast.makeText(this, "API failed: ${result.message}", Toast.LENGTH_LONG).show()
                    }
                }
            } finally {
                queuedFile.delete()
                pendingApiJobs = (pendingApiJobs - 1).coerceAtLeast(0)
                runOnUiThread { updateUIState() }
            }
        }
    }

    private fun showCoachStatus(text: String, hexColor: String, holdMs: Long) {
        lastStatusHoldUntil = System.currentTimeMillis() + holdMs
        tvCoach.visibility = View.VISIBLE
        tvCoach.text = text
        tvCoach.setTextColor(Color.parseColor(hexColor))
    }

    // ==================== AUTONOMOUS & PRO HARDWARE CONTROLS ====================

    private fun autoFocusOnPoint(normX: Float, normY: Float) {
        val now = System.currentTimeMillis()
        if (now - lastAutoFocusTime < 1400L) return
        lastAutoFocusTime = now
        runOnUiThread {
            val cam = camera ?: return@runOnUiThread
            val w = previewView.width.toFloat()
            val h = previewView.height.toFloat()
            if (w <= 0f || h <= 0f) return@runOnUiThread
            val point = previewView.meteringPointFactory.createPoint(normX * w, normY * h)
            val action = FocusMeteringAction.Builder(
                point,
                FocusMeteringAction.FLAG_AF or FocusMeteringAction.FLAG_AE
            ).setAutoCancelDuration(3, TimeUnit.SECONDS).build()
            cam.cameraControl.startFocusAndMetering(action)
        }
    }

    private fun autoAdjustEnvironmentExposure(
        m: SceneMetrics,
        isBacklit: Boolean,
        isHarshSun: Boolean,
        isNight: Boolean
    ) {
        val now = System.currentTimeMillis()
        if (now - lastEvAdjustTime < 1000L) return
        val cam = camera ?: return
        val evRange = cam.cameraInfo.exposureState.exposureCompensationRange
        if (evRange.lower == 0 && evRange.upper == 0) return

        val desiredDelta = when {
            m.highlightRatio > 0.14f && currentEvIndex > -2 -> -1
            isHarshSun && currentEvIndex > -2 -> -1
            isBacklit && m.highlightRatio < 0.25f && currentEvIndex < 1 -> 1
            isNight && currentEvIndex < 2 -> 1
            m.centerLuma < 58 && m.highlightRatio < 0.08f -> 1
            m.centerLuma > 190 -> -1
            m.centerLuma in 98..155 && m.highlightRatio < 0.10f && !isNight && currentEvIndex != 0 ->
                if (currentEvIndex > 0) -1 else 1
            else -> 0
        }
        if (desiredDelta == 0) return

        val nextEv = (currentEvIndex + desiredDelta).coerceIn(
            evRange.lower.coerceAtLeast(-4),
            evRange.upper.coerceAtMost(4)
        )
        if (nextEv != currentEvIndex) {
            currentEvIndex = nextEv
            lastEvAdjustTime = now
            cam.cameraControl.setExposureCompensationIndex(currentEvIndex)
        }
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyEnvironmentHardwareProfile(isNight: Boolean, isOnTripod: Boolean) {
        val now = System.currentTimeMillis()
        val profileKey = "${isNight}_${isOnTripod}"
        if (profileKey == lastAppliedEnvTag && now - lastHardwareProfileTime < 4500L) return
        lastAppliedEnvTag = profileKey
        lastHardwareProfileTime = now

        val cam = camera ?: return
        val c2Control = Camera2CameraControl.from(cam.cameraControl)
        val builder = CaptureRequestOptions.Builder()

        if (supportsHqNoiseReduction) {
            builder.setCaptureRequestOption(
                CaptureRequest.NOISE_REDUCTION_MODE,
                CameraMetadata.NOISE_REDUCTION_MODE_HIGH_QUALITY
            )
        }
        if (supportsHqEdge) {
            builder.setCaptureRequestOption(
                CaptureRequest.EDGE_MODE,
                CameraMetadata.EDGE_MODE_HIGH_QUALITY
            )
        }
        if (supportsHqAberration) {
            builder.setCaptureRequestOption(
                CaptureRequest.COLOR_CORRECTION_ABERRATION_MODE,
                CameraMetadata.COLOR_CORRECTION_ABERRATION_MODE_HIGH_QUALITY
            )
        }
        if (hasOis) {
            builder.setCaptureRequestOption(
                CaptureRequest.LENS_OPTICAL_STABILIZATION_MODE,
                CameraMetadata.LENS_OPTICAL_STABILIZATION_MODE_ON
            )
        } else if (hasEis && !isOnTripod) {
            builder.setCaptureRequestOption(
                CaptureRequest.CONTROL_VIDEO_STABILIZATION_MODE,
                CameraMetadata.CONTROL_VIDEO_STABILIZATION_MODE_ON
            )
        }
        c2Control.setCaptureRequestOptions(builder.build())
    }

    @OptIn(ExperimentalCamera2Interop::class)
    private fun applyManualOrAutoControl() {
        val cam = camera ?: return
        val c2Control = Camera2CameraControl.from(cam.cameraControl)

        if (currentMode != CamMode.MANUAL) {
            c2Control.setCaptureRequestOptions(CaptureRequestOptions.Builder().build())
            tvIso.text = "ISO AUTO"
            tvShutter.text = "SHUTTER AUTO"
            tvFocus.text = "FOCUS: AUTO"
            lastAppliedEnvTag = ""
            return
        }

        val iRange = isoRange ?: return
        if (activeShutterSteps.isEmpty()) return

        val maxUsableIso = iRange.upper.coerceAtMost(6400)
        val selectedIso = (iRange.lower.toLong() +
            ((maxUsableIso - iRange.lower).toLong() * seekIso.progress / 100L)).toInt()

        val shutterPair = activeShutterSteps[seekShutter.progress.coerceIn(0, activeShutterSteps.lastIndex)]
        tvIso.text = "ISO $selectedIso"
        tvShutter.text = "SHUTTER ${shutterPair.first}"

        val builder = CaptureRequestOptions.Builder()
            .setCaptureRequestOption(CaptureRequest.CONTROL_AE_MODE, CameraMetadata.CONTROL_AE_MODE_OFF)
            .setCaptureRequestOption(CaptureRequest.SENSOR_SENSITIVITY, selectedIso)
            .setCaptureRequestOption(CaptureRequest.SENSOR_EXPOSURE_TIME, shutterPair.second)
            .setCaptureRequestOption(CaptureRequest.CONTROL_AWB_MODE, currentWb.mode)

        if (minFocusDistance > 0f && seekFocus.progress > 0) {
            val diopters = (seekFocus.progress / 100f) * minFocusDistance
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_OFF)
            builder.setCaptureRequestOption(CaptureRequest.LENS_FOCUS_DISTANCE, diopters)
            tvFocus.text = if (seekFocus.progress > 75) "FOCUS: MACRO" else if (seekFocus.progress < 15) "FOCUS: ∞" else "FOCUS: ${seekFocus.progress}%"
        } else {
            builder.setCaptureRequestOption(CaptureRequest.CONTROL_AF_MODE, CameraMetadata.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            tvFocus.text = "FOCUS: AUTO"
        }

        tvBadge.text = "✦ PRO • ISO $selectedIso • ${shutterPair.first}"
        c2Control.setCaptureRequestOptions(builder.build())
    }

    // ==================== VIDEO RECORDING ====================

    @SuppressLint("MissingPermission")
    private fun startVideoRecording() {
        val vc = videoCapture ?: return
        val name = "AICAM_VID_" + SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
            .format(System.currentTimeMillis())

        val contentValues = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "video/mp4")
            if (Build.VERSION.SDK_INT > Build.VERSION_CODES.P) {
                put(MediaStore.Video.Media.RELATIVE_PATH, "Movies/AICam-Pro")
            }
        }
        val mediaStoreOutput = MediaStoreOutputOptions.Builder(
            contentResolver,
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        ).setContentValues(contentValues).build()

        var pending = vc.output.prepareRecording(this, mediaStoreOutput)
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            == PackageManager.PERMISSION_GRANTED
        ) {
            pending = pending.withAudioEnabled()
        }

        activeRecording = pending.start(ContextCompat.getMainExecutor(this)) { event ->
            when (event) {
                is VideoRecordEvent.Start -> {
                    isRecording = true
                    tvRecTimer.visibility = View.VISIBLE
                    tvRecTimer.text = "● REC 00:00"
                    updateUIState()
                }
                is VideoRecordEvent.Status -> {
                    val secs = TimeUnit.NANOSECONDS.toSeconds(event.recordingStats.recordedDurationNanos)
                    tvRecTimer.text = String.format(Locale.US, "● REC %02d:%02d", secs / 60, secs % 60)
                }
                is VideoRecordEvent.Finalize -> {
                    isRecording = false
                    activeRecording = null
                    tvRecTimer.visibility = View.GONE
                    updateUIState()
                    if (!event.hasError()) {
                        Toast.makeText(this, "Video Saved in Movies/AICam-Pro", Toast.LENGTH_SHORT).show()
                    } else {
                        Toast.makeText(this, "Video error: ${event.error}", Toast.LENGTH_LONG).show()
                    }
                }
            }
        }
    }

    private fun stopVideoRecording() {
        activeRecording?.stop()
        activeRecording = null
    }

    // ==================== API SETTINGS & LIVE DIRECTOR ====================

    private fun getGeminiKey(): String {
        return getSharedPreferences("aicam_prefs", Context.MODE_PRIVATE)
            .getString("gemini_api_key", "") ?: ""
    }

    private fun getStudioModelId(): String {
        return getSharedPreferences("aicam_prefs", Context.MODE_PRIVATE)
            .getString("studio_model_id", AiPhotoEngine.DEFAULT_STUDIO_MODEL)
            ?.ifBlank { AiPhotoEngine.DEFAULT_STUDIO_MODEL }
            ?: AiPhotoEngine.DEFAULT_STUDIO_MODEL
    }

    private fun showApiSettingsDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val lblKey = TextView(this).apply { text = "Gemini API Key (aistudio.google.com)"; textSize = 12f }
        val etKey = EditText(this).apply { hint = "AIzaSy..."; setText(getGeminiKey()) }
        val lblModel = TextView(this).apply { text = "Image Studio Model ID"; textSize = 12f; setPadding(0, dp(12), 0, 0) }
        val etModel = EditText(this).apply { hint = AiPhotoEngine.DEFAULT_STUDIO_MODEL; setText(getStudioModelId()) }
        box.addView(lblKey); box.addView(etKey); box.addView(lblModel); box.addView(etModel)

        AlertDialog.Builder(this)
            .setTitle("✦ Optional API Setup")
            .setMessage("Bina API ke bhi poora Flagship V8 100% offline chalega. Key save karke ✦ TIP ya background ✦ API chala sakte ho.")
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val newKey = etKey.text.toString().trim()
                val newModel = etModel.text.toString().trim().ifBlank { AiPhotoEngine.DEFAULT_STUDIO_MODEL }
                getSharedPreferences("aicam_prefs", Context.MODE_PRIVATE)
                    .edit()
                    .putString("gemini_api_key", newKey)
                    .putString("studio_model_id", newModel)
                    .apply()
                isAiStudioApiEnabled = newKey.isNotBlank()
                updateUIState()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun askGeminiCreativeDirector(apiKey: String) {
        val frame = previewView.bitmap ?: return
        showCoachStatus("✦ Director analyzing scene...", "#38BDF8", 8000L)

        apiExecutor.execute {
            try {
                val targetW = 480
                val targetH = (frame.height * (targetW.toFloat() / frame.width)).toInt().coerceAtLeast(1)
                val small = Bitmap.createScaledBitmap(frame, targetW, targetH, true)
                val baos = ByteArrayOutputStream()
                small.compress(Bitmap.CompressFormat.JPEG, 78, baos)
                small.recycle()
                val base64Img = Base64.encodeToString(baos.toByteArray(), Base64.NO_WRAP)

                val prompt = "You are a world-class photographer coaching a user live. " +
                    "Look at this camera frame and give ONE specific, practical tip in Hinglish " +
                    "(max 16 words) about lighting, angle, pose, or framing."

                val body = JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "parts",
                            JSONArray()
                                .put(JSONObject().put("text", prompt))
                                .put(
                                    JSONObject().put(
                                        "inlineData",
                                        JSONObject().put("mimeType", "image/jpeg").put("data", base64Img)
                                    )
                                )
                        )
                    )
                )

                val url = URL("https://generativelanguage.googleapis.com/v1beta/models/gemini-2.5-flash:generateContent?key=$apiKey")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "POST"
                    connectTimeout = 10000
                    readTimeout = 15000
                    doOutput = true
                    setRequestProperty("Content-Type", "application/json")
                }
                conn.outputStream.use { it.write(body.toString().toByteArray(Charsets.UTF_8)) }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val respText = stream?.bufferedReader()?.use { it.readText() } ?: ""
                conn.disconnect()
                if (code !in 200..299) throw IllegalStateException("API $code")

                val tip = JSONObject(respText)
                    .getJSONArray("candidates").getJSONObject(0)
                    .getJSONObject("content").getJSONArray("parts")
                    .getJSONObject(0).getString("text").trim()

                runOnUiThread {
                    showCoachStatus("✦ $tip", "#38BDF8", 7000L)
                    speakTip(tip)
                }
            } catch (e: Exception) {
                lastStatusHoldUntil = 0L
                runOnUiThread {
                    Toast.makeText(this, "Live Tip error: ${e.message}", Toast.LENGTH_SHORT).show()
                }
            }
        }
    }

    private fun speakTip(message: String) {
        if (!isVoiceEnabled || !ttsReady) return
        val now = System.currentTimeMillis()
        val cooldown = if (message == lastVoiceTip) 5000L else 2800L
        if (now - lastVoiceTime < cooldown) return
        lastVoiceTime = now
        lastVoiceTip = message
        tts?.speak(message, TextToSpeech.QUEUE_FLUSH, null, "ai_tip")
    }

    private fun scanAllCameraHardware(): String {
        val manager = getSystemService(Context.CAMERA_SERVICE) as CameraManager
        val sb = StringBuilder()
        sb.append("Device: ${Build.MANUFACTURER} ${Build.MODEL}\n")
        sb.append("Android: ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})\n\n")

        for (id in manager.cameraIdList) {
            val chars = manager.getCameraCharacteristics(id)
            val facing = when (chars.get(CameraCharacteristics.LENS_FACING)) {
                CameraMetadata.LENS_FACING_BACK -> "Rear"
                CameraMetadata.LENS_FACING_FRONT -> "Front"
                else -> "External"
            }
            val level = hardwareLevelName(chars.get(CameraCharacteristics.INFO_SUPPORTED_HARDWARE_LEVEL))
            val iso = chars.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            val exp = chars.get(CameraCharacteristics.SENSOR_INFO_EXPOSURE_TIME_RANGE)
            val focals = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_FOCAL_LENGTHS)?.joinToString { "${it}mm" } ?: "?"
            val apertures = chars.get(CameraCharacteristics.LENS_INFO_AVAILABLE_APERTURES)?.joinToString { "f/$it" } ?: "?"
            val caps = chars.get(CameraCharacteristics.REQUEST_AVAILABLE_CAPABILITIES)
            val hasRaw = caps?.contains(CameraMetadata.REQUEST_AVAILABLE_CAPABILITIES_RAW) == true

            sb.append("Camera #$id ($facing)\n")
            sb.append("  Level: $level | RAW: ${if (hasRaw) "YES" else "NO"}\n")
            sb.append("  Lens: $focals ($apertures)\n")
            sb.append("  ISO: ${iso?.lower ?: "N/A"} - ${iso?.upper ?: "N/A"}\n")
            if (exp != null) {
                val minSec = 1_000_000_000L / exp.lower.coerceAtLeast(1L)
                val maxSec = exp.upper / 1_000_000_000.0
                sb.append(String.format(Locale.US, "  Shutter: 1/%ds to %.1fs\n\n", minSec, maxSec))
            } else {
                sb.append("  Shutter: Auto Only\n\n")
            }
        }
        return sb.toString()
    }

    private fun hardwareLevelName(level: Int?): String = when (level) {
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_3 -> "LEVEL_3 (Pro+RAW)"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_FULL -> "FULL (Manual OK)"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LIMITED -> "LIMITED"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_LEGACY -> "LEGACY"
        CameraMetadata.INFO_SUPPORTED_HARDWARE_LEVEL_EXTERNAL -> "EXTERNAL"
        else -> "UNKNOWN"
    }
}
