package com.zeshan.securesnap

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.util.LruCache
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

    /** [durationMs] is set for videos only, and can still be null for one the gallery has not read yet. */
    data class Item(
        val uri: Uri,
        val name: String,
        val date: Long,
        val isVideo: Boolean = false,
        val durationMs: Long? = null,
    )

    data class Saved(val uri: Uri, val name: String, val bytes: Long)

    private const val PREFS = "settings"
    private const val KEY_MODE = "capture_storage"
    private const val FOLDER = "captures"
    private const val AUTHORITY_SUFFIX = ".files"
    private const val VIDEO_SUFFIX = ".mp4"
    private val VIDEO_PATH = Environment.DIRECTORY_MOVIES + "/Secure Snap"

    /** Durations of private videos by name and size, so listing does not reopen every file. 0 = unfinished. */
    private val durations = LruCache<String, Long>(500)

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

    fun videoLocationLabel(context: Context): String = context.getString(
        if (mode(context) == Mode.App) R.string.location_app else R.string.location_gallery_video,
    )

    /** Writes a PNG and returns its URI; deletes the file/row and rethrows if the result is empty. */
    fun save(context: Context, write: (OutputStream) -> Long): Saved {
        val name = "Secure_${stamp()}.png"
        return if (mode(context) == Mode.App) {
            savePrivate(context, name, write)
        } else {
            saveGallery(context, name, write)
        }
    }

    private fun stamp(): String = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US).format(Date())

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

    /**
     * A new, still hidden MP4 in the chosen location. [descriptor] is open for reading and writing and
     * seekable; the caller closes it. Then call exactly one of [finish] and [discard].
     */
    class PendingVideo(
        val name: String,
        val descriptor: ParcelFileDescriptor,
        private val onFinish: () -> Saved,
        private val onDiscard: () -> Unit,
    ) {
        /** Makes the video visible. Throws, after deleting it, when the file is not a finished MP4. */
        fun finish(): Saved = onFinish()
        fun discard() = onDiscard()
    }

    fun newVideo(context: Context): PendingVideo {
        val app = context.applicationContext
        deleteUnfinishedVideos(app)
        val name = "Secure_${stamp()}$VIDEO_SUFFIX"
        return if (mode(app) == Mode.App) newPrivateVideo(app, name) else newGalleryVideo(app, name)
    }

    /**
     * A recording cut off by a crash or a force-stop leaves a file that cannot play and is never listed.
     * The gallery removes its own after a week. The age check spares a file that is still being finished.
     */
    private fun deleteUnfinishedVideos(context: Context) {
        val old = System.currentTimeMillis() - 60_000
        File(context.filesDir, FOLDER)
            .listFiles { file -> file.name.startsWith("Secure_") && file.name.endsWith(VIDEO_SUFFIX) && file.lastModified() < old }
            ?.forEach { file -> if (hasIndex(file) == false) file.delete() }
    }

    /**
     * Whether an MP4 has its "moov" index, without which it cannot play; null when the file cannot be read.
     * Walks the boxes itself, so a hiccup in Android's media service can never delete a good video.
     */
    private fun hasIndex(file: File): Boolean? = runCatching {
        java.io.RandomAccessFile(file, "r").use { input ->
            var at = 0L
            val name = ByteArray(4)
            while (at + 8 <= input.length()) {
                input.seek(at)
                var size = input.readInt().toLong() and 0xFFFFFFFFL
                input.readFully(name)
                if (String(name, Charsets.US_ASCII) == "moov") return@use true
                if (size == 1L) size = input.readLong()
                if (size < 8) break
                at += size
            }
            false
        }
    }.getOrNull()

    private fun newGalleryVideo(context: Context, name: String): PendingVideo {
        val values = ContentValues().apply {
            put(MediaStore.Video.Media.DISPLAY_NAME, name)
            put(MediaStore.Video.Media.MIME_TYPE, "video/mp4")
            put(MediaStore.Video.Media.RELATIVE_PATH, VIDEO_PATH)
            put(MediaStore.Video.Media.IS_PENDING, 1)
        }
        val resolver = context.contentResolver
        val uri = resolver.insert(MediaStore.Video.Media.EXTERNAL_CONTENT_URI, values)
            ?: throw IllegalStateException(context.getString(R.string.error_create_video))
        val descriptor = try {
            resolver.openFileDescriptor(uri, "rw")
                ?: throw IllegalStateException(context.getString(R.string.error_create_video))
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
        return PendingVideo(
            name,
            descriptor,
            onFinish = {
                try {
                    if (videoDuration(context, uri) == null) {
                        throw IllegalStateException(context.getString(R.string.error_unfinished_video))
                    }
                    val bytes = resolver.openFileDescriptor(uri, "r")?.use { it.statSize } ?: 0L
                    val published = ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }
                    check(resolver.update(uri, published, null, null) > 0) {
                        context.getString(R.string.error_unfinished_video)
                    }
                    Saved(uri, name, bytes)
                } catch (e: Exception) {
                    resolver.delete(uri, null, null)
                    throw e
                }
            },
            onDiscard = { runCatching { resolver.delete(uri, null, null) } },
        )
    }

    private fun newPrivateVideo(context: Context, name: String): PendingVideo {
        val dir = File(context.filesDir, FOLDER).apply { mkdirs() }
        val file = File(dir, name)
        val descriptor = ParcelFileDescriptor.open(
            file,
            ParcelFileDescriptor.MODE_READ_WRITE or ParcelFileDescriptor.MODE_CREATE,
        )
        return PendingVideo(
            name,
            descriptor,
            onFinish = {
                try {
                    val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, file)
                    if (videoDuration(context, uri) == null) {
                        throw IllegalStateException(context.getString(R.string.error_unfinished_video))
                    }
                    Saved(uri, name, file.length())
                } catch (e: Exception) {
                    file.delete()
                    throw e
                }
            },
            onDiscard = { file.delete() },
        )
    }

    /** Length in milliseconds, or null when this is not a finished video. */
    private fun videoDuration(context: Context, uri: Uri): Long? = withRetriever(context, uri) {
        it.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { ms -> ms > 0 }
    }

    private fun <T> withRetriever(context: Context, uri: Uri, block: (MediaMetadataRetriever) -> T?): T? {
        val retriever = MediaMetadataRetriever()
        return try {
            retriever.setDataSource(context, uri)
            block(retriever)
        } catch (e: Exception) {
            null
        } finally {
            runCatching { retriever.release() }
        }
    }

    fun isVideo(uri: Uri): Boolean =
        if (isGallery(uri)) {
            "video" in uri.pathSegments
        } else {
            uri.lastPathSegment?.endsWith(VIDEO_SUFFIX) == true
        }

    fun mimeType(uri: Uri): String = if (isVideo(uri)) "video/mp4" else "image/png"

    /** Both locations, newest first, so switching the save location does not hide old captures. */
    fun list(context: Context): List<Item> =
        (galleryItems(context) + galleryVideos(context) + privateItems(context)).sortedByDescending { it.date }

    private fun galleryVideos(context: Context): List<Item> {
        val items = mutableListOf<Item>()
        val projection = arrayOf(
            MediaStore.Video.Media._ID,
            MediaStore.Video.Media.DISPLAY_NAME,
            MediaStore.Video.Media.DATE_ADDED,
            MediaStore.Video.Media.DURATION,
        )
        runCatching {
            context.contentResolver.query(
                MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                projection,
                "${MediaStore.Video.Media.DISPLAY_NAME} LIKE ?",
                arrayOf("Secure_%"),
                "${MediaStore.Video.Media.DATE_ADDED} DESC",
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media._ID)
                val nameCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DISPLAY_NAME)
                val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DATE_ADDED)
                val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Video.Media.DURATION)
                while (cursor.moveToNext()) {
                    val uri = ContentUris.withAppendedId(
                        MediaStore.Video.Media.EXTERNAL_CONTENT_URI,
                        cursor.getLong(idCol),
                    )
                    items += Item(
                        uri,
                        cursor.getString(nameCol),
                        cursor.getLong(dateCol) * 1000,
                        isVideo = true,
                        durationMs = cursor.getLong(durationCol).takeIf { it > 0 },
                    )
                }
            }
        }
        return items
    }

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
        return files.mapNotNull {
            val uri = FileProvider.getUriForFile(context, context.packageName + AUTHORITY_SUFFIX, it)
            if (!it.name.endsWith(VIDEO_SUFFIX)) return@mapNotNull Item(uri, it.name, it.lastModified())
            // A video still being recorded has no duration yet, so it stays out of the list.
            val key = "${it.name}/${it.length()}"
            val duration = durations.get(key)
                ?: (videoDuration(context, uri) ?: 0L).also { ms -> durations.put(key, ms) }
            if (duration <= 0) null else Item(uri, it.name, it.lastModified(), isVideo = true, durationMs = duration)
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
            put(MediaStore.MediaColumns.DISPLAY_NAME, item.name)
            put(MediaStore.MediaColumns.MIME_TYPE, mimeType(item.uri))
            put(
                MediaStore.MediaColumns.RELATIVE_PATH,
                if (item.isVideo) VIDEO_PATH else Environment.DIRECTORY_PICTURES + "/Screenshots",
            )
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val collection = if (item.isVideo) {
            MediaStore.Video.Media.EXTERNAL_CONTENT_URI
        } else {
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        val target = resolver.insert(collection, values) ?: return false
        return try {
            var bytes = 0L
            resolver.openInputStream(item.uri)?.use { input ->
                resolver.openOutputStream(target)?.use { output -> bytes = input.copyTo(output) }
            } ?: throw IllegalStateException(context.getString(R.string.error_open_file))
            val complete = if (item.isVideo) videoDuration(context, target) != null else isPng(context, target, bytes)
            if (!complete) throw IllegalStateException(context.getString(R.string.error_empty_capture))
            resolver.update(target, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            delete(context, item.uri)
            true
        } catch (e: Exception) {
            resolver.delete(target, null, null)
            false
        }
    }

    fun thumbnail(context: Context, uri: Uri, width: Int, height: Int): Bitmap? =
        if (isVideo(uri) && !isGallery(uri)) {
            videoFrame(context, uri, width, height)
        } else {
            runCatching { context.contentResolver.loadThumbnail(uri, Size(width, height), null) }
                .getOrElse {
                    if (isVideo(uri)) videoFrame(context, uri, width, height)
                    else decodeSampled(context, uri, width, height)
                }
        }

    /** The first frame, scaled to fit inside [width] x [height]. */
    fun videoFrame(context: Context, uri: Uri, width: Int, height: Int): Bitmap? = withRetriever(context, uri) {
        it.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, width, height)
    }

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
