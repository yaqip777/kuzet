package com.example.data

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

/**
 * Represents a single intruder selfie captured into app-private storage.
 */
data class IntruderPhoto(
    val file: File,
    val fileName: String,
    val timestampMillis: Long,
    val formattedDateTime: String,
    val formattedTimeShort: String,
    val fileSizeKb: Long,
    val attemptNumber: Int? = null,
)

internal data class ParsedPhotoMeta(
    val timestampMillis: Long,
    val attemptNumber: Int?,
)

/**
 * Manages app-private JPEG storage (`filesDir/intruder_photos/intruder_<millis>_attempt<N>.jpg`)
 * with an automatic `.nomedia` marker file so captures remain hidden from public gallery apps
 * and rapid consecutive attempts never overwrite one another.
 */
object IntruderPhotoRepository {

    private const val VAULT_DIR_NAME = "intruder_photos"
    private const val NOMEDIA_FILE_NAME = ".nomedia"
    private const val FILE_PREFIX = "intruder_"
    private const val LEGACY_FILE_PREFIX = "IMG_"
    private const val FILE_EXT = ".jpg"

    private val fileGenLock = Any()
    private var lastIssuedTimestampMs: Long = -1L

    private val _captureCompletedEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val captureCompletedEvents: SharedFlow<String> = _captureCompletedEvents.asSharedFlow()

    private val _captureErrorEvents = MutableSharedFlow<String>(extraBufferCapacity = 16)
    val captureErrorEvents: SharedFlow<String> = _captureErrorEvents.asSharedFlow()

    private val _isCapturingFlow = MutableStateFlow(false)
    val isCapturingFlow: StateFlow<Boolean> = _isCapturingFlow.asStateFlow()

    fun setCapturingState(capturing: Boolean) {
        _isCapturingFlow.value = capturing
    }

    fun notifyCaptureSaved(fileName: String) {
        _captureCompletedEvents.tryEmit(fileName)
    }

    fun notifyCaptureError(message: String) {
        _captureErrorEvents.tryEmit(message)
    }

    /**
     * Returns the private vault directory, creating both the folder and a `.nomedia` file
     * to guarantee media scanners never index intruder selfies into the public system gallery.
     *
     * Safely falls back to Device Protected Storage if called Before First Unlock (BFU), and
     * migrates any BFU photos back into Credential Encrypted `filesDir` once unlocked.
     */
    fun getVaultDirectory(context: Context): File {
        val appContext = context.applicationContext
        val isUnlocked = androidx.core.os.UserManagerCompat.isUserUnlocked(appContext)
        val baseDir = if (isUnlocked) {
            appContext.filesDir
        } else {
            appContext.createDeviceProtectedStorageContext().filesDir
        }
        val dir = File(baseDir, VAULT_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val nomedia = File(dir, NOMEDIA_FILE_NAME)
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }

        if (isUnlocked) {
            val deDir = File(appContext.createDeviceProtectedStorageContext().filesDir, VAULT_DIR_NAME)
            if (deDir.exists() && deDir.absolutePath != dir.absolutePath) {
                deDir.listFiles { f -> f.isFile && f.name.endsWith(FILE_EXT, ignoreCase = true) }
                    ?.forEach { dePhoto ->
                        val target = File(dir, dePhoto.name)
                        if (!target.exists() && dePhoto.renameTo(target).not()) {
                            runCatching {
                                dePhoto.copyTo(target, overwrite = false)
                                dePhoto.delete()
                            }
                        }
                    }
            }
        }
        return dir
    }

    fun isNomediaPresent(context: Context): Boolean {
        val dir = getVaultDirectory(context)
        return File(dir, NOMEDIA_FILE_NAME).exists()
    }

    /**
     * Creates a strictly unique output file using millisecond precision and the triggering
     * attempt index (e.g., `intruder_1765465979123_attempt2.jpg` or with a UUID suffix if
     * issued within the same millisecond or colliding with an existing file).
     */
    fun createOutputFile(
        context: Context,
        timestampMs: Long = System.currentTimeMillis(),
        attemptNumber: Int = 0,
    ): File {
        val dir = getVaultDirectory(context)
        synchronized(fileGenLock) {
            val needsUuidSuffix = timestampMs == lastIssuedTimestampMs
            lastIssuedTimestampMs = timestampMs

            var candidate = File(
                dir,
                buildUniqueFileName(
                    timestampMs = timestampMs,
                    attemptNumber = attemptNumber,
                    uniqueSuffix = if (needsUuidSuffix) shortUuid() else null,
                )
            )
            while (candidate.exists()) {
                candidate = File(
                    dir,
                    buildUniqueFileName(
                        timestampMs = timestampMs,
                        attemptNumber = attemptNumber,
                        uniqueSuffix = shortUuid(),
                    )
                )
            }
            return candidate
        }
    }

