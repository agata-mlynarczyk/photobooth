package com.example.photobooth

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.media.AudioManager
import android.media.MediaActionSound
import android.media.ToneGenerator
import android.os.Bundle
import android.os.Environment
import android.view.KeyEvent
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.photobooth.databinding.ActivityMainBinding
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class MainActivity : AppCompatActivity() {
    private lateinit var binding: ActivityMainBinding
    private lateinit var frameSpec: FrameSpec
    private lateinit var printerConfig: PrinterConfig

    private val shutterSound = MediaActionSound()
    private var toneGenerator: ToneGenerator? = null

    private var imageCapture: ImageCapture? = null
    private var finalBitmap: Bitmap? = null
    private var sessionJob: Job? = null
    private var cameraProvider: ProcessCameraProvider? = null
    private var currentLensFacing = CameraSelector.LENS_FACING_FRONT
    private var canSwitchCamera = false
    private var printCopyCount = 1

    private val permissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                startCamera()
            } else {
                showBootingUi()
                showStatus(getString(R.string.camera_permission_denied))
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        frameSpec = FrameSpec.load(this)
        printerConfig = PrinterConfig.load(this)

        binding.startButton.setOnClickListener { startSession() }
        binding.restartButton.setOnClickListener { resetToPreview() }
        binding.printButton.setOnClickListener { retryPrint() }
        binding.cameraToggleButton.setOnClickListener { toggleCamera() }
        binding.copyMinusButton.setOnClickListener { adjustPrintCopies(-1) }
        binding.copyPlusButton.setOnClickListener { adjustPrintCopies(1) }

        shutterSound.load(MediaActionSound.SHUTTER_CLICK)
        toneGenerator = ToneGenerator(AudioManager.STREAM_ALARM, 100)

        showBootingUi()
        ensureCameraPermission()
    }

    override fun onDestroy() {
        sessionJob?.cancel()
        finalBitmap?.recycle()
        toneGenerator?.release()
        shutterSound.release()
        super.onDestroy()
    }

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode == KeyEvent.KEYCODE_VOLUME_UP) {
            if (shouldStartFromHardwareTrigger()) {
                startSession()
            }
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    private fun ensureCameraPermission() {
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (granted) {
            startCamera()
        } else {
            permissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }

    private fun startCamera() {
        val cameraProviderFuture = ProcessCameraProvider.getInstance(this)
        cameraProviderFuture.addListener(
            {
                try {
                    cameraProvider = cameraProviderFuture.get()
                    bindCamera(currentLensFacing)
                } catch (_: Exception) {
                    imageCapture = null
                    cameraProvider = null
                    showBootingUi()
                    showStatus(getString(R.string.camera_unavailable))
                }
            },
            ContextCompat.getMainExecutor(this),
        )
    }

    private fun startSession() {
        if (imageCapture == null) {
            showStatus(getString(R.string.camera_not_ready))
            return
        }

        sessionJob?.cancel()
        sessionJob = lifecycleScope.launch {
            showCaptureUi()
            discardFinalBitmap()
            val sessionId = createSessionId()
            val sessionDir = ensureStorageDirectory()

            val captures = mutableListOf<File>()
            try {
                repeat(frameSpec.slots.size) { index ->
                    updateShotCounter(index + 1, frameSpec.slots.size)
                    runCountdown(seconds = 5)
                    captures += capturePhoto(index + 1, sessionDir, sessionId)
                }

                val strip = withContext(Dispatchers.Default) {
                    PhotostripComposer.compose(this@MainActivity, frameSpec, captures)
                }
                val finalStripFile = withContext(Dispatchers.IO) {
                    saveBitmap(strip, sessionDir, sessionId)
                }
                val exportCount = withContext(Dispatchers.IO) {
                    runCatching {
                        SessionExport.exportImages(
                            context = this@MainActivity,
                            imageFiles = captures + finalStripFile,
                        )
                    }.getOrDefault(0)
                }
                finalBitmap = strip
                showPrintingPreview(strip)
                if (exportCount == captures.size + 1) {
                    showStatus(getString(R.string.saved_message))
                }
                try {
                    submitDirectPrint(strip, printCopyCount)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: Exception) {
                    showReviewUi(strip, printRetryVisible = true)
                    showStatus(getString(R.string.print_failed_message, printerConfig.host))
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                showStatus(getString(R.string.capture_failed))
                discardFinalBitmap()
                showIdleUi()
            }
        }
    }

    private suspend fun runCountdown(seconds: Int) {
        binding.countdownText.visibility = View.VISIBLE
        for (remaining in seconds downTo 1) {
            binding.countdownText.text = remaining.toString()
            playCountdownCue()
            showStatus(getString(R.string.pose_now_message))
            delay(1_000)
        }
        binding.countdownText.text = getString(R.string.smile)
        delay(350)
        binding.countdownText.text = ""
        binding.countdownText.visibility = View.GONE
    }

    private suspend fun capturePhoto(number: Int, sessionDir: File, sessionId: String): File = suspendCancellableCoroutine { continuation ->
        val capture = imageCapture ?: run {
            continuation.resumeWithException(IllegalStateException("Camera not ready"))
            return@suspendCancellableCoroutine
        }

        capture.targetRotation = binding.previewView.display.rotation

        val file = File(sessionDir, "${sessionId}_shot_$number.jpg")
        val options = ImageCapture.OutputFileOptions.Builder(file).build()

        capture.takePicture(
            options,
            ContextCompat.getMainExecutor(this),
            object : ImageCapture.OnImageSavedCallback {
                override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                    playShutterCue()
                    continuation.resume(file)
                }

                override fun onError(exception: ImageCaptureException) {
                    continuation.resumeWithException(exception)
                }
            },
        )
    }

    private suspend fun submitDirectPrint(bitmap: Bitmap, copies: Int) {
        showStatus(getString(R.string.printing_message, printerConfig.host))
        val resolvedPrinter = PrinterDiscovery.resolve(this, printerConfig)
        withContext(Dispatchers.IO) {
            DirectPrintClient.submit(bitmap, resolvedPrinter, copies = copies)
        }
        showStatus(getString(R.string.print_sent_message))
        delay(2_500)
        resetToPreview()
    }

    private fun retryPrint() {
        val bitmap = finalBitmap ?: return
        sessionJob?.cancel()
        sessionJob = lifecycleScope.launch {
            try {
                showPrintingPreview(bitmap)
                submitDirectPrint(bitmap, printCopyCount)
            } catch (exception: CancellationException) {
                throw exception
            } catch (_: Exception) {
                showReviewUi(bitmap, printRetryVisible = true)
                showStatus(getString(R.string.print_failed_message, printerConfig.host))
            }
        }
    }

    private fun saveBitmap(bitmap: Bitmap, sessionDir: File, sessionId: String): File {
        val file = File(sessionDir, "${sessionId}_strip.jpg")
        FileOutputStream(file).use { stream ->
            bitmap.compress(Bitmap.CompressFormat.JPEG, 96, stream)
        }
        return file
    }

    private fun showIdleUi() {
        binding.previewView.alpha = 1f
        binding.previewOverlayImage.setImageDrawable(null)
        binding.startButton.isEnabled = imageCapture != null
        binding.startButton.text = getString(R.string.start_session)
        binding.startButton.visibility = View.VISIBLE
        binding.restartButton.visibility = View.GONE
        binding.printButton.visibility = View.GONE
        binding.copySelector.visibility = View.VISIBLE
        binding.cameraToggleButton.visibility = if (canSwitchCamera) View.VISIBLE else View.GONE
        binding.countdownText.text = ""
        binding.countdownText.visibility = View.GONE
        updateCopyCount()
        updateShotCounter(0, frameSpec.slots.size)
    }

    private fun showBootingUi() {
        binding.previewView.alpha = 1f
        binding.previewOverlayImage.setImageDrawable(null)
        binding.startButton.isEnabled = false
        binding.startButton.text = getString(R.string.start_session)
        binding.startButton.visibility = View.VISIBLE
        binding.restartButton.visibility = View.GONE
        binding.printButton.visibility = View.GONE
        binding.copySelector.visibility = View.VISIBLE
        binding.cameraToggleButton.visibility = View.GONE
        binding.countdownText.text = ""
        binding.countdownText.visibility = View.GONE
        binding.shotText.text = getString(R.string.camera_starting)
        updateCopyCount()
    }

    private fun showCaptureUi() {
        binding.startButton.isEnabled = false
        binding.startButton.text = getString(R.string.session_running)
        binding.startButton.visibility = View.GONE
        binding.restartButton.visibility = View.GONE
        binding.printButton.visibility = View.GONE
        binding.copySelector.visibility = View.GONE
        binding.cameraToggleButton.visibility = View.GONE
        binding.previewOverlayImage.setImageDrawable(null)
        binding.previewView.alpha = 1f
        binding.countdownText.visibility = View.GONE
    }

    private fun showPrintingPreview(bitmap: Bitmap) {
        binding.previewOverlayImage.setImageBitmap(bitmap)
        binding.previewView.alpha = 0.12f
        binding.startButton.visibility = View.GONE
        binding.restartButton.visibility = View.GONE
        binding.printButton.visibility = View.GONE
        binding.cameraToggleButton.visibility = View.GONE
        binding.countdownText.text = ""
        binding.countdownText.visibility = View.GONE
        binding.shotText.text = getString(R.string.printing_state)
    }

    private fun showReviewUi(bitmap: Bitmap, printRetryVisible: Boolean) {
        showPrintingPreview(bitmap)
        binding.restartButton.visibility = View.VISIBLE
        binding.printButton.visibility = if (printRetryVisible) View.VISIBLE else View.GONE
        binding.copySelector.visibility = View.VISIBLE
        binding.shotText.text = getString(R.string.review_actions)
        updateCopyCount()
    }

    private fun resetToPreview() {
        discardFinalBitmap()
        resetPrintCopies()
        showIdleUi()
        showStatus(getString(R.string.ready_message))
    }

    private fun updateShotCounter(current: Int, total: Int) {
        binding.shotText.text = if (current == 0) {
            getString(R.string.shot_counter_idle, total)
        } else {
            getString(R.string.shot_counter_active, current, total)
        }
    }

    private fun showStatus(message: String) {
        binding.statusText.text = message
    }

    private fun discardFinalBitmap() {
        binding.previewOverlayImage.setImageDrawable(null)
        finalBitmap?.recycle()
        finalBitmap = null
    }

    private fun createSessionId(): String {
        return SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
    }

    private fun ensureStorageDirectory(): File {
        val baseDirectory = getExternalFilesDir(Environment.DIRECTORY_PICTURES) ?: filesDir
        return File(baseDirectory, "photobooth").apply { mkdirs() }
    }

    private fun shouldStartFromHardwareTrigger(): Boolean {
        return imageCapture != null &&
            finalBitmap == null &&
            sessionJob?.isActive != true &&
            binding.startButton.visibility == View.VISIBLE &&
            binding.startButton.isEnabled
    }

    private fun adjustPrintCopies(delta: Int) {
        printCopyCount = (printCopyCount + delta).coerceIn(1, 4)
        updateCopyCount()
    }

    private fun updateCopyCount() {
        binding.copyCountText.text = printCopyCount.toString()
        binding.copyMinusButton.isEnabled = printCopyCount > 1
        binding.copyPlusButton.isEnabled = printCopyCount < 4
    }

    private fun resetPrintCopies() {
        printCopyCount = 1
        updateCopyCount()
    }

    private fun toggleCamera() {
        if (sessionJob?.isActive == true) {
            return
        }

        currentLensFacing = if (currentLensFacing == CameraSelector.LENS_FACING_FRONT) {
            CameraSelector.LENS_FACING_BACK
        } else {
            CameraSelector.LENS_FACING_FRONT
        }
        bindCamera(currentLensFacing)
    }

    private fun bindCamera(requestedLensFacing: Int) {
        val provider = cameraProvider ?: return
        val frontSelector = CameraSelector.Builder().requireLensFacing(CameraSelector.LENS_FACING_FRONT).build()
        val backSelector = CameraSelector.Builder().requireLensFacing(CameraSelector.LENS_FACING_BACK).build()

        val selector = when {
            requestedLensFacing == CameraSelector.LENS_FACING_FRONT && provider.hasCamera(frontSelector) -> frontSelector
            requestedLensFacing == CameraSelector.LENS_FACING_BACK && provider.hasCamera(backSelector) -> backSelector
            provider.hasCamera(frontSelector) -> {
                currentLensFacing = CameraSelector.LENS_FACING_FRONT
                frontSelector
            }
            provider.hasCamera(backSelector) -> {
                currentLensFacing = CameraSelector.LENS_FACING_BACK
                backSelector
            }
            else -> throw IllegalStateException("No camera available")
        }

        canSwitchCamera = provider.hasCamera(frontSelector) && provider.hasCamera(backSelector)
        imageCapture = ImageCapture.Builder()
            .setCaptureMode(ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY)
            .build()

        val preview = androidx.camera.core.Preview.Builder().build().also {
            it.surfaceProvider = binding.previewView.surfaceProvider
        }

        provider.unbindAll()
        provider.bindToLifecycle(this, selector, preview, imageCapture)
        showIdleUi()
        showStatus(getString(R.string.ready_message))
    }

    private fun playShutterCue() {
        runCatching {
            shutterSound.play(MediaActionSound.SHUTTER_CLICK)
        }
        toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP2, 180)
    }

    private fun playCountdownCue() {
        toneGenerator?.startTone(ToneGenerator.TONE_PROP_BEEP, 120)
    }
}
