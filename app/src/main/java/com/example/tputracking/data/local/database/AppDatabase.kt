package com.example.tputracking.data.local.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.tputracking.data.local.dao.AttendanceDao
import com.example.tputracking.data.local.entity.AttendanceEntity

@Database(
    entities = [AttendanceEntity::class],
    version = 2,
    exportSchema = false
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun attendanceDao(): AttendanceDao

    companion object {
        /**
         * Миграция 1 -> 2 (раздел A3 ТЗ):
         * добавляет accountId и уникальный индекс (accountId, subject, dateTime).
         * Неподтверждённые legacy-записи без accountId не переносятся в новый SSO-аккаунт
         * и безопасно очищаются при переходе схемы.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS attendance")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS attendance (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        accountId TEXT NOT NULL,
                        subject TEXT NOT NULL,
                        teacher TEXT NOT NULL,
                        dateTime TEXT NOT NULL,
                        visited INTEGER NOT NULL
                    )
                    """.trimIndent()
                )
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS index_attendance_accountId_subject_dateTime " +
                        "ON attendance(accountId, subject, dateTime)"
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS index_attendance_accountId ON attendance(accountId)"
                )
            }
        }

        @Volatile
        private var Instance: AppDatabase? = null

        fun getDatabase(context: Context): AppDatabase {
            return Instance ?: synchronized(this) {
                Room.databaseBuilder(context, AppDatabase::class.java, "attendance_database")
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { Instance = it }
            }
        }
    }
}
