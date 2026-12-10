package com.habitraid.app.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.habitraid.app.data.ApiFailure
import com.habitraid.app.data.AuthRepository
import com.habitraid.app.data.ServerRepository
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import org.json.JSONException

data class AccountState(
    val busy: Boolean = false,
    val email: String? = null,
    val message: String? = null,
    val registrationSucceeded: Boolean = false,
    val codeSentTo: String? = null,
    val codeSentAtMillis: Long = 0
)

class HomeViewModel(
    private val repository: AuthRepository = ServerRepository(),
    private val testScope: CoroutineScope? = null
) : ViewModel() {
    private val mutableState = MutableStateFlow(AccountState())
    val state = mutableState.asStateFlow()
    private var sessionToken: String? = null

    fun sendRegistrationCode(email: String) = runRequest {
        repository.sendRegistrationCode(email)
        AccountState(
            message = "验证码已发送",
            codeSentTo = email.trim(),
            codeSentAtMillis = System.nanoTime() / 1_000_000
        )
    }

    fun register(email: String, password: String, code: String) = runRequest {
        repository.register(email, password, code)
        AccountState(message = "注册成功，请登录", registrationSucceeded = true)
    }

    fun login(email: String, password: String) = runRequest {
        val session = repository.login(email, password)
        sessionToken = session.accessToken
        AccountState(email = session.email)
    }

    private fun runRequest(action: suspend () -> AccountState) {
        if (mutableState.value.busy) return
        val previous = mutableState.value
        mutableState.value = previous.copy(busy = true, registrationSucceeded = false, message = null)
        (testScope ?: viewModelScope).launch {
            mutableState.value = try {
                action()
            } catch (error: ApiFailure) {
                previous.copy(busy = false, registrationSucceeded = false, message = when (error.status) {
                    400 -> when (error.errorCode) {
                        "invalid_registration_code" -> "验证码无效或已过期"
                        "invalid_email" -> "请输入有效邮箱"
                        else -> "请输入有效邮箱和 8 至 128 位含字母与数字的密码"
                    }
                    401 -> "邮箱或密码错误，请修改后重试"
                    409 -> "该邮箱已注册"
                    429 -> "尝试过于频繁，请稍后重试"
                    503 -> "服务暂时不可用，请稍后重试"
                    else -> "服务暂时不可用"
                })
            } catch (_: IOException) {
                previous.copy(busy = false, registrationSucceeded = false, message = "无法连接服务，请检查本机容器")
            } catch (_: JSONException) {
                previous.copy(busy = false, registrationSucceeded = false, message = "服务返回了无效数据")
            }
        }
    }

    fun signOut() {
        sessionToken = null
        mutableState.value = AccountState()
    }

    fun refreshProfile() {
        val token = sessionToken ?: return
        if (mutableState.value.busy) return
        mutableState.value = mutableState.value.copy(busy = true, message = null)
        (testScope ?: viewModelScope).launch {
            try {
                val email = repository.currentAccount(token)
                if (sessionToken == token) mutableState.value = AccountState(email = email)
            } catch (error: ApiFailure) {
                if (sessionToken == token) {
                    if (error.status == 401) {
                        signOut()
                        mutableState.value = AccountState(message = "登录已失效，请重新登录")
                    } else mutableState.value = mutableState.value.copy(busy = false, message = "读取资料失败，请重试")
                }
            } catch (_: IOException) {
                if (sessionToken == token) mutableState.value = mutableState.value.copy(busy = false, message = "无法连接服务，请重试")
            } catch (_: JSONException) {
                if (sessionToken == token) mutableState.value = mutableState.value.copy(busy = false, message = "服务返回了无效数据")
            }
        }
    }

    fun clearMessage() {
        if (!mutableState.value.busy) {
            mutableState.value = mutableState.value.copy(message = null, registrationSucceeded = false)
        }
    }
}
