package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [SavedReportEntity::class, ChatMessageEntity::class],
    version = 1,
    exportSchema = false
)
abstract class ReaDatabase : RoomDatabase() {
    abstract fun reaDao(): ReaDao

    companion object {
        @Volatile
        private var INSTANCE: ReaDatabase? = null

        fun getInstance(context: Context): ReaDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    ReaDatabase::class.java,
                    "rea_mobile_local.db"
                ).build().also { INSTANCE = it }
            }
        }
    }
}
