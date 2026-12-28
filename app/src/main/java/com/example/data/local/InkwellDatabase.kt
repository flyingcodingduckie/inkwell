package com.example.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [CheckHistoryEntity::class, DictionaryWordEntity::class],
    version = 2,
    exportSchema = false
)
abstract class InkwellDatabase : RoomDatabase() {
    abstract fun inkwellDao(): InkwellDao

    companion object {
        @Volatile
        private var instance: InkwellDatabase? = null

        fun getInstance(context: Context): InkwellDatabase {
            return instance ?: synchronized(this) {
                instance ?: Room.databaseBuilder(
                    context.applicationContext,
                    InkwellDatabase::class.java,
                    "inkwell_local.db"
                )
                    .fallbackToDestructiveMigration(dropAllTables = true)
                    .build()
                    .also { instance = it }
            }
        }
    }
}
