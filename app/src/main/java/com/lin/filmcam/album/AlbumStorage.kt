package com.lin.filmcam.album

import android.content.Context
import android.os.Environment
import java.io.File

/**
 * v1.36.0 相册存储位置：应用专属外部存储 Pictures/影/。
 *
 * 系统相册看不到这里，「先存相机相册」才成立；不用申请存储权限。
 * 代价：卸载应用会删除未导出的照片（相册里首次打开会提示）。
 * getExternalFilesDir 拿不到时回退到内部存储 filesDir/影/。
 */
object AlbumStorage {
    const val ALBUM_DIR_NAME = "影"

    /** 相册目录（不存在就建）。 */
    fun albumDir(context: Context): File {
        val ext = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
        val base = ext ?: context.filesDir
        return File(base, ALBUM_DIR_NAME).apply { if (!exists()) mkdirs() }
    }
}
