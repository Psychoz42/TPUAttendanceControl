package com.example.tputracking.testutil

import androidx.paging.PagingSource
import com.example.tputracking.data.local.SessionStorage
import com.example.tputracking.data.local.dao.AttendanceDao
import com.example.tputracking.data.local.entity.AttendanceEntity
import com.example.tputracking.domain.model.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

class FakeSessionStorage(
    initialUser: User? = null,
    initialToken: String? = null
) : SessionStorage {

    private val userFlow = MutableStateFlow(initialUser)
    private val tokenFlow = MutableStateFlow(initialToken)

    override val user: Flow<User?> = userFlow
    override val token: Flow<String?> = tokenFlow

    val currentUser: User? get() = userFlow.value
    val currentToken: String? get() = tokenFlow.value

    override suspend fun saveSession(user: User, token: String) {
        userFlow.value = user
        tokenFlow.value = token
    }

    override suspend fun clearToken() {
        tokenFlow.value = null
    }

    override suspend fun clear() {
        userFlow.value = null
        tokenFlow.value = null
    }
}

class InMemoryAttendanceDao : AttendanceDao {
    val items = mutableListOf<AttendanceEntity>()

    override fun getAttendancePaging(): PagingSource<Int, AttendanceEntity> =
        throw UnsupportedOperationException("Not needed in unit tests")

    override fun getAttendancePagingFiltered(query: String): PagingSource<Int, AttendanceEntity> =
        throw UnsupportedOperationException("Not needed in unit tests")

    override fun observeCount(): Flow<Int> = MutableStateFlow(items.size)

    override fun observeSubjects(): Flow<List<String>> =
        MutableStateFlow(items.map { it.subject }.distinct().sorted())

    override suspend fun insertAll(items: List<AttendanceEntity>) {
        this.items.addAll(items)
    }

    override suspend fun exists(subject: String, dateTime: String): Boolean =
        items.any { it.subject == subject && it.dateTime == dateTime }

    override suspend fun clearAll() {
        items.clear()
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class MainDispatcherRule(
    val dispatcher: TestDispatcher = StandardTestDispatcher()
) : TestWatcher() {

    override fun starting(description: Description) {
        Dispatchers.setMain(dispatcher)
    }

    override fun finished(description: Description) {
        Dispatchers.resetMain()
    }
}
