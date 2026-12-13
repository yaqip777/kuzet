package com.example.security

import android.Manifest
import android.annotation.SuppressLint
import android.app.UiModeManager
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.example.AdminReceiver
import com.example.R
import com.example.data.ThemeMode

/**
 * Ordered steps for the one-time sequential permission chain.
 */
enum class PermissionStep {
    CAMERA,
    NOTIFICATIONS,
    DEVICE_ADMIN,
    OVERLAY,
    BATTERY_OPTIMIZATION,
    COMPLETE
}

/**
 * Snapshot of all five privileges required for reliable silent intruder capture on Android 11–16.
 */
data class PermissionStatusSnapshot(
    val cameraGranted: Boolean = false,
    val notificationsGranted: Boolean = true,
    val deviceAdminActive: Boolean = false,
    val overlayGranted: Boolean = false,
    val batteryOptimizationIgnored: Boolean = false,
) {
    val allGranted: Boolean
        get() = cameraGranted &&
            notificationsGranted &&
            deviceAdminActive &&
            overlayGranted &&
            batteryOptimizationIgnored

    val missingCount: Int
        get() = listOf(
            cameraGranted,
            notificationsGranted,
            deviceAdminActive,
            overlayGranted,
            batteryOptimizationIgnored
        ).count { !it }

    val nextMissingStep: PermissionStep
        get() = when {
            !cameraGranted -> PermissionStep.CAMERA
            !notificationsGranted -> PermissionStep.NOTIFICATIONS
            !deviceAdminActive -> PermissionStep.DEVICE_ADMIN
            !overlayGranted -> PermissionStep.OVERLAY
            !batteryOptimizationIgnored -> PermissionStep.BATTERY_OPTIMIZATION
            else -> PermissionStep.COMPLETE
        }
}

/**
 * Centralizes permission status checks, modern system intents, night-mode delegation,
 * and Xiaomi/Samsung OEM background & autostart helpers without deprecated APIs.
 */
object PermissionHelper {

    fun getAdminComponentName(context: Context): ComponentName =
        ComponentName(context.applicationContext, AdminReceiver::class.java)

