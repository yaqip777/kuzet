package com.example

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.Crossfade
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.IntruderPhoto
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.security.PermissionHelper
import com.example.security.PermissionStep
import com.example.ui.AppLockScreen
import com.example.ui.DashboardScreen
import com.example.ui.DeletePhotoConfirmDialog
import com.example.ui.IntruderPhotoViewerDialog
import com.example.ui.OnboardingScreen
import com.example.ui.SentinelViewModel
import com.example.ui.SplashScreenOverlay
import com.example.ui.theme.SentinelTheme
import com.example.ui.theme.resolveIsDarkTheme

/**
 * Entry point for Sentinel.
 *
 * Preserves the one-time sequential 4-step permission flow:
 * 1. CAMERA
 * 2. POST_NOTIFICATIONS (Android 13+)
 * 3. DevicePolicyManager (Device Admin activation)
 * 4. REQUEST_IGNORE_BATTERY_OPTIMIZATIONS
 *
 * Once granted, subsequent launches open straight into the App Lock PIN gate (if configured)
 * and the active Protection Dashboard + 2-column Intruder Gallery, with navigation to [SettingsActivity].
 */
class MainActivity : AppCompatActivity() {

    private val viewModel: SentinelViewModel by viewModels()

    private var isSequentialChainRunning: Boolean = false

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        handleStepResult(stepCompleted = granted)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        handleStepResult(stepCompleted = granted)
    }

    private val deviceAdminLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val active = PermissionHelper.isDeviceAdminActive(this)
        handleStepResult(stepCompleted = active)
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val granted = PermissionHelper.hasOverlayPermission(this)
        handleStepResult(stepCompleted = granted)
    }

    private val batteryOptimizationLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        val ignored = PermissionHelper.isIgnoringBatteryOptimizations(this)
        handleStepResult(stepCompleted = ignored)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        installSplashScreen()
        super.onCreate(savedInstanceState)

        enableEdgeToEdge()

        setContent {
            val uiState by viewModel.uiState.collectAsStateWithLifecycle()
            val isDark = resolveIsDarkTheme(uiState.themeMode)
            var showSplash by rememberSaveable { mutableStateOf(true) }

            DisposableEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    }
                )
                onDispose {}
            }

            SentinelTheme(themeMode = uiState.themeMode) {
                val snackbarHostState = remember { SnackbarHostState() }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    if (!isSequentialChainRunning) {
                        SentinelPreferences.setInternalActivityTransition(false)
                    }
                    viewModel.refreshSystemState()
                }

                LaunchedEffect(uiState.snackbarMessage) {
                    val msg = uiState.snackbarMessage
                    if (msg != null) {
                        snackbarHostState.showSnackbar(msg)
                        viewModel.consumeSnackbarMessage()
                    }
                }

                Box(modifier = Modifier.fillMaxSize()) {
                    Crossfade(
                        targetState = Triple(
                            uiState.isOnboardingComplete,
                            uiState.isAppLockEnabled,
                            uiState.isAppUnlocked
                        ),
                        animationSpec = tween(durationMillis = 240),
                        label = "rootNavigationCrossfade"
                    ) { (onboardingComplete, appLockEnabled, appUnlocked) ->
                        when {
                            !onboardingComplete -> {
                                OnboardingScreen(
                                    state = uiState,
                                    snackbarHostState = snackbarHostState,
                                    onGrantAllClick = { startSequentialPermissionChain() },
                                    onOpenAppSettingsClick = { openAppSettings() },
                                    onOpenXiaomiAutostartClick = { openXiaomiAutostart() },
                                )
                            }
                            appLockEnabled && !appUnlocked -> {
                                AppLockScreen(
                                    onVerifyPin = { pin -> viewModel.verifyPinAndUnlock(pin) }
                                )
                            }
                            else -> {
                                DashboardScreen(
                                    state = uiState,
                                    snackbarHostState = snackbarHostState,
                                    onToggleProtection = { enabled -> viewModel.toggleProtection(enabled) },
                                    onRestorePermissionsClick = { startSequentialPermissionChain() },
                                    onOpenSettingsClick = { openSettingsActivity() },
                                    onPhotoClick = { photo -> viewModel.openPhotoViewer(photo) },
                                    onDeletePhotoClick = { photo -> viewModel.requestDeletePhoto(photo) },
                                )
                            }
                        }
                    }

                    uiState.selectedPhoto?.let { photo ->
                        IntruderPhotoViewerDialog(
                            photo = photo,
                            onDismiss = { viewModel.closePhotoViewer() },
                            onShareRequest = { target -> sharePhoto(target) },
                            onDeleteRequest = { target -> viewModel.requestDeletePhoto(target) },
                        )
                    }

                    uiState.pendingDeletePhoto?.let { photo ->
                        DeletePhotoConfirmDialog(
                            photo = photo,
                            onConfirm = { viewModel.confirmDeletePhoto() },
                            onDismiss = { viewModel.dismissDeleteDialog() },
                        )
                    }

                    AnimatedVisibility(
                        visible = showSplash,
                        enter = EnterTransition.None,
                        exit = fadeOut(animationSpec = tween(durationMillis = 400))
                    ) {
                        SplashScreenOverlay(
                            isDark = isDark,
                            onFinished = { showSplash = false }
                        )
                    }
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            viewModel.lockAppWhenBackgrounded()
        }
    }

    private fun openSettingsActivity() {
        SentinelPreferences.isInternalActivityTransition = true
        startActivity(Intent(this, SettingsActivity::class.java))
    }

    private fun sharePhoto(photo: IntruderPhoto) {
        try {
            val uri = IntruderPhotoRepository.getShareUri(this, photo)
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = "image/jpeg"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.app_name))
                putExtra(Intent.EXTRA_TEXT, photo.formattedDateTime)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            SentinelPreferences.isInternalActivityTransition = true
            startActivity(Intent.createChooser(shareIntent, getString(R.string.action_share)))
        } catch (e: Exception) {
            SentinelPreferences.isInternalActivityTransition = false
            viewModel.showMessage(getString(R.string.msg_share_error))
        }
    }

    private fun startSequentialPermissionChain() {
        isSequentialChainRunning = true
        advancePermissionChain()
    }

    private fun handleStepResult(stepCompleted: Boolean) {
        viewModel.refreshSystemState()
        if (!stepCompleted) {
            isSequentialChainRunning = false
            viewModel.setActiveChainStep(null)
            return
        }
        if (isSequentialChainRunning) {
            advancePermissionChain()
        }
    }

    private fun advancePermissionChain() {
        val snapshot = PermissionHelper.getStatusSnapshot(this)
        when (snapshot.nextMissingStep) {
            PermissionStep.CAMERA -> {
                viewModel.setActiveChainStep(PermissionStep.CAMERA)
                SentinelPreferences.setInternalActivityTransition(true)
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }

            PermissionStep.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    viewModel.setActiveChainStep(PermissionStep.NOTIFICATIONS)
                    SentinelPreferences.setInternalActivityTransition(true)
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    advancePermissionChain()
                }
            }

            PermissionStep.DEVICE_ADMIN -> {
                viewModel.setActiveChainStep(PermissionStep.DEVICE_ADMIN)
                SentinelPreferences.setInternalActivityTransition(true)
                deviceAdminLauncher.launch(PermissionHelper.createDeviceAdminIntent(this))
            }

            PermissionStep.OVERLAY -> {
                viewModel.setActiveChainStep(PermissionStep.OVERLAY)
                SentinelPreferences.setInternalActivityTransition(true)
                overlayPermissionLauncher.launch(PermissionHelper.createOverlayPermissionIntent(this))
            }

            PermissionStep.BATTERY_OPTIMIZATION -> {
                viewModel.setActiveChainStep(PermissionStep.BATTERY_OPTIMIZATION)
                SentinelPreferences.setInternalActivityTransition(true)
                batteryOptimizationLauncher.launch(
                    PermissionHelper.createBatteryOptimizationIntent(this)
                )
            }

            PermissionStep.COMPLETE -> {
                isSequentialChainRunning = false
                SentinelPreferences.setInternalActivityTransition(false)
                viewModel.setActiveChainStep(null)
                viewModel.refreshSystemState()
            }
        }
    }

    private fun openAppSettings() {
        SentinelPreferences.setInternalActivityTransition(true)
        val launched = runCatching {
            startActivity(PermissionHelper.createAppSettingsIntent(this))
            true
        }.getOrDefault(false)
        if (!launched) {
            SentinelPreferences.setInternalActivityTransition(false)
        }
    }

    private fun openXiaomiAutostart() {
        SentinelPreferences.setInternalActivityTransition(true)
        val openedDedicatedScreen = PermissionHelper.openOemBackgroundSettings(this)
        if (!openedDedicatedScreen) {
            viewModel.showMessage(getString(R.string.msg_oem_settings_fallback))
        }
    }
}
