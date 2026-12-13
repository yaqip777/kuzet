package com.example.ui

import android.app.Application
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.CameraCaptureService
import com.example.R
import com.example.data.IntruderPhoto
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.data.ThemeMode
import com.example.security.PermissionHelper
import com.example.security.PermissionStatusSnapshot
import com.example.security.PermissionStep
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class SentinelUiState(
    val isOnboardingComplete: Boolean = false,
    val isProtectionEnabled: Boolean = false,
    val themeMode: ThemeMode = ThemeMode.SYSTEM,
    val failedAttemptThreshold: Int = 1,
    val burstPhotoCount: Int = 1,
    val isAppLockEnabled: Boolean = false,
    val isAppUnlocked: Boolean = true,
    val permissions: PermissionStatusSnapshot = PermissionStatusSnapshot(),
    val activeChainStep: PermissionStep? = null,
    val hasAttemptedChain: Boolean = false,
    val photos: List<IntruderPhoto> = emptyList(),
    val isCapturing: Boolean = false,
    val isXiaomiDevice: Boolean = PermissionHelper.isXiaomiDevice(),
    val deviceManufacturer: String = Build.MANUFACTURER.orEmpty()
        .replaceFirstChar { if (it.isLowerCase()) it.titlecase(Locale.getDefault()) else it.toString() },
    val lastCaptureShort: String? = null,
    val selectedPhoto: IntruderPhoto? = null,
    val pendingDeletePhoto: IntruderPhoto? = null,
    val showClearAllDialog: Boolean = false,
    val snackbarMessage: String? = null,
) {
    /** Protection is truly active only when toggled on AND critical runtime hooks are ready. */
    val isEffectivelyArmed: Boolean
        get() = isProtectionEnabled &&
            permissions.cameraGranted &&
            permissions.deviceAdminActive &&
            (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE || permissions.overlayGranted)
}

class SentinelViewModel(application: Application) : AndroidViewModel(application) {

    private val prefs = SentinelPreferences(application)

    private val _uiState = MutableStateFlow(
        SentinelUiState(
            isOnboardingComplete = prefs.isOnboardingComplete,
            isProtectionEnabled = prefs.isProtectionEnabled,
            themeMode = prefs.themeMode,
            failedAttemptThreshold = prefs.failedAttemptThreshold,
            burstPhotoCount = prefs.burstPhotoCount,
            isAppLockEnabled = prefs.isAppLockEnabled,
            isAppUnlocked = !prefs.isAppLockEnabled || SentinelPreferences.isSessionUnlocked,
            permissions = PermissionHelper.getStatusSnapshot(application),
            lastCaptureShort = formatShortTimestamp(prefs.lastCaptureTimestampMs),
        )
    )
    val uiState: StateFlow<SentinelUiState> = _uiState.asStateFlow()

    init {
        prefs.syncFlowsFromDisk()
        // Guarantee private .nomedia directory exists from first launch
        IntruderPhotoRepository.getVaultDirectory(application)
        refreshSystemState()
        observePreferencesAndEvents()
    }

    private fun observePreferencesAndEvents() {
        viewModelScope.launch {
            SentinelPreferences.themeModeFlow.collect { mode ->
                _uiState.update { it.copy(themeMode = mode) }
            }
        }
        viewModelScope.launch {
            SentinelPreferences.failedAttemptThresholdFlow.collect { threshold ->
                _uiState.update { it.copy(failedAttemptThreshold = threshold) }
            }
        }
        viewModelScope.launch {
            SentinelPreferences.burstPhotoCountFlow.collect { burstCount ->
                _uiState.update { it.copy(burstPhotoCount = burstCount) }
            }
        }
        viewModelScope.launch {
            SentinelPreferences.appLockEnabledFlow.collect { enabled ->
                _uiState.update {
                    it.copy(
                        isAppLockEnabled = enabled,
                        isAppUnlocked = if (!enabled) true else SentinelPreferences.isSessionUnlocked
                    )
                }
            }
        }
        viewModelScope.launch {
            IntruderPhotoRepository.isCapturingFlow.collect { capturing ->
                _uiState.update { it.copy(isCapturing = capturing) }
            }
        }
        viewModelScope.launch {
            IntruderPhotoRepository.captureCompletedEvents.collect { fileName ->
                loadPhotos()
                _uiState.update {
                    it.copy(
                        lastCaptureShort = formatShortTimestamp(prefs.lastCaptureTimestampMs),
                        snackbarMessage = getApplication<Application>().getString(
                            R.string.msg_captured_silently,
                            fileName
                        )
                    )
                }
            }
        }
        viewModelScope.launch {
            IntruderPhotoRepository.captureErrorEvents.collect { errorMsg ->
                _uiState.update { it.copy(snackbarMessage = errorMsg) }
            }
        }
    }

    fun refreshSystemState() {
        val context = getApplication<Application>()
        val snapshot = PermissionHelper.getStatusSnapshot(context)

        var onboardingDone = prefs.isOnboardingComplete
        var protectionOn = prefs.isProtectionEnabled
        var newlyArmedMessage: String? = null

        if (!onboardingDone && snapshot.allGranted) {
            prefs.setOnboardingComplete(true)
            prefs.setProtectionEnabled(true)
            onboardingDone = true
            protectionOn = true
            newlyArmedMessage = context.getString(R.string.msg_all_permissions_ready)
        }

        val lockEnabled = prefs.isAppLockEnabled
        _uiState.update { current ->
            current.copy(
                isOnboardingComplete = onboardingDone,
                isProtectionEnabled = protectionOn,
                themeMode = prefs.themeMode,
                failedAttemptThreshold = prefs.failedAttemptThreshold,
                burstPhotoCount = prefs.burstPhotoCount,
                isAppLockEnabled = lockEnabled,
                isAppUnlocked = !lockEnabled || SentinelPreferences.isSessionUnlocked,
                permissions = snapshot,
                activeChainStep = if (snapshot.allGranted) null else current.activeChainStep,
                lastCaptureShort = formatShortTimestamp(prefs.lastCaptureTimestampMs),
                snackbarMessage = newlyArmedMessage ?: current.snackbarMessage,
            )
        }
        loadPhotos()
    }