    fun hasCameraPermission(context: Context): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.CAMERA
        ) == PackageManager.PERMISSION_GRANTED

    fun hasNotificationPermission(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun isDeviceAdminActive(context: Context): Boolean {
        val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as? DevicePolicyManager
            ?: return false
        return dpm.isAdminActive(getAdminComponentName(context))
    }

    fun hasOverlayPermission(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Settings.canDrawOverlays(context)
        } else {
            true
        }

    fun isIgnoringBatteryOptimizations(context: Context): Boolean {
        val powerManager = context.getSystemService(Context.POWER_SERVICE) as? PowerManager
            ?: return true
        return powerManager.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun getStatusSnapshot(context: Context): PermissionStatusSnapshot = PermissionStatusSnapshot(
        cameraGranted = hasCameraPermission(context),
        notificationsGranted = hasNotificationPermission(context),
        deviceAdminActive = isDeviceAdminActive(context),
        overlayGranted = hasOverlayPermission(context),
        batteryOptimizationIgnored = isIgnoringBatteryOptimizations(context),
    )

    fun createDeviceAdminIntent(context: Context): Intent =
        Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN).apply {
            putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, getAdminComponentName(context))
            putExtra(
                DevicePolicyManager.EXTRA_ADD_EXPLANATION,
                context.getString(R.string.device_admin_explanation)
            )
        }

    fun createOverlayPermissionIntent(context: Context): Intent {
        val directIntent = Intent(
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
            Uri.parse("package:${context.packageName}")
        )
        return if (directIntent.resolveActivity(context.packageManager) != null) {
            directIntent
        } else {
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION)
        }
    }

    @SuppressLint("BatteryLife")
    fun createBatteryOptimizationIntent(context: Context): Intent {
        val directIntent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
            data = Uri.parse("package:${context.packageName}")
        }
        return if (directIntent.resolveActivity(context.packageManager) != null) {
            directIntent
        } else {
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
        }
    }

    fun createAppSettingsIntent(context: Context): Intent =
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
            data = Uri.fromParts("package", context.packageName, null)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }

    /**
     * Syncs AppCompatDelegate night mode and Android 12+ platform night mode while Compose
     * reacts immediately via [com.example.data.SentinelPreferences.themeModeFlow].
     */
    fun applyPlatformNightMode(context: Context, mode: ThemeMode) {
        val appCompatMode = when (mode) {
            ThemeMode.SYSTEM -> AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM
            ThemeMode.LIGHT -> AppCompatDelegate.MODE_NIGHT_NO
            ThemeMode.DARK -> AppCompatDelegate.MODE_NIGHT_YES
        }
        AppCompatDelegate.setDefaultNightMode(appCompatMode)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val uiModeManager = context.getSystemService(UiModeManager::class.java) ?: return
            val nightMode = when (mode) {
                ThemeMode.SYSTEM -> UiModeManager.MODE_NIGHT_AUTO
                ThemeMode.LIGHT -> UiModeManager.MODE_NIGHT_NO
                ThemeMode.DARK -> UiModeManager.MODE_NIGHT_YES
            }
            runCatching { uiModeManager.setApplicationNightMode(nightMode) }
        }
    }

    /**
     * Returns the active per-app language tag (`"en"`, `"uz"`, or `"ru"`), defaulting to `"en"`.
     */
    fun getCurrentLanguageTag(context: Context): String {
        val appLocales = AppCompatDelegate.getApplicationLocales()
        val tag = if (!appLocales.isEmpty) {
            appLocales.get(0)?.language
        } else {
            context.resources.configuration.locales.get(0)?.language
        }
        return when (tag?.lowercase()) {
            "uz" -> "uz"
            "kaa" -> "kaa"
            "kk" -> "kk"
            "ru" -> "ru"
            else -> "en"
        }
    }

    fun applyAppLanguage(languageTag: String) {
        AppCompatDelegate.setApplicationLocales(
            LocaleListCompat.forLanguageTags(languageTag)
        )
    }

    /**
     * Detects Xiaomi, Redmi, POCO, and BlackShark devices running MIUI or HyperOS.
     */
    fun isXiaomiDevice(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        return manufacturer.contains("xiaomi") ||
            manufacturer.contains("redmi") ||
            manufacturer.contains("poco") ||
            brand.contains("xiaomi") ||
            brand.contains("redmi") ||
            brand.contains("poco")
    }

    fun isSamsungDevice(): Boolean {
        val manufacturer = Build.MANUFACTURER.orEmpty().lowercase()
        val brand = Build.BRAND.orEmpty().lowercase()
        return manufacturer.contains("samsung") || brand.contains("samsung")
    }

    /**
     * Opens Xiaomi MIUI/HyperOS Autostart or Samsung Device Care battery management screens
     * with safe fallback to App Details settings.
     */
    fun openOemBackgroundSettings(context: Context): Boolean {
        val candidateIntents = buildList {
            if (isXiaomiDevice()) {
                add(
                    Intent().apply {
                        component = ComponentName(
                            "com.miui.securitycenter",
                            "com.miui.permcenter.autostart.AutoStartManagementActivity"
                        )
                    }
                )
                add(
                    Intent("miui.intent.action.OP_AUTO_START").apply {
                        addCategory(Intent.CATEGORY_DEFAULT)
                    }
                )
                add(
                    Intent().apply {
                        component = ComponentName(
                            "com.miui.securitycenter",
                            "com.miui.permcenter.permissions.PermissionsEditorActivity"
                        )
                        putExtra("extra_pkgname", context.packageName)
                    }
                )
            }
            if (isSamsungDevice()) {
                add(
                    Intent().apply {
                        component = ComponentName(
                            "com.samsung.android.lool",
                            "com.samsung.android.sm.battery.ui.BatteryActivity"
                        )
                    }
                )
                add(
                    Intent().apply {
                        component = ComponentName(
                            "com.samsung.android.sm",
                            "com.samsung.android.sm.ui.battery.BatteryActivity"
                        )
                    }
                )
            }
            add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        }

        for (intent in candidateIntents) {
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            val resolved = runCatching {
                context.startActivity(intent)
                true
            }.getOrDefault(false)
            if (resolved) return true
        }

        runCatching {
            context.startActivity(createAppSettingsIntent(context))
        }
        return false
    }

    fun openXiaomiAutostartSettings(context: Context): Boolean = openOemBackgroundSettings(context)
}
