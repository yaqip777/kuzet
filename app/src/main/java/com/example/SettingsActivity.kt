package com.example

import android.Manifest
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AdminPanelSettings
import androidx.compose.material.icons.filled.BatteryChargingFull
import androidx.compose.material.icons.filled.BurstMode
import androidx.compose.material.icons.filled.CameraFront
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.NotificationsActive
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.RocketLaunch
import androidx.compose.material.icons.filled.Security
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.CameraQuality
import com.example.data.IntruderPhotoRepository
import com.example.data.SentinelPreferences
import com.example.data.ThemeMode
import com.example.security.PermissionHelper
import com.example.security.PermissionStatusSnapshot
import com.example.security.PermissionStep
import com.example.ui.ClearVaultConfirmDialog
import com.example.ui.PermissionStepRow
import com.example.ui.PinSetupDialog
import com.example.ui.SingleLineAutoText
import com.example.ui.theme.SentinelTheme
import com.example.ui.theme.resolveIsDarkTheme
import kotlinx.coroutines.launch

private enum class ActiveSettingsDialog {
    NONE,
    THEME,
    LANGUAGE,
    THRESHOLD,
    BURST,
    QUALITY,
    PERMISSIONS_STATUS,
    PIN_SETUP,
    CLEAR_ALL
}

/**
 * Uniform, dialog-driven Material 3 Settings screen.
 *
 * Uses sleek horizontal preference rows grouped under section headers (`APPEARANCE`,
 * `CAPTURE`, `SECURITY`, `STORAGE & SYSTEM`). Every multi-option setting opens a standard
 * single-choice radio AlertDialog with a "Cancel" button and updates its subtitle immediately.
 */
class SettingsActivity : AppCompatActivity() {

    private lateinit var prefs: SentinelPreferences
    private var isSequentialChainRunning: Boolean = false
    private val refreshTick = mutableIntStateOf(0)

