package com.lin.filmcam.album

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.webkit.MimeTypeMap
import java.io.File
import java.io.FileInputStream

/**
 * v1.36.0 相册仓库：数据库 + 文件操作的统一入口。
 *
 * 全部是同步方法——调用方保证在后台线程跑（拍照在 ImageSaver 的写线程，
 * 相册页在自己的后台线程），不在主线程碰数据库和文件。
 * 文件是本体，数据库只是目录：文件没了就删记录（自愈），记录没了文件不管。
 */
object AlbumRepository {

    private const val TAG = "AlbumRepository"

    /** 导出到系统相册的位置：Pictures/影。 */
    const val EXPORT_RELATIVE_PATH = "Pictures/影/"

    /** 拍照成功后记一笔（ImageSaver 的写线程上跑）。 */
    fun record(context: Context, photo: Photo): Long {
        return try {
            AlbumDatabase.get(context).photoDao().insert(photo)
        } catch (e: Exception) {
            Log.w(TAG, "failed to record photo in album", e)
            -1L
        }
    }

    /** 全部照片（倒序），顺带自愈：文件没了的记录清掉。 */
    fun allPhotos(context: Context): List<Photo> {
        val dao = AlbumDatabase.get(context).photoDao()
        val all = dao.getAll()
        var healed = false
        val kept = all.filter { photo ->
            val exists = File(photo.filePath).exists()
            if (!exists) {
                try {
                    dao.delete(photo)
                    healed = true
                } catch (e: Exception) {
                    Log.w(TAG, "failed to delete stale photo record ${photo.id}", e)
                }
            }
            exists
        }
        if (healed) Log.i(TAG, "self-healed album index: dropped missing files")
        return kept
    }

    /** 最新的一张（左下角缩略图用）。 */
    fun latestPhoto(context: Context): Photo? {
        val latest = AlbumDatabase.get(context).photoDao().getLatest() ?: return null
        return if (File(latest.filePath).exists()) latest else null
    }

    fun updatePhoto(context: Context, photo: Photo) {
        AlbumDatabase.get(context).photoDao().update(photo)
    }

    /**
     * 删除一张照片：成片 + 底片 + 数据库记录都删。
     * 已经导出到系统相册的那份不动（调用方 toast 告诉用户）。
     */
    fun deletePhoto(context: Context, photo: Photo) {
        File(photo.filePath).delete()
        photo.origFilePath?.let { File(it).delete() }
        AlbumDatabase.get(context).photoDao().delete(photo)
        ThumbnailLoader.evict(photo.filePath)
    }

    /**
     * 导出到系统相册（MediaStore，Pictures/影），EXIF 原样保留。
     * v1.38.0：配方里有相框时，先把框烤进 JPEG 再写（解码 → 画框 → 编码 +
     * EXIF 保留）；没框时和原来一样整文件复制；画框失败时回落到直接复制，
     * 不让导出失败。重复导出覆盖：先删掉同名的旧导出，再写新的。
     * 成功返回导出的 Uri（并把 isExported 写进数据库），失败返回 null。
     */
    fun exportPhoto(context: Context, photo: Photo): Uri? {
        val src = File(photo.filePath)
        if (!src.exists()) return null
        // 有相框 = 先烤一份带框的 JPEG 字节；没框 = 直接复制原文件。
        val frameId = EditRecipe.frameId(photo.editRecipe)
        val framedBytes = if (FrameRenderer.isNone(frameId)) {
            null
        } else {
            AlbumRefilter.framedExportBytes(context, photo, frameId)
        }
        val resolver = context.contentResolver
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI
        }
        // 重复导出覆盖：先删同名旧导出
        try {
            val selection = "${MediaStore.MediaColumns.DISPLAY_NAME}=? AND " +
                "${MediaStore.MediaColumns.RELATIVE_PATH}=?"
            val args = arrayOf(photo.fileName, EXPORT_RELATIVE_PATH)
            resolver.query(
                collection,
                arrayOf(MediaStore.MediaColumns._ID),
                selection, args, null,
            )?.use { cursor ->
                while (cursor.moveToNext()) {
                    val id = cursor.getLong(0)
                    resolver.delete(ContentUris.withAppendedId(collection, id), null, null)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "failed to remove previous export of ${photo.fileName}", e)
        }
        val mime = MimeTypeMap.getSingleton()
            .getMimeTypeFromExtension(src.extension) ?: "image/jpeg"
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, photo.fileName)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, EXPORT_RELATIVE_PATH)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = resolver.insert(collection, values) ?: return null
        try {
            resolver.openOutputStream(uri)?.use { out ->
                if (framedBytes != null) {
                    out.write(framedBytes)
                } else {
                    FileInputStream(src).use { it.copyTo(out) }
                }
            } ?: run {
                resolver.delete(uri, null, null)
                return null
            }
            val done = ContentValues().apply {
                put(MediaStore.MediaColumns.IS_PENDING, 0)
            }
            resolver.update(uri, done, null, null)
        } catch (e: Exception) {
            Log.w(TAG, "failed to export ${photo.fileName}", e)
            try {
                resolver.delete(uri, null, null)
            } catch (_: Exception) {
            }
            return null
        }
        updatePhoto(context, photo.copy(isExported = true, exportedUri = uri.toString()))
        return uri
    }

    /** 相册已用空间（字节）：目录里所有文件加起来（成片 + 底片）。 */
    fun usedSpaceBytes(context: Context): Long {
        val dir = AlbumStorage.albumDir(context)
        val files = dir.listFiles() ?: return 0L
        var total = 0L
        for (file in files) {
            if (file.isFile) total += file.length()
        }
        return total
    }
}
