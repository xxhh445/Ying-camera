package com.lin.filmcam.album

import androidx.room.Dao
import androidx.room.Delete
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Update

/**
 * v1.36.0 相册：Photo 表的读写。
 *
 * 全部是同步方法——调用方保证在后台线程跑（拍照在 ImageSaver 的写线程，
 * 相册页在自己的后台线程），不在主线程碰数据库。
 */
@Dao
interface PhotoDao {

    /** 全部照片，按拍摄时间倒序（最新在前）。 */
    @Query("SELECT * FROM photos ORDER BY takenAt DESC")
    fun getAll(): List<Photo>

    @Query("SELECT * FROM photos WHERE id = :id")
    fun getById(id: Long): Photo?

    /** 最新的一张（左下角缩略图用）。 */
    @Query("SELECT * FROM photos ORDER BY takenAt DESC LIMIT 1")
    fun getLatest(): Photo?

    @Insert
    fun insert(photo: Photo): Long

    @Update
    fun update(photo: Photo)

    @Delete
    fun delete(photo: Photo)
}
