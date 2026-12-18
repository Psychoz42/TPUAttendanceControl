package com.example.tputracking.domain.repository

import androidx.paging.PagingData
import com.example.tputracking.domain.model.Attendance
import com.example.tputracking.domain.model.ScanResult
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

interface AttendanceRepository {

    suspend fun scanQrCode(
        qrCode: String
    ): Result<ScanResult>

    fun getAttendancePaging():
            Flow<PagingData<Attendance>>

    fun getAttendancePaging(query: String): Flow<PagingData<Attendance>> =
        getAttendancePaging()

    fun observeAttendanceCount(): Flow<Int> = flowOf(0)

    fun observeSubjects(): Flow<List<String>> = flowOf(emptyList())
}