    private val cameraPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        handleStepResult(granted)
    }

    private val notificationPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        handleStepResult(granted)
    }

    private val deviceAdminLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        handleStepResult(PermissionHelper.isDeviceAdminActive(this))
    }

    private val overlayPermissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        handleStepResult(PermissionHelper.hasOverlayPermission(this))
    }

    private val batteryOptimizationLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) {
        handleStepResult(PermissionHelper.isIgnoringBatteryOptimizations(this))
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = SentinelPreferences(this)
        prefs.syncFlowsFromDisk()
        SentinelPreferences.isInternalActivityTransition = false

        enableEdgeToEdge()

        setContent {
            val themeMode by SentinelPreferences.themeModeFlow.collectAsStateWithLifecycle()
            val threshold by SentinelPreferences.failedAttemptThresholdFlow.collectAsStateWithLifecycle()
            val burstCount by SentinelPreferences.burstPhotoCountFlow.collectAsStateWithLifecycle()
            val cameraQuality by SentinelPreferences.cameraQualityFlow.collectAsStateWithLifecycle()
            val isAppLockEnabled by SentinelPreferences.appLockEnabledFlow.collectAsStateWithLifecycle()

            val isDark = resolveIsDarkTheme(themeMode)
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

            SentinelTheme(themeMode = themeMode) {
                val scope = rememberCoroutineScope()
                val snackbarHostState = remember { SnackbarHostState() }

                var permissions by remember {
                    mutableStateOf(PermissionHelper.getStatusSnapshot(this@SettingsActivity))
                }
                var photoCount by remember { mutableIntStateOf(0) }
                var nomediaActive by remember {
                    mutableStateOf(IntruderPhotoRepository.isNomediaPresent(this@SettingsActivity))
                }
                var activeDialog by remember { mutableStateOf(ActiveSettingsDialog.NONE) }

                val currentRefresh = refreshTick.intValue
                var currentLanguageTag by remember {
                    mutableStateOf(PermissionHelper.getCurrentLanguageTag(this@SettingsActivity))
                }
                LaunchedEffect(currentRefresh) {
                    permissions = PermissionHelper.getStatusSnapshot(this@SettingsActivity)
                    photoCount = IntruderPhotoRepository.loadPhotos(this@SettingsActivity).size
                    nomediaActive = IntruderPhotoRepository.isNomediaPresent(this@SettingsActivity)
                    currentLanguageTag = PermissionHelper.getCurrentLanguageTag(this@SettingsActivity)
                }

                LifecycleEventEffect(Lifecycle.Event.ON_RESUME) {
                    if (!isSequentialChainRunning) {
                        SentinelPreferences.setInternalActivityTransition(false)
                    }
                    refreshTick.intValue++
                }

                val themeSubtitle = when (themeMode) {
                    ThemeMode.SYSTEM -> stringResource(R.string.theme_system)
                    ThemeMode.DARK -> stringResource(R.string.theme_dark)
                    ThemeMode.LIGHT -> stringResource(R.string.theme_light)
                }
                val languageSubtitle = when (currentLanguageTag) {
                    "uz" -> stringResource(R.string.lang_uzbek)
                    "kaa" -> stringResource(R.string.lang_karakalpak)
                    "kk" -> stringResource(R.string.lang_kazakh)
                    "ru" -> stringResource(R.string.lang_russian)
                    else -> stringResource(R.string.lang_english)
                }
                val thresholdSubtitle = when (threshold) {
                    1 -> stringResource(R.string.threshold_1)
                    2 -> stringResource(R.string.threshold_2)
                    else -> stringResource(R.string.threshold_3)
                }
                val burstSubtitle = when (burstCount) {
                    1 -> stringResource(R.string.burst_1)
                    2 -> stringResource(R.string.burst_2)
                    else -> stringResource(R.string.burst_3)
                }
                val qualitySubtitle = when (cameraQuality) {
                    CameraQuality.STANDARD -> stringResource(R.string.quality_standard)
                    CameraQuality.HIGH -> stringResource(R.string.quality_high)
                }

                SettingsPreferenceListScreen(
                    themeSubtitle = themeSubtitle,
                    languageSubtitle = languageSubtitle,
                    thresholdSubtitle = thresholdSubtitle,
                    burstSubtitle = burstSubtitle,
                    qualitySubtitle = qualitySubtitle,
                    isAppLockEnabled = isAppLockEnabled,
                    nomediaActive = nomediaActive,
                    permissions = permissions,
                    photoCount = photoCount,
                    snackbarHostState = snackbarHostState,
                    onBackClick = {
                        SentinelPreferences.isInternalActivityTransition = true
                        finish()
                    },
                    onThemeClick = { activeDialog = ActiveSettingsDialog.THEME },
                    onLanguageClick = { activeDialog = ActiveSettingsDialog.LANGUAGE },
                    onThresholdClick = { activeDialog = ActiveSettingsDialog.THRESHOLD },
                    onBurstClick = { activeDialog = ActiveSettingsDialog.BURST },
                    onQualityClick = { activeDialog = ActiveSettingsDialog.QUALITY },
                    onToggleAppLock = { enabled ->
                        if (enabled) {
                            activeDialog = ActiveSettingsDialog.PIN_SETUP
                        } else {
                            prefs.setAppLockEnabled(false)
                            scope.launch {
                                snackbarHostState.showSnackbar(getString(R.string.pin_removed_msg))
                            }
                        }
                    },
                    onPermissionsClick = { activeDialog = ActiveSettingsDialog.PERMISSIONS_STATUS },
                    onClearAllClick = { activeDialog = ActiveSettingsDialog.CLEAR_ALL },
                )

                when (activeDialog) {
                    ActiveSettingsDialog.THEME -> {
                        val options = listOf(
                            ThemeMode.SYSTEM to stringResource(R.string.theme_system),
                            ThemeMode.DARK to stringResource(R.string.theme_dark),
                            ThemeMode.LIGHT to stringResource(R.string.theme_light),
                        )
                        SingleChoicePreferenceDialog(
                            title = stringResource(R.string.settings_theme_label),
                            options = options,
                            selectedValue = themeMode,
                            onSelect = { selected ->
                                prefs.setThemeMode(selected)
                                PermissionHelper.applyPlatformNightMode(this@SettingsActivity, selected)
                                activeDialog = ActiveSettingsDialog.NONE
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.LANGUAGE -> {
                        val options = listOf(
                            "en" to stringResource(R.string.lang_english).ifBlank { "English" },
                            "uz" to stringResource(R.string.lang_uzbek).ifBlank { "Uzbek" },
                            "kaa" to stringResource(R.string.lang_karakalpak).ifBlank { "Karakalpak" },
                            "kk" to stringResource(R.string.lang_kazakh).ifBlank { "Kazak" },
                            "ru" to stringResource(R.string.lang_russian).ifBlank { "Русский" },
                        )
                        SingleChoicePreferenceDialog(
                            title = stringResource(R.string.settings_language_label),
                            options = options,
                            selectedValue = currentLanguageTag,
                            onSelect = { langCode ->
                                currentLanguageTag = langCode
                                activeDialog = ActiveSettingsDialog.NONE
                                SentinelPreferences.isInternalActivityTransition = true
                                AppCompatDelegate.setApplicationLocales(
                                    LocaleListCompat.forLanguageTags(langCode)
                                )
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.THRESHOLD -> {
                        val options = listOf(
                            1 to stringResource(R.string.threshold_1),
                            2 to stringResource(R.string.threshold_2),
                            3 to stringResource(R.string.threshold_3),
                        )
                        SingleChoicePreferenceDialog(
                            title = stringResource(R.string.settings_threshold_title),
                            options = options,
                            selectedValue = threshold,
                            onSelect = { selected ->
                                prefs.setFailedAttemptThreshold(selected)
                                activeDialog = ActiveSettingsDialog.NONE
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.BURST -> {
                        val options = listOf(
                            1 to stringResource(R.string.burst_1),
                            2 to stringResource(R.string.burst_2),
                            3 to stringResource(R.string.burst_3),
                        )
                        SingleChoicePreferenceDialog(
                            title = stringResource(R.string.settings_burst_title),
                            options = options,
                            selectedValue = burstCount,
                            onSelect = { selected ->
                                prefs.setBurstPhotoCount(selected)
                                activeDialog = ActiveSettingsDialog.NONE
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.QUALITY -> {
                        val options = listOf(
                            CameraQuality.STANDARD to stringResource(R.string.quality_standard),
                            CameraQuality.HIGH to stringResource(R.string.quality_high),
                        )
                        SingleChoicePreferenceDialog(
                            title = stringResource(R.string.settings_quality_title),
                            options = options,
                            selectedValue = cameraQuality,
                            onSelect = { selected ->
                                prefs.setCameraQuality(selected)
                                activeDialog = ActiveSettingsDialog.NONE
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.PIN_SETUP -> {
                        PinSetupDialog(
                            onPinConfirmed = { pin ->
                                prefs.setAppLockPin(pin)
                                SentinelPreferences.isSessionUnlocked = true
                                activeDialog = ActiveSettingsDialog.NONE
                                scope.launch {
                                    snackbarHostState.showSnackbar(getString(R.string.pin_saved_msg))
                                }
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.PERMISSIONS_STATUS -> {
                        PermissionsStatusDialog(
                            permissions = permissions,
                            onGrantMissingClick = {
                                activeDialog = ActiveSettingsDialog.NONE
                                startSequentialPermissionChain()
                            },
                            onOpenOemSettingsClick = {
                                SentinelPreferences.setInternalActivityTransition(true)
                                val opened = PermissionHelper.openOemBackgroundSettings(
                                    this@SettingsActivity
                                )
                                if (!opened) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            getString(R.string.msg_oem_settings_fallback)
                                        )
                                    }
                                }
                            },
                            onTestCaptureClick = {
                                activeDialog = ActiveSettingsDialog.NONE
                                if (!PermissionHelper.hasCameraPermission(this@SettingsActivity)) {
                                    scope.launch {
                                        snackbarHostState.showSnackbar(
                                            getString(R.string.msg_capture_missing_camera)
                                        )
                                    }
                                } else {
                                    val intent = CameraCaptureService.createTriggerIntent(
                                        context = this@SettingsActivity,
                                        triggerSource = CameraCaptureService.TRIGGER_MANUAL_TEST,
                                        burstCount = prefs.burstPhotoCount,
                                        quality = prefs.cameraQuality,
                                    )
                                    try {
                                        ContextCompat.startForegroundService(
                                            this@SettingsActivity,
                                            intent
                                        )
                                        scope.launch {
                                            snackbarHostState.showSnackbar(
                                                getString(R.string.msg_capture_started)
                                            )
                                        }
                                    } catch (e: Exception) {
                                        val errMsg = if (!PermissionHelper.hasOverlayPermission(this@SettingsActivity)) {
                                            getString(R.string.msg_capture_overlay_required)
                                        } else {
                                            getString(
                                                R.string.msg_capture_service_error,
                                                e.localizedMessage ?: ""
                                            )
                                        }
                                        scope.launch {
                                            snackbarHostState.showSnackbar(errMsg)
                                        }
                                    }
                                }
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.CLEAR_ALL -> {
                        ClearVaultConfirmDialog(
                            photoCount = photoCount,
                            onConfirm = {
                                activeDialog = ActiveSettingsDialog.NONE
                                scope.launch {
                                    IntruderPhotoRepository.clearAllPhotos(this@SettingsActivity)
                                    photoCount = 0
                                    snackbarHostState.showSnackbar(getString(R.string.msg_vault_cleared))
                                }
                            },
                            onDismiss = { activeDialog = ActiveSettingsDialog.NONE }
                        )
                    }

                    ActiveSettingsDialog.NONE -> Unit
                }
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isFinishing &&
            !isChangingConfigurations &&
            prefs.isAppLockEnabled &&
            !SentinelPreferences.isInternalActivityTransition
        ) {
            SentinelPreferences.isSessionUnlocked = false
        }
    }

    private fun startSequentialPermissionChain() {
        isSequentialChainRunning = true
        advancePermissionChain()
    }

    private fun handleStepResult(stepCompleted: Boolean) {
        refreshTick.intValue++
        if (!stepCompleted) {
            isSequentialChainRunning = false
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
                SentinelPreferences.setInternalActivityTransition(true)
                cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
            }
            PermissionStep.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    SentinelPreferences.setInternalActivityTransition(true)
                    notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    advancePermissionChain()
                }
            }
            PermissionStep.DEVICE_ADMIN -> {
                SentinelPreferences.setInternalActivityTransition(true)
                deviceAdminLauncher.launch(PermissionHelper.createDeviceAdminIntent(this))
            }
            PermissionStep.OVERLAY -> {
                SentinelPreferences.setInternalActivityTransition(true)
                overlayPermissionLauncher.launch(PermissionHelper.createOverlayPermissionIntent(this))
            }
            PermissionStep.BATTERY_OPTIMIZATION -> {
                SentinelPreferences.setInternalActivityTransition(true)
                batteryOptimizationLauncher.launch(
                    PermissionHelper.createBatteryOptimizationIntent(this)
                )
            }
            PermissionStep.COMPLETE -> {
                isSequentialChainRunning = false
                SentinelPreferences.setInternalActivityTransition(false)
                refreshTick.intValue++
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsPreferenceListScreen(
    themeSubtitle: String,
    languageSubtitle: String,
    thresholdSubtitle: String,
    burstSubtitle: String,
    qualitySubtitle: String,
    isAppLockEnabled: Boolean,
    nomediaActive: Boolean,
    permissions: PermissionStatusSnapshot,
    photoCount: Int,
    snackbarHostState: SnackbarHostState,
    onBackClick: () -> Unit,
    onThemeClick: () -> Unit,
    onLanguageClick: () -> Unit,
    onThresholdClick: () -> Unit,
    onBurstClick: () -> Unit,
    onQualityClick: () -> Unit,
    onToggleAppLock: (Boolean) -> Unit,
    onPermissionsClick: () -> Unit,
    onClearAllClick: () -> Unit,
) {
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onBackground,
                ),
                navigationIcon = {
                    IconButton(
                        onClick = onBackClick,
                        modifier = Modifier.testTag("settings_back_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            contentDescription = stringResource(R.string.cd_back)
                        )
                    }
                },
                title = {
                    SingleLineAutoText(
                        text = stringResource(R.string.settings_title),
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        minFontSize = 15.sp,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(bottom = 28.dp)
        ) {
            // Section 1: APPEARANCE
            PreferenceSectionHeader(title = stringResource(R.string.settings_section_appearance))
            PreferenceRow(
                icon = Icons.Filled.Palette,
                title = stringResource(R.string.settings_theme_label),
                subtitle = themeSubtitle,
                onClick = onThemeClick,
                testTag = "pref_theme_row"
            )
            PreferenceRow(
                icon = Icons.Filled.Language,
                title = stringResource(R.string.settings_language_label),
                subtitle = languageSubtitle,
                onClick = onLanguageClick,
                testTag = "pref_language_row"
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 8.dp)
            )

            // Section 2: CAPTURE
            PreferenceSectionHeader(title = stringResource(R.string.settings_section_capture))
            PreferenceRow(
                icon = Icons.Filled.Security,
                title = stringResource(R.string.settings_threshold_title),
                subtitle = thresholdSubtitle,
                onClick = onThresholdClick,
                testTag = "pref_threshold_row"
            )
            PreferenceRow(
                icon = Icons.Filled.BurstMode,
                title = stringResource(R.string.settings_burst_title),
                subtitle = burstSubtitle,
                onClick = onBurstClick,
                testTag = "pref_burst_row"
            )
            PreferenceRow(
                icon = Icons.Filled.HighQuality,
                title = stringResource(R.string.settings_quality_title),
                subtitle = qualitySubtitle,
                onClick = onQualityClick,
                testTag = "pref_quality_row"
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 8.dp)
            )

            // Section 3: SECURITY
            PreferenceSectionHeader(title = stringResource(R.string.settings_section_security))
            PreferenceSwitchRow(
                icon = Icons.Filled.Lock,
                title = stringResource(R.string.settings_pin_title),
                subtitle = if (isAppLockEnabled) {
                    stringResource(R.string.settings_pin_enabled_desc)
                } else {
                    stringResource(R.string.settings_pin_disabled_desc)
                },
                checked = isAppLockEnabled,
                onCheckedChange = onToggleAppLock,
                testTag = "pref_app_lock_row"
            )
            PreferenceRow(
                icon = Icons.Filled.VisibilityOff,
                title = stringResource(R.string.settings_nomedia_title),
                subtitle = if (nomediaActive) {
                    stringResource(R.string.settings_nomedia_active_sub)
                } else {
                    stringResource(R.string.settings_nomedia_inactive_sub)
                },
                singleLineSubtitle = false,
                onClick = null,
                testTag = "pref_nomedia_row"
            )

            HorizontalDivider(
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                modifier = Modifier.padding(vertical = 8.dp)
            )

            // Section 4: STORAGE & SYSTEM
            PreferenceSectionHeader(title = stringResource(R.string.settings_section_storage_system))
            PreferenceRow(
                icon = Icons.Filled.AdminPanelSettings,
                title = stringResource(R.string.settings_permissions_autostart_title),
                subtitle = if (permissions.allGranted) {
                    stringResource(R.string.settings_permissions_healthy_sub)
                } else {
                    stringResource(R.string.settings_permissions_missing_sub, permissions.missingCount)
                },
                singleLineSubtitle = false,
                onClick = onPermissionsClick,
                testTag = "pref_permissions_row"
            )
            PreferenceRow(
                icon = Icons.Filled.DeleteSweep,
                title = stringResource(R.string.settings_clear_all_title),
                subtitle = if (photoCount > 0) {
                    stringResource(R.string.settings_clear_all_sub_count, photoCount)
                } else {
                    stringResource(R.string.settings_clear_all_sub_empty)
                },
                isDestructive = true,
                enabled = photoCount > 0,
                onClick = onClearAllClick,
                testTag = "pref_clear_all_row"
            )
        }
    }
}

@Composable
private fun PreferenceSectionHeader(title: String) {
    SingleLineAutoText(
        text = title,
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        minFontSize = 10.sp,
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 18.dp, end = 18.dp, top = 12.dp, bottom = 4.dp)
    )
}

@Composable
private fun PreferenceRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: (() -> Unit)?,
    testTag: String,
    isDestructive: Boolean = false,
    enabled: Boolean = true,
    singleLineSubtitle: Boolean = true,
) {
    val iconTint = when {
        isDestructive && enabled -> MaterialTheme.colorScheme.error
        !enabled -> MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }
    val titleColor = when {
        isDestructive && enabled -> MaterialTheme.colorScheme.error
        !enabled -> MaterialTheme.colorScheme.onSurface.copy(alpha = 0.45f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    val subtitleColor = if (enabled) {
        MaterialTheme.colorScheme.onSurfaceVariant
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.45f)
    }

    val rowModifier = Modifier
        .fillMaxWidth()
        .then(
            if (onClick != null && enabled) {
                Modifier.clickable(onClick = onClick)
            } else {
                Modifier
            }
        )
        .padding(horizontal = 18.dp, vertical = 14.dp)
        .testTag(testTag)

    Row(
        modifier = rowModifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(24.dp)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            SingleLineAutoText(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                color = titleColor,
                minFontSize = 12.sp,
                modifier = Modifier.fillMaxWidth()
            )
            if (singleLineSubtitle) {
                SingleLineAutoText(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = subtitleColor,
                    minFontSize = 11.sp,
                    modifier = Modifier.fillMaxWidth()
                )
            } else {
                Text(
                    text = subtitle,
                    style = MaterialTheme.typography.bodyMedium,
                    color = subtitleColor,
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun PreferenceSwitchRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onCheckedChange(!checked) }
            .padding(horizontal = 18.dp, vertical = 12.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp)
        )

        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp)
        ) {
            SingleLineAutoText(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Medium),
                color = MaterialTheme.colorScheme.onSurface,
                minFontSize = 12.sp,
                modifier = Modifier.fillMaxWidth()
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth()
            )
        }

        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            modifier = Modifier.testTag("${testTag}_switch")
        )
    }
}

/**
 * Uniform Material 3 Single-Choice Radio AlertDialog with a "Cancel" negative button.
 */
@Composable
private fun <T> SingleChoicePreferenceDialog(
    title: String,
    options: List<Pair<T, String>>,
    selectedValue: T,
    onSelect: (T) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            SingleLineAutoText(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                minFontSize = 13.sp,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState())
            ) {
                options.forEach { (value, label) ->
                    val safeLabel = label.ifBlank { value.toString() }
                    val isSelected = value == selectedValue
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onSelect(value) }
                            .padding(vertical = 10.dp, horizontal = 4.dp)
                            .testTag("radio_option_$safeLabel"),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(
                            selected = isSelected,
                            onClick = { onSelect(value) }
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        SingleLineAutoText(
                            text = safeLabel,
                            style = MaterialTheme.typography.bodyLarge,
                            color = MaterialTheme.colorScheme.onSurface,
                            minFontSize = 12.sp,
                            fallbackText = value.toString(),
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("dialog_cancel_button")
            ) {
                Text(
                    text = stringResource(R.string.action_cancel),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    )
}

@Composable
private fun PermissionsStatusDialog(
    permissions: PermissionStatusSnapshot,
    onGrantMissingClick: () -> Unit,
    onOpenOemSettingsClick: () -> Unit,
    onTestCaptureClick: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            SingleLineAutoText(
                text = stringResource(R.string.dialog_permissions_status_title),
                style = MaterialTheme.typography.titleLarge,
                minFontSize = 14.sp,
                modifier = Modifier.fillMaxWidth()
            )
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                PermissionStepRow(
                    stepNumber = "01",
                    icon = Icons.Filled.CameraFront,
                    title = stringResource(R.string.perm_camera_title),
                    description = stringResource(R.string.perm_camera_desc),
                    isGranted = permissions.cameraGranted,
                    isActive = false
                )
                PermissionStepRow(
                    stepNumber = "02",
                    icon = Icons.Filled.NotificationsActive,
                    title = stringResource(R.string.perm_notifications_title),
                    description = stringResource(R.string.perm_notifications_desc),
                    isGranted = permissions.notificationsGranted,
                    isActive = false
                )
                PermissionStepRow(
                    stepNumber = "03",
                    icon = Icons.Filled.AdminPanelSettings,
                    title = stringResource(R.string.perm_device_admin_title),
                    description = stringResource(R.string.perm_device_admin_desc),
                    isGranted = permissions.deviceAdminActive,
                    isActive = false
                )
                PermissionStepRow(
                    stepNumber = "04",
                    icon = Icons.Filled.Layers,
                    title = stringResource(R.string.perm_overlay_title),
                    description = stringResource(R.string.perm_overlay_desc),
                    isGranted = permissions.overlayGranted,
                    isActive = false
                )
                PermissionStepRow(
                    stepNumber = "05",
                    icon = Icons.Filled.BatteryChargingFull,
                    title = stringResource(R.string.perm_battery_title),
                    description = stringResource(R.string.perm_battery_desc),
                    isGranted = permissions.batteryOptimizationIgnored,
                    isActive = false
                )

                Spacer(modifier = Modifier.height(6.dp))

                if (!permissions.allGranted) {
                    Button(
                        onClick = onGrantMissingClick,
                        contentPadding = PaddingValues(horizontal = 12.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                    ) {
                        SingleLineAutoText(
                            text = stringResource(R.string.btn_recheck_permissions),
                            style = MaterialTheme.typography.labelLarge,
                            minFontSize = 10.sp,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }

                OutlinedButton(
                    onClick = onOpenOemSettingsClick,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.RocketLaunch,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    SingleLineAutoText(
                        text = stringResource(R.string.oem_battery_btn),
                        style = MaterialTheme.typography.labelLarge,
                        minFontSize = 10.sp,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }

                OutlinedButton(
                    onClick = onTestCaptureClick,
                    contentPadding = PaddingValues(horizontal = 12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.CameraFront,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    SingleLineAutoText(
                        text = stringResource(R.string.btn_test_capture_troubleshoot),
                        style = MaterialTheme.typography.labelLarge,
                        minFontSize = 10.sp,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(
                    text = stringResource(R.string.action_close),
                    maxLines = 1,
                    softWrap = false,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    )
}
