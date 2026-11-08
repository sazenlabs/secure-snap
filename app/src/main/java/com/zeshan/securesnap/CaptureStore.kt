package com.zeshan.securesnap

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Size
import androidx.core.content.FileProvider
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Saves captures either in the shared gallery (visible to gallery apps) or in app-private
 * storage (only Secure Snap can read it, and no media permission is involved).
 */
object CaptureStore {

    enum class Mode { Gallery, App }

    data class Item(val uri: Uri, val name: String, val date: Long)

    data class Saved(val uri: Uri, val name: String, val bytes: Long)

    private const val PREFS = "settings"
    private const val KEY_MODE = "capture_storage"
    private const val FOLDER = "captures"
    private const val AUTHORITY_SUFFIX = ".files"

    fun mode(context: Context): Mode =
        if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_MODE, null) == "app") {
            Mode.App
        } else {
            Mode.Gallery
        }

    fun setMode(context: Context, mode: Mode) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_MODE, if (mode == Mode.App) "app" else "gallery")
            .apply()
    }

    fun locationLabel(context: Context): String =
        if (mode(context) == Mode.App) {
            context.getString(R.string.location_app)
        } else {
            context.getString(R.string.location_gallery)
        }

    /** Writes a PNG and returns its URI; deletes the file/row and rethrows if the result is empty. */
    fun save(context: Context, write: (OutputStream) -> Long): Saved {
        val stamp = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())
        val name = "Secure_$stamp.png"
        return if (mode(context) == Mode.App) {
            savePrivate(context, name, write)
        } else {
            saveGallery(context, name, write)
        }
    }

    private fun saveGallery(context: Context, name: String, write: (OutputStream) -> Long): Saved {
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Screenshots")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException(context.getString(R.string.error_create_file))
        try {
            val bytes = resolver.openOutputStream(uri)?.use(write)
                ?: throw IllegalStateException(context.getString(R.string.error_open_file))
            if (!isPng(context, uri, bytes)) throw IllegalStateException(context.getString(R.string.error_empty_capture))
            resolver.update(uri, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            return Saved(uri, name, bytes)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun savePrivate(context: Context, name: String, write: (OutputStream) -> Long): Saved {
        val dir = File(context.filesDir, FOLDER).apply { mkdirs() }
        val file = File(dir, name)
        try {
            val bytes = file.outputStream().use(write)
            if (!isPng(file)) throw IllegalStateException(context.getString(R.string.error_empty_capture))
            val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
            return Saved(uri, name, bytes)
        } catch (e: Exception) {
            file.delete()
            throw e
        }
    }

    /** Both locations, newest first, so switching the save location does not hide old captures. */
    fun list(context: Context): List<Item> =
        (galleryItems(context) + privateItems(context)).sortedByDescending { it.date }

    private fun galleryItems(context: Context): List<Item> {
        val items = mutableListOf<Item>()
        val projection = arrayOf(
            MediaStore.Images.Media._ID,
            MediaStore.Images.Media.DISPLAY_NAME,
            MediaStore.Images.Media.DATE_ADDED,
        )
        runCatching {
            context.contentResolver.query(
                MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?",
                arrayOf("Secure_%"),
                "${MediaStore.Images.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Images.Media.DATE_ADDED)
                while (cursor.moveToNext()) {
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idCol),
                    )
                    items += Item(uri, cursor.getString(nameCol), cursor.getLong(dateCol) * 1000)
                }
            }
        }
        return items
    }

    private fun privateItems(context: Context): List<Item> {
        val dir = File(context.filesDir, FOLDER)
        val files = dir.listFiles { file -> file.isFile && file.name.startsWith("Secure_") }
            ?: return emptyList()
        return files.map {
            Item(
                FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, it),
                it.name,
                it.lastModified(),
            )
        }
    }

    fun delete(context: Context, uri: Uri): Boolean = runCatching {
        if (uri.authority == MediaStore.AUTHORITY) {
            context.contentResolver.delete(uri, null, null) > 0
        } else {
            privateFile(context, uri)?.delete() == true
        }
    }.getOrDefault(false)

    fun isGallery(uri: Uri): Boolean = uri.authority == MediaStore.AUTHORITY

    /** Full-resolution (or screen-sized) decode for the viewer; thumbnails stay small. */
    fun fullImage(context: Context, uri: Uri): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= 1600) sample *= 2
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()

    /** Copies an app-private capture into the shared gallery and removes the private original. */
    fun moveToGallery(context: Context, item: Item): Boolean {
        if (isGallery(item.uri)) return false
        val resolver = context.contentResolver
        val values = ContentValues().apply {
            put(MediaStore.Images.Media.DISPLAY_NAME, item.name)
            put(MediaStore.Images.Media.MIME_TYPE, "image/png")
            put(MediaStore.Images.Media.RELATIVE_PATH, Environment.DIRECTORY_PICTURES + "/Screenshots")
            put(MediaStore.Images.Media.IS_PENDING, 1)
        }
        val target = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values) ?: return false
        return try {
            var bytes = 0L
            resolver.openInputStream(item.uri)?.use { input ->
                resolver.openOutputStream(target)?.use { output -> bytes = input.copyTo(output) }
            } ?: throw IllegalStateException(context.getString(R.string.error_open_file))
            if (!isPng(context, target, bytes)) {
                throw IllegalStateException(context.getString(R.string.error_empty_capture))
            }
            resolver.update(target, ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }, null, null)
            delete(context, item.uri)
            true
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            false
        }
    }

    fun thumbnail(context: Context, uri: Uri, width: Int, height: Int): Bitmap? =
        runCatching { context.contentResolver.loadThumbnail(uri, Size(width, height), null) }
            .getOrElse { decodeSampled(context, uri, width, height) }

    private fun decodeSampled(context: Context, uri: Uri, width: Int, height: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= width && bounds.outHeight / (sample * 2) >= height) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, options) }
    }.getOrNull()

    private fun privateFile(context: Context, uri: Uri): File? {
        val name = uri.lastPathSegment ?: return null
        return File(File(context.filesDir, FOLDER), name)
    }

    private fun isPng(context: Context, uri: Uri, bytes: Long): Boolean {
        if (bytes < PNG_MAGIC.size) return false
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input -> hasPngMagic(input) } ?: false
        }.getOrDefault(false)
    }

    private fun isPng(file: File): Boolean =
        file.length() >= PNG_MAGIC.size && runCatching {
            file.inputStream().use { hasPngMagic(it) }
        }.getOrDefault(false)

    private fun hasPngMagic(input: InputStream): Boolean {
        val header = ByteArray(PNG_MAGIC.size)
        var read = 0
        while (read < header.size) {
            val n = input.read(header, read, header.size - read)
            if (n <= 0) return false
            read += n
        }
        return header.contentEquals(PNG_MAGIC)
    }

    private val PNG_MAGIC = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
    )
}
