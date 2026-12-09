package com.lin.filmcam.album

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * v1.36.0 相册：照片记录（方案第二节）。
 *
 * 文件是本体，数据库只是目录：成片和底片都存在相册目录里，
 * 这里只记元数据（路径、拍摄信息、当时用的相机和调色盘、收藏/导出状态）。
 * origFilePath 为空 = 没留底片（「保留原始照片」开关关时拍的），
 * 这样的照片以后换不了滤镜（v2）。
 * editRecipe 预留给 v2 的编辑（二次换滤镜/相框只改配方，不动底片）。
 */
@Entity(tableName = "photos")
data class Photo(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0,
    /** 成片文件名（如 IMG_20261129_133501_K2000.jpg）。 */
    val fileName: String,
    /** 成片绝对路径。 */
    val filePath: String,
    /** 底片文件名（可空，没留底片时为空）。 */
    val origFileName: String? = null,
    /** 底片绝对路径（可空）。 */
    val origFilePath: String? = null,
    /** 拍摄时间（毫秒）。 */
    val takenAt: Long,
    /** 当时用的相机 id（如 K2000；原画模式是 "original"）。 */
    val cameraId: String,
    /** 当时用的相机代号（显示用，如 K2000 / 原画）。 */
    val cameraCode: String,
    /** 焦段（mm）。 */
    val focalLengthMm: Int,
    /** 成片像素宽 / 高。 */
    val width: Int,
    val height: Int,
    /** 成片文件大小（字节）。 */
    val fileSize: Long,
    /** 当时调色盘的色调 / 色彩 / 强度（以后换滤镜的起点）。 */
    val paletteTone: Float = 0f,
    val paletteColor: Float = 0f,
    val paletteIntensity: Float = 100f,
    /** 当时调色盘的风格 id（如 dramatic）。 */
    val paletteStyleId: String = "standard",
    /** 当时叠加的相机 id（可空，没叠加时为空）。 */
    val overlayCameraId: String? = null,
    /** 是否收藏。 */
    val isFavorite: Boolean = false,
    /** 是否已导出到系统相册。 */
    val isExported: Boolean = false,
    /** 导出后在系统相册里的 Uri（字符串）。 */
    val exportedUri: String? = null,
    /** 编辑配方 JSON（v2 预留）。 */
    val editRecipe: String? = null,
)
