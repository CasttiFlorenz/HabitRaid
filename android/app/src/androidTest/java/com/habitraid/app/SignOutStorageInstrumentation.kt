package com.habitraid.app

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Bundle
import com.habitraid.app.data.*
import com.habitraid.app.ui.HomeViewModel
import java.lang.reflect.Proxy
import java.util.UUID
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import retrofit2.Retrofit

/** Runs on a disposable emulator; exercises real Keystore encryption and disk reads. */
class SignOutStorageInstrumentation : Instrumentation() {
    private var coldReadOnly = false
    private var deviceAction: String? = null
    private var testEmail = ""
    private var expiredAccess: String? = null
    private var testBaseUrl: String? = null
    private var readContracts: String? = null
    private var dataContracts: String? = null
    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        coldReadOnly = arguments?.getString("coldReadOnly") == "true"
        deviceAction = arguments?.getString("deviceAction")
        testEmail = arguments?.getString("testEmail").orEmpty()
        expiredAccess = arguments?.getString("expiredAccess")
        testBaseUrl = arguments?.getString("testBaseUrl")
        readContracts = arguments?.getString("readContracts")
        dataContracts = arguments?.getString("dataContracts")
        start()
    }

    override fun onStart() {
        val output = StringBuilder()
        try {
            if (dataContracts != null) {
                runBlocking { GrowthLedgerReadinessChecks(isolatedServer(checkNotNull(testBaseUrl)),
                    JSONObject(checkNotNull(dataContracts)), output).run() }
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", output.toString()) })
                return
            }
            if (readContracts != null) {
                runBlocking { ReadContractsChecks(targetContext, isolatedServer(checkNotNull(testBaseUrl)),
                    JSONObject(checkNotNull(readContracts)), output).run() }
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", output.toString()) })
                return
            }
            if (deviceAction != null) {
                runBlocking { deviceSessionCheck() }
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "PASS device session: $deviceAction\n") })
                return
            }
            if (coldReadOnly) {
                check(KeystoreSessionStore(targetContext).read() == null)
                finish(Activity.RESULT_OK, Bundle().apply { putString("stream", "PASS new process: disk credential absent\n") })
                return
            }
            for (throwOnCommit in listOf(false, true)) {
                runOnMainSync { storageFailureAndColdStart(throwOnCommit) }
                output.append("PASS commit ${if (throwOnCommit) "exception" else "false"}: hidden -> retry -> cold read empty\n")
            }
            finish(Activity.RESULT_OK, Bundle().apply { putString("stream", output.toString()) })
        } catch (error: Throwable) {
            if (dataContracts != null) error.stackTrace.firstOrNull {
                it.className.contains("GrowthLedgerReadinessChecks")
            }?.let { output.append("AT ${it.fileName}:${it.lineNumber}\n") }
            // Deliberately omit exception messages and storage contents (credentials).
            finish(Activity.RESULT_CANCELED, Bundle().apply {
                putString("stream", output.toString() + "FAIL " + error.javaClass.simpleName)
            })
        }
    }

    private suspend fun deviceSessionCheck() {
        val store = KeystoreSessionStore(targetContext)
        val server = testBaseUrl?.let(::isolatedServer) ?: ServerRepository()
        when (deviceAction) {
            "login" -> {
                val session = server.login(testEmail, "SignoutPassword123")
                store.write(StoredSession(session))
                // The host expires this disposable ticket using only the test API's keys.
                // Never emit credentials to instrumentation output.
                targetContext.cacheDir.resolve("test-access").writeText(session.accessToken)
                if (testBaseUrl != null)
                    targetContext.cacheDir.resolve("test-refresh").writeText(session.refreshToken)
            }
            "verify" -> {
                val saved = checkNotNull(store.read())
                check(server.currentAccount(saved.session.accessToken) == testEmail)
                val rotated = server.refresh(testEmail, saved.session.refreshToken, UUID.randomUUID())
                store.write(StoredSession(rotated))
            }
            "logout" -> {
                val saved = checkNotNull(store.read())
                val expired = saved.session.copy(accessToken = checkNotNull(expiredAccess))
                val auth = object : AuthRepository by server {
                    override suspend fun login(email: String, password: String) = expired
                }
                val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
                try {
                    val model = HomeViewModel(auth, scope, habits = server, sessionStore = store,
                        squadRepository = server, planRepository = server)
                    model.login(testEmail, "SignoutPassword123")
                    model.state.first { !it.busy }
                    model.signOut()
                    val result = model.state.first { !it.busy }
                    check(result.email == null && result.message == "已退出登录")
                    check(store.read() == null)
                    check(model.habitList.value.items.isEmpty() && model.habitDetail.value.habit == null &&
                        model.squadPanel.value.page.items.isEmpty())
                    try {
                        server.refresh(testEmail, saved.session.refreshToken, UUID.randomUUID())
                        error("Revoked session refreshed")
                    } catch (failure: ApiFailure) { check(failure.status == 401) }
                } finally { scope.cancel() }
            }
            else -> error("Unknown device action")
        }
    }

    /** Test-only endpoint override: never redirects the user's production app. */
    private fun isolatedServer(baseUrl: String): ServerRepository {
        val api = Retrofit.Builder().baseUrl(baseUrl).build().create(HabitRaidApi::class.java)
        // Inject only the private test client's endpoint; production code/config stays unchanged.
        return ServerRepository().also { repository ->
            ServerRepository::class.java.getDeclaredField("api").apply { isAccessible = true }.set(repository, api)
        }
    }

    private fun storageFailureAndColdStart(throwOnCommit: Boolean) {
        var fail = false
        val real = targetContext.getSharedPreferences("device_session", Context.MODE_PRIVATE)
        check(real.edit().clear().commit())
        val faulty = object : ContextWrapper(targetContext) {
            override fun getSharedPreferences(name: String, mode: Int): SharedPreferences =
                Proxy.newProxyInstance(SharedPreferences::class.java.classLoader,
                    arrayOf(SharedPreferences::class.java)) { _, method, args ->
                    if (method.name == "edit") {
                        val editor = real.edit()
                        Proxy.newProxyInstance(SharedPreferences.Editor::class.java.classLoader,
                            arrayOf(SharedPreferences.Editor::class.java)) { proxy, operation, values ->
                            when {
                                operation.name == "commit" && fail -> {
                                    if (throwOnCommit) throw IllegalStateException("storage unavailable")
                                    false
                                }
                                operation.returnType == SharedPreferences.Editor::class.java -> {
                                    operation.invoke(editor, *(values ?: emptyArray())); proxy
                                }
                                else -> operation.invoke(editor, *(values ?: emptyArray()))
                            }
                        }
                    } else method.invoke(real, *(args ?: emptyArray()))
                } as SharedPreferences
        }
        val store = KeystoreSessionStore(faulty)
        val auth = object : AuthRepository {
            override suspend fun sendRegistrationCode(email: String) = Unit
            override suspend fun register(email: String, password: String, code: String) = Unit
            override suspend fun login(email: String, password: String) = AuthSession(email, "test-access", "test-refresh")
            override suspend fun currentAccount(accessToken: String) = "test@example.test"
            override suspend fun logout(accessToken: String) = Unit
        }
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val model = HomeViewModel(auth, scope, sessionStore = store)
            model.login("test@example.test", "TestPassword123")
            check(KeystoreSessionStore(targetContext).read() != null)
            fail = true
            model.signOut()
            check(model.state.value.email == null && model.state.value.cleanupRequired)
            // This fake failed commit never touched the actual file, so a new store
            // proves the credential still exists before retry.
            check(KeystoreSessionStore(targetContext).read() != null)
            fail = false
            model.retrySessionCleanup()
            check(!model.state.value.cleanupRequired)
            check(KeystoreSessionStore(targetContext).read() == null)
            HomeViewModel(auth, scope, sessionStore = KeystoreSessionStore(targetContext)).also {
                it.restoreSession()
                check(it.state.value.email == null && !it.state.value.restoring)
            }
        } finally { scope.cancel(); check(real.edit().clear().commit()) }
    }
}
