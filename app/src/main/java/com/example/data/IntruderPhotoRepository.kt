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
)

/**
 * Manages app-private JPEG storage (`filesDir/intruder_photos/IMG_yyyyMMdd_HHmmss.jpg`)
 * with an automatic `.nomedia` marker file so captures remain hidden from public gallery apps.
 */
object IntruderPhotoRepository {

    private const val VAULT_DIR_NAME = "intruder_photos"
    private const val NOMEDIA_FILE_NAME = ".nomedia"
    private const val FILE_PREFIX = "IMG_"
    private const val FILE_EXT = ".jpg"

    private val _captureCompletedEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val captureCompletedEvents: SharedFlow<String> = _captureCompletedEvents.asSharedFlow()

    private val _captureErrorEvents = MutableSharedFlow<String>(extraBufferCapacity = 8)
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
     */
    fun getVaultDirectory(context: Context): File {
        val dir = File(context.applicationContext.filesDir, VAULT_DIR_NAME)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val nomedia = File(dir, NOMEDIA_FILE_NAME)
        if (!nomedia.exists()) {
            runCatching { nomedia.createNewFile() }
        }
        return dir
    }

    fun isNomediaPresent(context: Context): Boolean {
        val dir = getVaultDirectory(context)
        return File(dir, NOMEDIA_FILE_NAME).exists()
    }

    /**
     * Creates a unique timestamped output file formatted as `IMG_yyyyMMdd_HHmmss.jpg`.
     */
    fun createOutputFile(context: Context, timestampMs: Long = System.currentTimeMillis()): File {
        val dir = getVaultDirectory(context)
        val formatter = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)
        val baseName = "$FILE_PREFIX${formatter.format(Date(timestampMs))}"
        var candidate = File(dir, "$baseName$FILE_EXT")
        var counter = 1
        while (candidate.exists()) {
            candidate = File(dir, "${baseName}_$counter$FILE_EXT")
            counter++
        }
        return candidate
    }

    fun getShareUri(context: Context, photo: IntruderPhoto): Uri =
        FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            photo.file
        )

    /**
     * Loads all valid intruder selfies sorted newest-first, formatted as `dd.MM.yyyy • HH:mm:ss`.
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
        val fileNameFormat = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US)

        files.map { file ->
            val parsedTs = parseTimestampFromFileName(file.name, fileNameFormat)
                ?: file.lastModified()
            val date = Date(parsedTs)
            IntruderPhoto(
                file = file,
                fileName = file.name,
                timestampMillis = parsedTs,
                formattedDateTime = exactFormat.format(date),
                formattedTimeShort = shortFormat.format(date),
                fileSizeKb = (file.length() / 1024L).coerceAtLeast(1L),
            )
        }.sortedByDescending { it.timestampMillis }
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

    private fun parseTimestampFromFileName(fileName: String, format: SimpleDateFormat): Long? {
        if (!fileName.startsWith(FILE_PREFIX)) return null
        val core = fileName.removePrefix(FILE_PREFIX).substringBefore(".")
        val parts = core.split("_")
        if (parts.size < 2) return null
        val dateTimeToken = "${parts[0]}_${parts[1]}"
        return runCatching { format.parse(dateTimeToken)?.time }.getOrNull()
    }
}
