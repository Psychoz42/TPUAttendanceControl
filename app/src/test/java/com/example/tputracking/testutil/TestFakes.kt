package com.example.tputracking.testutil

import androidx.paging.PagingSource
import com.example.tputracking.data.local.SessionStorage
import com.example.tputracking.data.local.dao.AttendanceDao
import com.example.tputracking.data.local.entity.AttendanceEntity
import com.example.tputracking.data.remote.auth.PendingAuthAttempt
import com.example.tputracking.domain.model.AuthMode
import com.example.tputracking.domain.model.SessionCredential
import com.example.tputracking.domain.model.User
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

class FakeSessionStorage(
    initialUser: User? = null,
    initialCredential: SessionCredential? = null,
    initialPending: PendingAuthAttempt? = null
) : SessionStorage {

    constructor(
        initialUser: User?,
        initialToken: String?,
        mode: AuthMode = AuthMode.SSO,
        sessionId: String = "test-session-1",
        expiresAtMillis: Long? = System.currentTimeMillis() + 3_600_000L
    ) : this(
        initialUser = initialUser,
        initialCredential = initialToken?.let {
            SessionCredential(sessionId, mode, it, expiresAtMillis)
        }
    )

    private val userFlow = MutableStateFlow(initialUser)
    private val credentialFlow = MutableStateFlow(initialCredential)
    private val pendingFlow = MutableStateFlow(initialPending)

    override val user: Flow<User?> = userFlow
    override val credential: Flow<SessionCredential?> = credentialFlow
    override val token: Flow<String?> = credentialFlow.map { it?.token }
    override val pendingAuth: Flow<PendingAuthAttempt?> = pendingFlow

    val currentUser: User? get() = userFlow.value
    val currentCredential: SessionCredential? get() = credentialFlow.value
    val currentToken: String? get() = credentialFlow.value?.token
    val currentPending: PendingAuthAttempt? get() = pendingFlow.value

    override suspend fun saveSession(user: User, credential: SessionCredential) {
        userFlow.value = user
        credentialFlow.value = credential
    }

    override suspend fun updateUser(user: User) {
        userFlow.value = user
    }

    override suspend fun savePendingAuth(attempt: PendingAuthAttempt) {
        pendingFlow.value = attempt
    }

    override suspend fun clearPendingAuth() {
        pendingFlow.value = null
    }

    override suspend fun clearToken() {
        credentialFlow.value = null
    }

    override suspend fun clearTokenIfSessionMatches(sessionId: String): Boolean {
        val current = credentialFlow.value ?: return false
        if (current.sessionId == sessionId) {
            credentialFlow.value = null
            return true
        }
        return false
    }

    override suspend fun clear() {
        userFlow.value = null
        credentialFlow.value = null
        pendingFlow.value = null
    }
}

class InMemoryAttendanceDao : AttendanceDao {
    val items = mutableListOf<AttendanceEntity>()
    var failOnInsert: Boolean = false
    private var nextId = 1L

    override fun getAttendancePaging(accountId: String): PagingSource<Int, AttendanceEntity> =
        throw UnsupportedOperationException("Not needed in unit tests")

    override fun getAttendancePagingFiltered(accountId: String, query: String): PagingSource<Int, AttendanceEntity> =
        throw UnsupportedOperationException("Not needed in unit tests")

    override fun observeCount(accountId: String): Flow<Int> =
        MutableStateFlow(items.count { it.accountId == accountId && it.visited })

    override fun observeSubjects(accountId: String): Flow<List<String>> =
        MutableStateFlow(
            items.filter { it.accountId == accountId }.map { it.subject }.distinct().sorted()
        )

    override suspend fun insertIgnore(item: AttendanceEntity): Long {
        if (failOnInsert) throw IllegalStateException("Simulated SQLite failure")
        val duplicate = items.any {
            it.accountId == item.accountId &&
                it.subject == item.subject &&
                it.dateTime == item.dateTime
        }
        if (duplicate) return -1L
        val assignedId = if (item.id == 0L) nextId++ else item.id
        items.add(item.copy(id = assignedId))
        return assignedId
    }

    override suspend fun deleteForAccount(accountId: String) {
        items.removeAll { it.accountId == accountId }
    }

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
