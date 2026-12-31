package com.sahl.tasks

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.database.Cursor
import android.database.MatrixCursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import android.os.Build
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import android.util.LruCache
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Pure-platform image attachment storage for tasks.
 *
 * Attached images are decoded with EXIF orientation respected, resized to at most [MAX_DIM] px on
 * the longest edge, compressed as JPEG ([JPEG_QUALITY]), and stored inside app-private internal
 * storage (`filesDir/task_images/<uuid>.jpg`). Only validated filenames are stored on [Task.imagePaths].
 */
object TaskImages {
    const val DIR_NAME = "task_images"
    const val CAMERA_DIR_NAME = "task_images_tmp"
    const val MAX_DIM = 1920
    const val JPEG_QUALITY = 85
    const val MAX_IMAGES_PER_TASK = 12
    const val PROVIDER_SUFFIX = ".taskimages"
    const val SAHL_CAMERA_PACKAGE = "com.sahl.camera"

    private val SAFE_NAME_RE = Regex("^[A-Za-z0-9][A-Za-z0-9._-]{0,120}$")

    // Small in-memory thumbnail cache (~6 MB) for fast task list scrolling.
    private val thumbCache = object : LruCache<String, Bitmap>(6 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    fun isSafeFileName(name: String): Boolean = ImageNames.isSafe(name)

    fun sanitizeNames(names: Collection<String>): List<String> = ImageNames.sanitize(names)

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    fun cameraTempDir(context: Context): File = File(context.cacheDir, CAMERA_DIR_NAME).apply { mkdirs() }

    fun fileFor(context: Context, fileName: String): File? {
        if (!isSafeFileName(fileName)) return null
        val root = dir(context).canonicalFile
        val target = File(root, fileName).canonicalFile
        return if (target.parentFile == root) target else null
    }

    fun exists(context: Context, fileName: String): Boolean = fileFor(context, fileName)?.isFile == true

    fun shareUri(context: Context, fileName: String): Uri =
        Uri.parse("content://${context.packageName}$PROVIDER_SUFFIX/img/$fileName")

    fun createTempCameraTarget(context: Context): Pair<File, Uri> {
        val name = "capture_${UUID.randomUUID()}.jpg"
        val file = File(cameraTempDir(context), name)
        file.parentFile?.mkdirs()
        if (!file.exists()) file.createNewFile()
        val uri = Uri.parse("content://${context.packageName}$PROVIDER_SUFFIX/tmp/$name")
        return file to uri
    }

    fun importAndDeleteTemp(context: Context, tempFile: File): String? {
        return try {
            if (!tempFile.isFile || tempFile.length() == 0L) null
            else importFromFile(context, tempFile)
        } finally {
            runCatching { tempFile.delete() }
        }
    }

    fun importFromUri(context: Context, uri: Uri): String? {
        val tmpFile = File(cameraTempDir(context), "import_${UUID.randomUUID()}.tmp")
        return try {
            val resolver = context.contentResolver
            val input = resolver.openInputStream(uri)
                ?: resolver.openAssetFileDescriptor(uri, "r")?.use { it.createInputStream() }
            if (input == null) {
                Log.w("SahlTasks", "Failed to open stream for task image URI: $uri")
                return null
            }
            input.use { src ->
                FileOutputStream(tmpFile).use { dst ->
                    src.copyTo(dst)
                }
            }
            if (!tmpFile.isFile || tmpFile.length() == 0L) null
            else importFromFile(context, tmpFile)
        } catch (t: Throwable) {
            Log.w("SahlTasks", "Failed to import task image from URI", t)
            null
        } finally {
            runCatching { tmpFile.delete() }
        }
    }

    fun importFromFile(context: Context, source: File): String? = runCatching {
        if (!source.isFile || source.length() == 0L) return@runCatching null

        if (Build.VERSION.SDK_INT >= 28) {
            val decoded = runCatching {
                val imgSource = ImageDecoder.createSource(source)
                ImageDecoder.decodeBitmap(imgSource) { decoder, info, _ ->
                    decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                    val w = info.size.width
                    val h = info.size.height
                    val longest = max(w, h)
                    if (longest > MAX_DIM && longest > 0) {
                        val ratio = MAX_DIM.toFloat() / longest.toFloat()
                        val targetW = (w * ratio).roundToInt().coerceAtLeast(1)
                        val targetH = (h * ratio).roundToInt().coerceAtLeast(1)
                        decoder.setTargetSize(targetW, targetH)
                    }
                }
            }.getOrNull()
            if (decoded != null) {
                return@runCatching saveNormalizedBitmap(context, decoded, ExifInterface.ORIENTATION_NORMAL)
            }
        }

        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(source.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null

        val decodeOpts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, MAX_DIM)
        }
        val decoded = BitmapFactory.decodeFile(source.absolutePath, decodeOpts) ?: return@runCatching null
        val orientation = runCatching {
            ExifInterface(source.absolutePath).getAttributeInt(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_NORMAL)
        }.getOrDefault(ExifInterface.ORIENTATION_NORMAL)

        saveNormalizedBitmap(context, decoded, orientation)
    }.onFailure {
        Log.w("SahlTasks", "Failed to import task image from file", it)
    }.getOrNull()