    internal fun buildUniqueFileName(
        timestampMs: Long,
        attemptNumber: Int,
        uniqueSuffix: String? = null,
    ): String {
        val attemptToken = if (attemptNumber > 0) "attempt$attemptNumber" else "test"
        val suffixToken = if (!uniqueSuffix.isNullOrBlank()) "_$uniqueSuffix" else ""
        return "$FILE_PREFIX${timestampMs}_${attemptToken}${suffixToken}$FILE_EXT"
    }

    fun getShareUri(context: Context, photo: IntruderPhoto): Uri =
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            photo.file
        )

    /**
     * Loads all valid intruder selfies sorted newest-first, formatted as `dd.MM.yyyy • HH:mm:ss`
     * with optional failed-attempt metadata (`attemptNumber`).
     */
    suspend fun loadPhotos(context: Context): List<IntruderPhoto> = withContext(Dispatchers.IO) {
        val dir = getVaultDirectory(context)
        val files = dir.listFiles { file ->
            file.isFile &&
                file.name != NOMEDIA_FILE_NAME &&
                file.name.endsWith(FILE_EXT, ignoreCase = true) &&
                file.length() > 0L
        } ?: return@withContext emptyList()

        val exactFormat = SimpleDateFormat("dd.MM.yyyy • HH:mm:ss", Locale.getDefault())
        val shortFormat = SimpleDateFormat("dd.MM • HH:mm", Locale.getDefault())
        val legacyFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

        files.map { file ->
            val parsedMeta = parsePhotoMetadataFromFileName(file.name, legacyFormat)
            val resolvedTs = parsedMeta?.timestampMillis ?: file.lastModified()
            val date = Date(resolvedTs)
            IntruderPhoto(
                file = file,
                fileName = file.name,
                timestampMillis = resolvedTs,
                formattedDateTime = exactFormat.format(date),
                formattedTimeShort = shortFormat.format(date),
                fileSizeKb = (file.length() / 1024L).coerceAtLeast(1L),
                attemptNumber = parsedMeta?.attemptNumber,
            )
        }.sortedWith(
            compareByDescending<IntruderPhoto> { it.timestampMillis }
                .thenByDescending { it.attemptNumber ?: 0 }
                .thenByDescending { it.fileName }
        )
    }

    suspend fun deletePhoto(photo: IntruderPhoto): Boolean = withContext(Dispatchers.IO) {
        if (photo.file.exists()) photo.file.delete() else true
    }

    /**
     * Deletes all captured JPEG photos while preserving the `.nomedia` privacy guard file.
     */
    suspend fun clearAllPhotos(context: Context): Int = withContext(Dispatchers.IO) {
        val dir = getVaultDirectory(context)
        val files = dir.listFiles { file ->
            file.isFile && file.name != NOMEDIA_FILE_NAME
        } ?: return@withContext 0
        var deleted = 0
        files.forEach { file ->
            if (file.delete()) deleted++
        }
        deleted
    }

    internal fun parsePhotoMetadataFromFileName(
        fileName: String,
        legacyFormat: SimpleDateFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US),
    ): ParsedPhotoMeta? {
        if (fileName.startsWith(FILE_PREFIX)) {
            val core = fileName.removePrefix(FILE_PREFIX).substringBeforeLast(".")
            val parts = core.split("_")
            val ts = parts.getOrNull(0)?.toLongOrNull() ?: return null
            val attemptToken = parts.getOrNull(1)
            val attempt = if (attemptToken != null && attemptToken.startsWith("attempt")) {
                attemptToken.removePrefix("attempt").toIntOrNull()
            } else {
                null
            }
            return ParsedPhotoMeta(timestampMillis = ts, attemptNumber = attempt)
        }

        if (fileName.startsWith(LEGACY_FILE_PREFIX)) {
            val core = fileName.removePrefix(LEGACY_FILE_PREFIX).substringBeforeLast(".")
            val parts = core.split("_")
            if (parts.size < 2) return null
            val dateTimeToken = "${parts[0]}_${parts[1]}"
            val ts = runCatching { legacyFormat.parse(dateTimeToken)?.time }.getOrNull() ?: return null
            return ParsedPhotoMeta(timestampMillis = ts, attemptNumber = null)
        }

        return null
    }

    private fun shortUuid(): String = UUID.randomUUID().toString().replace("-", "").take(6)
}
