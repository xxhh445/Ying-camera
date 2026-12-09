package com.lin.filmcam.album

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

/**
 * v1.36.0 相册数据库：只有一张 photos 表。首版 version 1，不用 migration。
 */
@Database(entities = [Photo::class], version = 1, exportSchema = false)
abstract class AlbumDatabase : RoomDatabase() {
    abstract fun photoDao(): PhotoDao

    companion object {
        @Volatile
        private var INSTANCE: AlbumDatabase? = null

        fun get(context: Context): AlbumDatabase =
            INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AlbumDatabase::class.java,
                    "album.db",
                ).build().also { INSTANCE = it }
            }
    }
}