    fun importBitmap(context: Context, bitmap: Bitmap): String? = runCatching {
        if (bitmap.isRecycled) return@runCatching null
        val copy = bitmap.copy(bitmap.config ?: Bitmap.Config.ARGB_8888, false) ?: return@runCatching null
        saveNormalizedBitmap(context, copy, ExifInterface.ORIENTATION_NORMAL)
    }.onFailure {
        Log.w("SahlTasks", "Failed to import task image from bitmap", it)
    }.getOrNull()

    private fun saveNormalizedBitmap(context: Context, decoded: Bitmap, orientation: Int): String? {
        var working = applyExifOrientation(decoded, orientation)
        val scaled = scaleDownIfNeeded(working, MAX_DIM)
        if (scaled !== working) {
            if (working !== decoded) working.recycle()
            working = scaled
        }
        val fileName = "${UUID.randomUUID()}.jpg"
        val dest = fileFor(context, fileName) ?: run {
            working.recycle()
            if (working !== decoded) decoded.recycle()
            return null
        }
        val tmp = File(dest.parentFile, "$fileName.tmp")
        try {
            FileOutputStream(tmp).use { out ->
                check(working.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, out)) { "JPEG compress failed" }
            }
            if (!tmp.renameTo(dest)) {
                tmp.copyTo(dest, overwrite = true)
                tmp.delete()
            }
            return fileName
        } catch (t: Throwable) {
            runCatching { tmp.delete() }
            runCatching { dest.delete() }
            Log.w("SahlTasks", "Failed to write task image", t)
            return null
        } finally {
            if (working !== decoded) runCatching { working.recycle() }
            runCatching { decoded.recycle() }
        }
    }

    fun copyFile(context: Context, fileName: String): String? = runCatching {
        val src = fileFor(context, fileName)?.takeIf { it.isFile } ?: return@runCatching null
        val newName = "${UUID.randomUUID()}.jpg"
        val dst = fileFor(context, newName) ?: return@runCatching null
        src.copyTo(dst, overwrite = true)
        newName
    }.getOrNull()

    /** Deletes any file in [candidates] that is NOT in [referenced]. */
    fun deleteUnreferenced(context: Context, candidates: Collection<String>, referenced: Set<String>) {
        val safeRef = referenced.filter { isSafeFileName(it) }.toSet()
        for (name in candidates) {
            if (!isSafeFileName(name) || name in safeRef) continue
            fileFor(context, name)?.let { f ->
                if (f.isFile) runCatching { f.delete() }
            }
            evictCache(name)
        }
    }

    fun evictCache(fileName: String) {
        val prefix = "$fileName@"
        val snapshot = thumbCache.snapshot().keys
        for (k in snapshot) {
            if (k.startsWith(prefix)) thumbCache.remove(k)
        }
    }

    fun getCachedThumbnail(fileName: String, reqPx: Int): Bitmap? =
        thumbCache.get("$fileName@$reqPx")?.takeUnless { it.isRecycled }

    fun decodeThumbnail(context: Context, fileName: String, reqPx: Int): Bitmap? {
        val key = "$fileName@$reqPx"
        thumbCache.get(key)?.takeUnless { it.isRecycled }?.let { return it }
        val file = fileFor(context, fileName)?.takeIf { it.isFile } ?: return null
        val bmp = decodeScaled(file, reqPx) ?: return null
        thumbCache.put(key, bmp)
        return bmp
    }

    fun decodeFull(context: Context, fileName: String, maxPx: Int = MAX_DIM): Bitmap? {
        val file = fileFor(context, fileName)?.takeIf { it.isFile } ?: return null
        return decodeScaled(file, maxPx)
    }

    private fun decodeScaled(file: File, maxPx: Int): Bitmap? = runCatching {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@runCatching null
        val opts = BitmapFactory.Options().apply {
            inSampleSize = computeSampleSize(bounds.outWidth, bounds.outHeight, maxPx)
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val bmp = BitmapFactory.decodeFile(file.absolutePath, opts) ?: return@runCatching null
        val scaled = scaleDownIfNeeded(bmp, maxPx)
        if (scaled !== bmp) bmp.recycle()
        scaled
    }.getOrNull()

    internal fun computeSampleSize(width: Int, height: Int, maxDim: Int): Int {
        var sample = 1
        var longest = max(width, height)
        while (longest / 2 >= maxDim) {
            sample *= 2
            longest /= 2
        }
        return sample.coerceAtLeast(1)
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap, maxDim: Int): Bitmap {
        val w = bitmap.width
        val h = bitmap.height
        val longest = max(w, h)
        if (longest <= maxDim) return bitmap
        val ratio = maxDim.toFloat() / longest.toFloat()
        val newW = (w * ratio).roundToInt().coerceAtLeast(1)
        val newH = (h * ratio).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(bitmap, newW, newH, true)
    }

    private fun applyExifOrientation(bitmap: Bitmap, orientation: Int): Bitmap {
        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> { matrix.postRotate(90f); matrix.preScale(-1f, 1f) }
            ExifInterface.ORIENTATION_TRANSVERSE -> { matrix.postRotate(270f); matrix.preScale(-1f, 1f) }
            else -> return bitmap
        }
        return Bitmap.createBitmap(bitmap, 0, 0, bitmap.width, bitmap.height, matrix, true)
    }

    // ------------------------------------------------------------------ intent helpers

    /** Permissionless Android Photo Picker on API 33+, falling back to ACTION_OPEN_DOCUMENT / ACTION_GET_CONTENT. */
    fun launchImagePicker(activity: Activity, requestCode: Int, maxSelectable: Int) {
        val limit = maxSelectable.coerceIn(1, MAX_IMAGES_PER_TASK)
        if (Build.VERSION.SDK_INT >= 33) {
            val pickIntent = Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                type = "image/*"
                if (limit > 1) {
                    val maxAllowed = runCatching { MediaStore.getPickImagesMaxLimit() }.getOrDefault(limit)
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, minOf(limit, maxAllowed))
                }
            }
            try {
                activity.startActivityForResult(pickIntent, requestCode)
                return
            } catch (_: ActivityNotFoundException) {
                // Fall through to ACTION_OPEN_DOCUMENT.
            } catch (t: Throwable) {
                Log.w("SahlTasks", "Photo Picker launch failed", t)
            }
        }
        val docIntent = Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, limit > 1)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        try {
            activity.startActivityForResult(docIntent, requestCode)
            return
        } catch (_: ActivityNotFoundException) {
            // Fall through to ACTION_GET_CONTENT.
        } catch (t: Throwable) {
            Log.w("SahlTasks", "ACTION_OPEN_DOCUMENT launch failed", t)
        }
        val fallbackIntent = Intent(Intent.ACTION_GET_CONTENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, limit > 1)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        runCatching { activity.startActivityForResult(fallbackIntent, requestCode) }
    }

    fun extractPickerUris(data: Intent?): List<Uri> {
        if (data == null) return emptyList()
        val out = linkedSetOf<Uri>()
        data.clipData?.let { clip ->
            for (i in 0 until clip.itemCount) {
                clip.getItemAt(i)?.uri?.let { out.add(it) }
            }
        }
        data.data?.let { out.add(it) }
        return out.toList()
    }

    /**
     * Launches SahlCamera explicitly (to bypass Android 11+ implicit-intent filtering), falling
     * back to the system camera when SahlCamera is not installed, without requiring CAMERA permission.
     */
    fun launchCamera(activity: Activity, requestCode: Int): File? {
        val (file, uri) = createTempCameraTarget(activity)
        val grantFlags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION
        fun buildCaptureIntent(packageName: String?) = Intent(MediaStore.ACTION_IMAGE_CAPTURE).apply {
            if (packageName != null) setPackage(packageName)
            putExtra(MediaStore.EXTRA_OUTPUT, uri)
            clipData = ClipData.newRawUri("", uri)
            addFlags(grantFlags)
        }
        return try {
            runCatching { activity.grantUriPermission(SAHL_CAMERA_PACKAGE, uri, grantFlags) }
            activity.startActivityForResult(buildCaptureIntent(SAHL_CAMERA_PACKAGE), requestCode)
            file
        } catch (_: ActivityNotFoundException) {
            try {
                activity.startActivityForResult(buildCaptureIntent(null), requestCode)
                file
            } catch (t: Throwable) {
                runCatching { file.delete() }
                Log.w("SahlTasks", "Camera launch failed", t)
                null
            }
        } catch (t: Throwable) {
            runCatching { file.delete() }
            Log.w("SahlTasks", "Camera launch failed", t)
            null
        }
    }
}

