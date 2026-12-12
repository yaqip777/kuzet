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
 * Queues incoming failed-attempt triggers sequentially rather than dropping rapid consecutive
 * triggers, so every wrong password entry (from the configured threshold onward) produces its
 * own distinct saved photo.
 */
class CameraCaptureService : LifecycleService() {

    private data class CaptureRequest(
        val triggerSource: String,
        val attemptNumber: Int,
        val burstCount: Int,
        val quality: CameraQuality,
    )

    private val queueLock = Any()
    private val pendingRequests = ArrayDeque<CaptureRequest>()
    private val isProcessingQueue = AtomicBoolean(false)

    private var cameraProvider: ProcessCameraProvider? = null
    private var boundImageCapture: ImageCapture? = null
    private var boundQuality: CameraQuality? = null
    private var captureExecutor: ExecutorService? = null
    private var watchdogJob: Job? = null
    private var latestStartId: Int = 0

    override fun onCreate() {
        super.onCreate()
        captureExecutor = Executors.newSingleThreadExecutor()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        latestStartId = startId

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

        val prefs = SentinelPreferences(this)
        val triggerSource = intent?.getStringExtra(EXTRA_TRIGGER_SOURCE) ?: TRIGGER_FAILED_UNLOCK
        val attemptNumber = intent?.getIntExtra(EXTRA_ATTEMPT_NUMBER, 0) ?: 0
        val burstCount = intent
            ?.getIntExtra(EXTRA_BURST_COUNT, prefs.burstPhotoCount)
            ?.coerceIn(1, 3)
            ?: prefs.burstPhotoCount
        val quality = CameraQuality.fromId(
            intent?.getStringExtra(EXTRA_CAMERA_QUALITY) ?: prefs.cameraQuality.id
        )

        val request = CaptureRequest(
            triggerSource = triggerSource,
            attemptNumber = attemptNumber,
            burstCount = burstCount,
            quality = quality,
        )

        val shouldStartWorker: Boolean
        synchronized(queueLock) {
            if (pendingRequests.size < MAX_QUEUED_REQUESTS) {
                pendingRequests.addLast(request)
            } else {
                Log.w(TAG, "Capture queue saturated ($MAX_QUEUED_REQUESTS); dropping oldest excess.")
                pendingRequests.removeFirst()
                pendingRequests.addLast(request)
            }
            shouldStartWorker = isProcessingQueue.compareAndSet(false, true)
        }

        if (shouldStartWorker) {
            IntruderPhotoRepository.setCapturingState(true)
            processNextRequestInQueue()
        } else {
            Log.d(
                TAG,
                "Queued capture request (attempt=#$attemptNumber, queueSize=${synchronized(queueLock) { pendingRequests.size }})."
            )
        }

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

    private fun processNextRequestInQueue() {
        val nextRequest = synchronized(queueLock) {
            pendingRequests.removeFirstOrNull()
        }
        if (nextRequest == null) {
            finishAndStopIfQueueEmpty()
            return
        }

        startWatchdog()
        ensureCameraAndExecuteRequest(nextRequest)
    }

    private fun ensureCameraAndExecuteRequest(request: CaptureRequest) {
        val existingCapture = boundImageCapture
        if (cameraProvider != null && existingCapture != null && boundQuality == request.quality) {
            lifecycleScope.launch {
                delay(CONSECUTIVE_SETTLE_DELAY_MS)
                executeBurstSequence(existingCapture, request)
                processNextRequestInQueue()
            }
            return
        }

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
                        clearQueueAndStop()
                        return@addListener
                    }

                    val captureMode = when (request.quality) {
                        CameraQuality.STANDARD -> ImageCapture.CAPTURE_MODE_MINIMIZE_LATENCY
                        CameraQuality.HIGH -> ImageCapture.CAPTURE_MODE_MAXIMIZE_QUALITY
                    }
                    val jpegQuality = when (request.quality) {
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
                    boundImageCapture = imageCapture
                    boundQuality = request.quality

                    lifecycleScope.launch {
                        delay(AE_SETTLE_DELAY_MS)
                        executeBurstSequence(imageCapture, request)
                        processNextRequestInQueue()
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "CameraX initialization failed (camera may be busy)", e)
                    IntruderPhotoRepository.notifyCaptureError(getString(R.string.msg_camera_busy))
                    clearQueueAndStop()
                }
            },
            ContextCompat.getMainExecutor(this)
        )
    }

    private suspend fun executeBurstSequence(imageCapture: ImageCapture, request: CaptureRequest) {
        for (shotIndex in 1..request.burstCount) {
            if (!isProcessingQueue.get()) break
            val savedName = captureSingleFrame(imageCapture, request.attemptNumber)
            if (savedName != null) {
                IntruderPhotoRepository.notifyCaptureSaved(savedName)
            }
            if (shotIndex < request.burstCount) {
                delay(BURST_INTERVAL_MS)
            }
        }
    }

    private suspend fun captureSingleFrame(
        imageCapture: ImageCapture,
        attemptNumber: Int,
    ): String? = suspendCancellableCoroutine { continuation ->
        val executor = captureExecutor
        if (executor == null || executor.isShutdown) {
            if (continuation.isActive) continuation.resume(null)
            return@suspendCancellableCoroutine
        }

        val captureTimestamp = System.currentTimeMillis()
        val outputFile: File = IntruderPhotoRepository.createOutputFile(
            context = this,
            timestampMs = captureTimestamp,
            attemptNumber = attemptNumber,
        )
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
            if (isProcessingQueue.get()) {
                Log.w(TAG, "Camera capture timed out after ${CAPTURE_TIMEOUT_MS}ms; releasing hardware.")
                IntruderPhotoRepository.notifyCaptureError(getString(R.string.msg_capture_timeout))
                clearQueueAndStop()
            }
        }
    }

    private fun finishAndStopIfQueueEmpty() {
        val shouldStop: Boolean
        synchronized(queueLock) {
            if (pendingRequests.isNotEmpty()) {
                shouldStop = false
            } else {
                isProcessingQueue.set(false)
                shouldStop = true
            }
        }

        if (!shouldStop) {
            processNextRequestInQueue()
            return
        }

        finishAndStop()
    }

    private fun clearQueueAndStop() {
        synchronized(queueLock) {
            pendingRequests.clear()
            isProcessingQueue.set(false)
        }
        finishAndStop()
    }

    private fun finishAndStop() {
        watchdogJob?.cancel()
        watchdogJob = null

        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        boundImageCapture = null
        boundQuality = null

        IntruderPhotoRepository.setCapturingState(false)

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf(latestStartId)
    }

    override fun onDestroy() {
        watchdogJob?.cancel()
        synchronized(queueLock) {
            pendingRequests.clear()
            isProcessingQueue.set(false)
        }
        runCatching { cameraProvider?.unbindAll() }
        cameraProvider = null
        boundImageCapture = null
        boundQuality = null
        captureExecutor?.shutdown()
        captureExecutor = null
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
        private const val CONSECUTIVE_SETTLE_DELAY_MS = 120L
        private const val BURST_INTERVAL_MS = 1_000L
        private const val CAPTURE_TIMEOUT_MS = 20_000L
        private const val MAX_QUEUED_REQUESTS = 20

        const val EXTRA_TRIGGER_SOURCE = "extra_trigger_source"
        const val EXTRA_BURST_COUNT = "extra_burst_count"
        const val EXTRA_CAMERA_QUALITY = "extra_camera_quality"
        const val EXTRA_ATTEMPT_NUMBER = "extra_attempt_number"
        const val TRIGGER_FAILED_UNLOCK = "failed_unlock"
        const val TRIGGER_MANUAL_TEST = "manual_test"

        fun createTriggerIntent(
            context: Context,
            triggerSource: String,
            burstCount: Int = 1,
            quality: CameraQuality = CameraQuality.STANDARD,
            attemptNumber: Int = 0,
        ): Intent =
            Intent(context.applicationContext, CameraCaptureService::class.java).apply {
                putExtra(EXTRA_TRIGGER_SOURCE, triggerSource)
                putExtra(EXTRA_BURST_COUNT, burstCount.coerceIn(1, 3))
                putExtra(EXTRA_CAMERA_QUALITY, quality.id)
                putExtra(EXTRA_ATTEMPT_NUMBER, attemptNumber)
            }
    }
}
