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
        WHERE accountId = :accountId
        ORDER BY id DESC
    """)
    fun getAttendancePaging(accountId: String): PagingSource<Int, AttendanceEntity>

    @Query("""
        SELECT * FROM attendance
        WHERE accountId = :accountId
          AND (subject LIKE '%' || :query || '%' OR dateTime LIKE '%' || :query || '%')
        ORDER BY id DESC
    """)
    fun getAttendancePagingFiltered(accountId: String, query: String): PagingSource<Int, AttendanceEntity>

    @Query("SELECT COUNT(*) FROM attendance WHERE accountId = :accountId AND visited = 1")
    fun observeCount(accountId: String): Flow<Int>

    @Query("SELECT DISTINCT subject FROM attendance WHERE accountId = :accountId ORDER BY subject ASC")
    fun observeSubjects(accountId: String): Flow<List<String>>

    /** Атомарная вставка с игнорированием эвристического дубликата (accountId, subject, dateTime). */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIgnore(item: AttendanceEntity): Long

    @Query("DELETE FROM attendance WHERE accountId = :accountId")
    suspend fun deleteForAccount(accountId: String)

    @Query("DELETE FROM attendance")
    suspend fun clearAll()
}
