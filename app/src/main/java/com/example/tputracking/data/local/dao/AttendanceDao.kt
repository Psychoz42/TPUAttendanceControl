package com.example.tputracking.data.local.dao

import androidx.paging.PagingSource
import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.tputracking.data.local.entity.AttendanceEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AttendanceDao {

    @Query("""
        SELECT * FROM attendance
        ORDER BY id DESC
    """)
    fun getAttendancePaging():
            PagingSource<Int, AttendanceEntity>

    @Query("""
        SELECT * FROM attendance
        WHERE subject LIKE '%' || :query || '%'
           OR dateTime LIKE '%' || :query || '%'
        ORDER BY id DESC
    """)
    fun getAttendancePagingFiltered(query: String):
            PagingSource<Int, AttendanceEntity>

    @Query("SELECT COUNT(*) FROM attendance")
    fun observeCount(): Flow<Int>

    @Query("SELECT DISTINCT subject FROM attendance ORDER BY subject ASC")
    fun observeSubjects(): Flow<List<String>>

    @Insert(
        onConflict =
            OnConflictStrategy.REPLACE
    )
    suspend fun insertAll(
        items: List<AttendanceEntity>
    )

    @Query("SELECT EXISTS(SELECT 1 FROM attendance WHERE subject = :subject AND dateTime = :dateTime)")
    suspend fun exists(
        subject: String,
        dateTime: String
    ): Boolean

    @Query("DELETE FROM attendance")
    suspend fun clearAll()
}