    fun loadPhotos() {
        viewModelScope.launch {
            val loaded = IntruderPhotoRepository.loadPhotos(getApplication())
            val latestTs = loaded.firstOrNull()?.timestampMillis ?: prefs.lastCaptureTimestampMs
            _uiState.update {
                it.copy(
                    photos = loaded,
                    lastCaptureShort = formatShortTimestamp(latestTs),
                )
            }
        }
    }

    fun verifyPinAndUnlock(pin: String): Boolean {
        val valid = prefs.verifyAppLockPin(pin)
        if (valid) {
            SentinelPreferences.isSessionUnlocked = true
            _uiState.update { it.copy(isAppUnlocked = true) }
        }
        return valid
    }

    fun lockAppWhenBackgrounded() {
        if (prefs.isAppLockEnabled && !SentinelPreferences.isInternalActivityTransition) {
            SentinelPreferences.isSessionUnlocked = false
            _uiState.update { it.copy(isAppUnlocked = false) }
        }
    }

    fun setActiveChainStep(step: PermissionStep?) {
        _uiState.update {
            it.copy(
                activeChainStep = step,
                hasAttemptedChain = if (step != null) true else it.hasAttemptedChain,
            )
        }
    }

    fun toggleProtection(enabled: Boolean) {
        val snapshot = PermissionHelper.getStatusSnapshot(getApplication())
        val overlayMissingOnApi34Plus = Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
            !snapshot.overlayGranted
        if (enabled && (!snapshot.cameraGranted || !snapshot.deviceAdminActive || overlayMissingOnApi34Plus)) {
            _uiState.update {
                it.copy(
                    permissions = snapshot,
                    snackbarMessage = getApplication<Application>().getString(
                        R.string.msg_grant_camera_admin_first
                    )
                )
            }
            return
        }
        prefs.setProtectionEnabled(enabled)
        _uiState.update {
            it.copy(
                isProtectionEnabled = enabled,
                permissions = snapshot,
            )
        }
    }

    fun triggerTestCapture() {
        val context = getApplication<Application>()
        if (!PermissionHelper.hasCameraPermission(context)) {
            _uiState.update {
                it.copy(snackbarMessage = context.getString(R.string.msg_capture_missing_camera))
            }
            return
        }
        val intent = CameraCaptureService.createTriggerIntent(
            context = context,
            triggerSource = CameraCaptureService.TRIGGER_MANUAL_TEST,
            burstCount = prefs.burstPhotoCount,
            quality = prefs.cameraQuality,
        )
        try {
            ContextCompat.startForegroundService(context, intent)
            _uiState.update {
                it.copy(snackbarMessage = context.getString(R.string.msg_capture_started))
            }
        } catch (e: Exception) {
            val errMsg = if (!PermissionHelper.hasOverlayPermission(context)) {
                context.getString(R.string.msg_capture_overlay_required)
            } else {
                context.getString(
                    R.string.msg_capture_service_error,
                    e.localizedMessage ?: ""
                )
            }
            _uiState.update {
                it.copy(snackbarMessage = errMsg)
            }
        }
    }

    fun openPhotoViewer(photo: IntruderPhoto) {
        _uiState.update { it.copy(selectedPhoto = photo) }
    }

    fun closePhotoViewer() {
        _uiState.update { it.copy(selectedPhoto = null) }
    }

    fun requestDeletePhoto(photo: IntruderPhoto) {
        _uiState.update { it.copy(pendingDeletePhoto = photo) }
    }

    fun dismissDeleteDialog() {
        _uiState.update { it.copy(pendingDeletePhoto = null) }
    }

    fun confirmDeletePhoto() {
        val target = _uiState.value.pendingDeletePhoto ?: return
        viewModelScope.launch {
            IntruderPhotoRepository.deletePhoto(target)
            _uiState.update { state ->
                state.copy(
                    pendingDeletePhoto = null,
                    selectedPhoto = if (state.selectedPhoto?.fileName == target.fileName) null else state.selectedPhoto,
                    snackbarMessage = getApplication<Application>().getString(R.string.msg_photo_deleted),
                )
            }
            loadPhotos()
        }
    }

    fun openClearAllDialog() {
        _uiState.update { it.copy(showClearAllDialog = true) }
    }

    fun dismissClearAllDialog() {
        _uiState.update { it.copy(showClearAllDialog = false) }
    }

    fun confirmClearAllPhotos() {
        viewModelScope.launch {
            IntruderPhotoRepository.clearAllPhotos(getApplication())
            _uiState.update {
                it.copy(
                    showClearAllDialog = false,
                    selectedPhoto = null,
                    photos = emptyList(),
                    snackbarMessage = getApplication<Application>().getString(R.string.msg_vault_cleared),
                )
            }
        }
    }

    fun showMessage(message: String) {
        _uiState.update { it.copy(snackbarMessage = message) }
    }

    fun consumeSnackbarMessage() {
        _uiState.update { it.copy(snackbarMessage = null) }
    }

    private fun formatShortTimestamp(timestampMs: Long): String? {
        if (timestampMs <= 0L) return null
        return SimpleDateFormat("HH:mm", Locale.getDefault()).format(Date(timestampMs))
    }
}