/**
 * Private [ContentProvider] for camera capture targets (`/tmp/<name>`) and sharing attached task
 * images (`/img/<name>`). Strictly validates every filename to prevent path traversal.
 */
class TaskImageProvider : ContentProvider() {
    override fun onCreate() = true

    override fun getType(uri: Uri): String = "image/jpeg"

    private fun resolveUriFile(ctx: Context, uri: Uri): Pair<String, File>? {
        val segments = uri.pathSegments
        if (segments.size != 2) return null
        val kind = segments[0]
        val name = segments[1]
        if (!TaskImages.isSafeFileName(name)) return null
        return when (kind) {
            "img" -> TaskImages.fileFor(ctx, name)?.let { kind to it }
            "tmp" -> {
                val root = TaskImages.cameraTempDir(ctx).canonicalFile
                val file = File(root, name).canonicalFile
                if (file.parentFile == root) kind to file else null
            }
            else -> null
        }
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        val ctx = requireNotNull(context)
        val (kind, file) = resolveUriFile(ctx, uri)
            ?: throw java.io.FileNotFoundException("Invalid path")
        return when (kind) {
            "img" -> {
                if (mode != "r") throw SecurityException("Read-only image path")
                if (!file.isFile) throw java.io.FileNotFoundException()
                ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            "tmp" -> {
                file.parentFile?.mkdirs()
                val parsed = ParcelFileDescriptor.parseMode(mode)
                val pfdMode = if (mode.contains("w")) {
                    parsed or ParcelFileDescriptor.MODE_CREATE
                } else {
                    parsed
                }
                ParcelFileDescriptor.open(file, pfdMode)
            }
            else -> throw java.io.FileNotFoundException("Unknown segment")
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?,
    ): Cursor? {
        val ctx = context ?: return null
        val (_, file) = resolveUriFile(ctx, uri) ?: return null
        val cols = projection ?: arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
        val row = Array<Any?>(cols.size) { i ->
            when (cols[i]) {
                OpenableColumns.DISPLAY_NAME -> file.name
                OpenableColumns.SIZE -> if (file.exists()) file.length() else 0L
                else -> null
            }
        }
        return MatrixCursor(cols, 1).apply { addRow(row) }
    }
    override fun insert(uri: Uri, values: ContentValues?): Uri? = throw UnsupportedOperationException()
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?) = throw UnsupportedOperationException()
}
