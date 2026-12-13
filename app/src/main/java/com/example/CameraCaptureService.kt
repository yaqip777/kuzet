package com.example

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.SurfaceTexture
import android.os.Build
import android.util.Log
import android.view.Surface
import androidx.camera.core.CameraSelector
import androidx.camera.core.ImageCapture
import androidx.camera.core.ImageCaptureException
import androidx.camera.core.Preview
import androidx.camera.lifecycle.ProcessCameraProvider
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.example.data.CameraQuality
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.security.PermissionHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.coroutines.resume

/**
 * Short-lived `camera` ForegroundService that performs headless, silent front-camera capture
 * using CameraX [Preview] (headless [SurfaceTexture]) + [ImageCapture] bound to [LifecycleService].
 *
 * Binding a headless [Preview] alongside [ImageCapture] keeps the Camera2 3A pipeline (AE/AWB)
 * streaming during the ~850 ms warm-up delay so captures are properly exposed rather than dark.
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
    private var boundPreview: Preview? = null
    private var boundImageCapture: ImageCapture? = null
    private var boundQuality: CameraQuality? = null
    private var dummySurfaceTexture: SurfaceTexture? = null
    private var dummyPreviewSurface: Surface? = null

    private var captureExecutor: ExecutorService? = null
    private var captureJob: Job? = null
    private var watchdogJob: Job? = null
    private var latestStartId: Int = 0

    override fun onCreate() {
        super.onCreate()
        captureExecutor = Executors.newSingleThreadExecutor()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        synchronized(queueLock) {
            latestStartId = startId
        }

        if (!promoteToForeground()) {
            synchronized(queueLock) {
                if (!isProcessingQueue.get() && pendingRequests.isEmpty()) {
                    stopSelfResult(startId)
                }
            }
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
        val queueSize: Int
        synchronized(queueLock) {
            if (pendingRequests.size < MAX_QUEUED_REQUESTS) {
                pendingRequests.addLast(request)
            } else {
                Log.w(TAG, "Capture queue saturated ($MAX_QUEUED_REQUESTS); dropping oldest excess.")
                pendingRequests.removeFirst()
                pendingRequests.addLast(request)
            }
            queueSize = pendingRequests.size
            shouldStartWorker = isProcessingQueue.compareAndSet(false, true)
        }

        if (shouldStartWorker) {
            IntruderPhotoRepository.setCapturingState(true)
            processNextRequestInQueue()
        } else {
            Log.d(TAG, "Queued capture request (attempt=#$attemptNumber, queueSize=$queueSize).")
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
        } catch (e: SecurityException) {
            Log.e(TAG, "Background camera FGS denied by OS (SecurityException)", e)
            val msg = if (!PermissionHelper.hasOverlayPermission(this)) {
                getString(R.string.msg_capture_overlay_required)
            } else {
                getString(R.string.msg_capture_service_error, e.localizedMessage ?: "")
            }
            IntruderPhotoRepository.notifyCaptureError(msg)
            false
        } catch (e: Exception) {
            val isFgsStartDenied = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                e is ForegroundServiceStartNotAllowedException
            Log.e(TAG, "Failed to enter foreground camera mode (fgsDenied=$isFgsStartDenied)", e)
            val msg = if (isFgsStartDenied && !PermissionHelper.hasOverlayPermission(this)) {
                getString(R.string.msg_capture_overlay_required)
            } else {
                getString(R.string.msg_capture_service_error, e.localizedMessage ?: "")
            }
            IntruderPhotoRepository.notifyCaptureError(msg)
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
        if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            Log.w(TAG, "Service lifecycle not started (${lifecycle.currentState}); stopping.")
            clearQueueAndStop()
            return
        }

        val existingCapture = boundImageCapture
        if (cameraProvider != null && existingCapture != null && boundQuality == request.quality) {
            captureJob?.cancel()
            captureJob = lifecycleScope.launch {
                delay(CONSECUTIVE_SETTLE_DELAY_MS)
                executeBurstSequence(existingCapture, request)
                processNextRequestInQueue()
            }
            return
        }

        val providerFuture = ProcessCameraProvider.getInstance(this)
        providerFuture.addListener(
            {
                if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED) || !isProcessingQueue.get()) {
                    Log.w(
                        TAG,
                        "Aborting camera bind: state=${lifecycle.currentState}, processing=${isProcessingQueue.get()}"
                    )
                    if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        clearQueueAndStop()
                    }
                    return@addListener
                }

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

                    val headlessPreview = buildHeadlessPreview()

                    provider.unbindAll()
                    if (!lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) {
                        releaseDummySurface()
                        return@addListener
                    }

                    try {
                        provider.bindToLifecycle(this, selector, headlessPreview, imageCapture)
                        boundPreview = headlessPreview
                    } catch (comboEx: IllegalArgumentException) {
                        Log.w(
                            TAG,
                            "Device rejected Preview+ImageCapture combination; falling back to ImageCapture only.",
                            comboEx
                        )
                        releaseDummySurface()
                        provider.bindToLifecycle(this, selector, imageCapture)
                    }

                    boundImageCapture = imageCapture
                    boundQuality = request.quality

                    captureJob?.cancel()
                    captureJob = lifecycleScope.launch {
                        // Allow Camera2 3A (AE/AWB) to converge on the live preview stream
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

    private fun buildHeadlessPreview(): Preview {
        releaseDummySurface()
        val preview = Preview.Builder().build()
        val mainExecutor = ContextCompat.getMainExecutor(this)
        preview.setSurfaceProvider(mainExecutor) { surfaceRequest ->
            val resolution = surfaceRequest.resolution
            val texture = SurfaceTexture(0).apply {
                setDefaultBufferSize(resolution.width, resolution.height)
            }
            val surface = Surface(texture)
            dummySurfaceTexture = texture
            dummyPreviewSurface = surface
            surfaceRequest.provideSurface(surface, mainExecutor) {
                runCatching { surface.release() }
                runCatching { texture.release() }
                if (dummyPreviewSurface === surface) dummyPreviewSurface = null
                if (dummySurfaceTexture === texture) dummySurfaceTexture = null
            }
        }
        return preview
    }

    private fun releaseDummySurface() {
        boundPreview?.setSurfaceProvider(null)
        boundPreview = null
        runCatching { dummyPreviewSurface?.release() }
        dummyPreviewSurface = null
        runCatching { dummySurfaceTexture?.release() }
        dummySurfaceTexture = null
    }

    private suspend fun executeBurstSequence(imageCapture: ImageCapture, request: CaptureRequest) {
        for (shotIndex in 1..request.burstCount) {
            if (!isProcessingQueue.get() || !currentCoroutineContext().isActive) break
            val savedName = captureSingleFrame(imageCapture, request.attemptNumber)
            if (savedName != null) {
                IntruderPhotoRepository.notifyCaptureSaved(savedName)
            }
            if (shotIndex < request.burstCount && isProcessingQueue.get()) {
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
            if (isActive && isProcessingQueue.get()) {
                Log.w(TAG, "Camera capture timed out after ${CAPTURE_TIMEOUT_MS}ms; releasing hardware.")
                IntruderPhotoRepository.notifyCaptureError(getString(R.string.msg_capture_timeout))
                clearQueueAndStop()
            }
        }
    }

    private fun finishAndStopIfQueueEmpty() {
        var nextRequest: CaptureRequest? = null
        synchronized(queueLock) {
            if (pendingRequests.isNotEmpty()) {
                nextRequest = pendingRequests.removeFirst()
            } else {
                isProcessingQueue.set(false)
                finishAndStopLocked()
            }
        }

        nextRequest?.let { req ->
            startWatchdog()
            ensureCameraAndExecuteRequest(req)
        }
    }

    private fun clearQueueAndStop() {
        synchronized(queueLock) {
            pendingRequests.clear()
            isProcessingQueue.set(false)
            finishAndStopLocked()
        }
    }

    private fun finishAndStop() {
        synchronized(queueLock) {
            pendingRequests.clear()
            isProcessingQueue.set(false)
            finishAndStopLocked()
        }
    }

    private fun finishAndStopLocked() {
        watchdogJob?.cancel()
        watchdogJob = null
        captureJob?.cancel()
        captureJob = null

        runCatching { cameraProvider?.unbindAll() }
        releaseDummySurface()
        cameraProvider = null
        boundImageCapture = null
        boundQuality = null

        IntruderPhotoRepository.setCapturingState(false)

        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        val stopId = latestStartId
        if (stopId > 0) {
            stopSelfResult(stopId)
        } else {
            stopSelf()
        }
    }

    override fun onDestroy() {
        watchdogJob?.cancel()
        watchdogJob = null
        captureJob?.cancel()
        captureJob = null
        synchronized(queueLock) {
            pendingRequests.clear()
            isProcessingQueue.set(false)
        }
        runCatching { cameraProvider?.unbindAll() }
        releaseDummySurface()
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
        private const val AE_SETTLE_DELAY_MS = 850L
        private const val CONSECUTIVE_SETTLE_DELAY_MS = 250L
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
