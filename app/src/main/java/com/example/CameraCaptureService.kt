package com.example

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.util.Log
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.data.CameraQuality
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.security.PermissionHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Short-lived `camera` ForegroundService that performs headless, silent front-camera capture
 * using CameraX [ImageCapture] bound directly to [LifecycleService]'s [androidx.lifecycle.ServiceLifecycleDispatcher].
 *
 * Supports:
 * - Single photo or Burst Mode (1, 2, or 3 consecutive photos separated by a 1-second interval).
 * - Standard (Fastest) or High Quality capture mode.
 * - App-private storage (`filesDir/intruder_photos/IMG_yyyyMMdd_HHmmss.jpg`) with `.nomedia`.
 * - Atomic concurrency guard and 20-second hardware watchdog to protect battery life.
 */
class CameraCaptureService : LifecycleService() {

    private val isCapturing = AtomicBoolean(false)
    private var cameraProvider: ProcessCameraProvider? = null
    private var captureExecutor: ExecutorService? = null
    private var watchdogJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        captureExecutor = Executors.newSingleThreadExecutor()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)

        if (!promoteToForeground()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }

        if (!PermissionHelper.hasCameraPermission(this)) {
            Log.w(TAG, "Aborting capture: CAMERA permission revoked.")
            IntruderPhotoRepository.notifyCaptureError(getString(R.string.msg_capture_missing_camera))
            finishAndStop()
            return START_NOT_STICKY
        }

        if (!isCapturing.compareAndSet(false, true)) {
            Log.d(TAG, "Capture already in progress; ignoring duplicate trigger.")
            return START_NOT_STICKY
        }

        val prefs = SentinelPreferences(this)
        val burstCount = intent
            ?.getIntExtra(EXTRA_BURST_COUNT, prefs.burstPhotoCount)
            ?.coerceIn(1, 3)
            ?: prefs.burstPhotoCount
        val quality = CameraQuality.fromId(
            intent?.getStringExtra(EXTRA_CAMERA_QUALITY) ?: prefs.cameraQuality.id
        )

        IntruderPhotoRepository.setCapturingState(true)
        startWatchdog()
        initializeCameraAndCapture(burstCount, quality)

        return START_NOT_STICKY
    }

    private fun promoteToForeground(): Boolean {
        val notification = buildSilentNotification()
        return try {
            val foregroundType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            } else {
                0
            }
            ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, foregroundType)
            true
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enter foreground camera mode", e)
            IntruderPhotoRepository.notifyCaptureError(
                getString(R.string.msg_capture_service_error, e.message ?: "")
            )
            false
        }
    }

    private fun initializeCameraAndCapture(burstCount: Int, quality: CameraQuality) {
        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener(
            {
                try {
                    val provider = providerFuture.get()
                    cameraProvider = provider

                    val selector = resolveCameraSelector(provider)
                    if (selector == null) {
                        Log.e(TAG, "No usable camera hardware detected on device.")
                        IntruderPhotoRepository.notifyCaptureError(getString(R.string.msg_camera_unavailable))
                        finishAndStop()
                        return@addListener
                    }

                    val captureMode = when (quality) {
                        CameraQuality.STANDARD -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                        CameraQuality.HIGH -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                    }
                    val jpegQuality = when (quality) {
                        CameraQuality.STANDARD -> 84
                        CameraQuality.HIGH -> 95
                    }

                    val imageCapture = ImageCapture.Builder()
                        .setCaptureMode(captureMode)
                        .setFlashMode(ImageCapture.FLASH_MODE_OFF)
                        .setJpegQuality(jpegQuality)
                        .build()

                    provider.unbindAll()
                    provider.bindToLifecycle(this, selector, imageCapture)

                    lifecycleScope.launch {
                        delay(AE_SETTLE_DELAY_MS)
                        executeBurstSequence(imageCapture, burstCount)
                        finishAndStop()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "CameraX initialization failed (camera may be busy)", e)
                    IntruderPhotoRepository.notifyCaptureError(getString(R.string.msg_camera_busy))
                    finishAndStop()
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }

    private suspend fun executeBurstSequence(imageCapture: ImageCapture, burstCount: Int) {
        for (shotIndex in 1..burstCount) {
            if (!isCapturing.get()) break
            val savedName = captureSingleFrame(imageCapture)
            if (savedName != null) {
                IntruderPhotoRepository.notifyCaptureSaved(savedName)
            }
            if (shotIndex < burstCount) {
                delay(BURST_INTERVAL_MS)
            }
        }
    }

    private suspend fun captureSingleFrame(imageCapture: ImageCapture): String? =
        suspendCancellableCoroutine { continuation ->
            val executor = captureExecutor
            if (executor == null || executor.isShutdown) {
                if (continuation.isActive) continuation.resume(null)
                return@suspendCancellableCoroutine
            }

            val captureTimestamp = System.currentTimeMillis()
            val outputFile: File = IntruderPhotoRepository.createOutputFile(this, captureTimestamp)
            val outputOptions = ImageCapture.OutputFileOptions.Builder(outputFile).build()

            imageCapture.takePicture(
                outputOptions,
                executor,
                object : ImageCapture.OnImageSavedCallback {
                    override fun onImageSaved(outputFileResults: ImageCapture.OutputFileResults) {
                        Log.i(TAG, "Intruder selfie saved privately: ${outputFile.name}")
                        SentinelPreferences(applicationContext).recordLastCapture(captureTimestamp)
                        if (continuation.isActive) continuation.resume(outputFile.name)
                    }

                    override fun onError(exception: ImageCaptureException) {
                        Log.e(TAG, "Silent capture failed: ${exception.imageCaptureError}", exception)
                        if (outputFile.exists() && outputFile.length() == 0L) {
                            outputFile.delete()
                        }
                        IntruderPhotoRepository.notifyCaptureError(
                            getString(R.string.msg_capture_failed, exception.message ?: "")
                        )
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            )
        }

    private fun resolveCameraSelector(provider: ProcessCameraProvider): CameraSelector? {
        return when {
            provider.hasCamera(CameraSelector.DEFAULT_FRONT_CAMERA) ->
                CameraSelector.DEFAULT_FRONT_CAMERA
            provider.hasCamera(CameraSelector.DEFAULT_BACK_CAMERA) -> {
                Log.w(TAG, "Front camera unavailable; falling back to default camera.")
                CameraSelector.DEFAULT_BACK_CAMERA
            }
            else -> null
        }
    }

    private fun startWatchdog() {
        watchdogJob?.cancel()
        watchdogJob = lifecycleScope.launch {
            delay(CAPTURE_TIMEOUT_MS)
            if (isCapturing.get()) {
                Log.w(TAG, "Camera capture timed out after ${CAPTURE_TIMEOUT_MS}ms; releasing hardware.")
                IntruderPhotoRepository.notifyCaptureError(getString(R.string.msg_capture_timeout))
                finishAndStop()
            }
        }
    }

    private fun finishAndStop() {
        watchdogJob?.cancel()
        watchdogJob = null

        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null

        isCapturing.set(false)
        IntruderPhotoRepository.setCapturingState(false)

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        watchdogJob?.cancel()
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        captureExecutor?.shutdown()
        captureExecutor = null
        isCapturing.set(false)
        IntruderPhotoRepository.setCapturingState(false)
        super.onDestroy()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val manager = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.capture_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.capture_channel_description)
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
    }

    private fun buildSilentNotification(): Notification {
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_idle_lock)
            .setContentTitle(getString(R.string.capture_notification_title))
            .setContentText(getString(R.string.capture_notification_text))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    companion object {
        private const val TAG = "CameraCaptureService"
        private const val CHANNEL_ID = "sentinel_silent_capture_channel"
        private const val NOTIFICATION_ID = 4109
        private const val AE_SETTLE_DELAY_MS = 250L
        private const val BURST_INTERVAL_MS = 1_000L
        private const val CAPTURE_TIMEOUT_MS = 20_000L

        const val EXTRA_TRIGGER_SOURCE = "extra_trigger_source"
        const val EXTRA_BURST_COUNT = "extra_burst_count"
        const val EXTRA_CAMERA_QUALITY = "extra_camera_quality"
        const val TRIGGER_FAILED_UNLOCK = "failed_unlock"
        const val TRIGGER_MANUAL_TEST = "manual_test"

        fun createTriggerIntent(
            context: Context,
            triggerSource: String,
            burstCount: Int = 1,
            quality: CameraQuality = CameraQuality.STANDARD,
        ): Intent =
            Intent(context.applicationContext, CameraCaptureService::class.java).apply {
                putExtra(EXTRA_TRIGGER_SOURCE, triggerSource)
                putExtra(EXTRA_BURST_COUNT, burstCount.coerceIn(1, 3))
                putExtra(EXTRA_CAMERA_QUALITY, quality.id)
            }
    }
}
