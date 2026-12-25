package app.mynote.security

import android.content.Context
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * 应用锁状态机（plan.md 第 8 节）。
 */
enum class LockState {
    DISABLED,
    LOCKED,
    AUTHENTICATING,
    UNLOCKED,
}

/**
 * 系统生物识别 / 锁屏凭据应用锁管理器。
 * - API 30+ 使用 BIOMETRIC_STRONG | DEVICE_CREDENTIAL；
 * - API 29 避免不支持的强生物识别与凭据组合，使用 BIOMETRIC_WEAK | DEVICE_CREDENTIAL 或回退设备凭据。
 * - 真正进入后台立即上锁，无宽限期。
 */
class AppLockManager(
    context: Context,
    initiallyEnabled: Boolean,
) {
    private val appContext = context.applicationContext
    private val biometricManager = BiometricManager.from(appContext)
    private var activeRequestToken = 0L

    private val _state = MutableStateFlow(
        if (initiallyEnabled) LockState.LOCKED else LockState.DISABLED,
    )
    val state: StateFlow<LockState> = _state.asStateFlow()

    val isEnabled: Boolean
        get() = _state.value != LockState.DISABLED

    val isLockedOrAuthenticating: Boolean
        get() = _state.value == LockState.LOCKED || _state.value == LockState.AUTHENTICATING

    fun canAuthenticate(): Boolean = resolveAllowedAuthenticators() != 0

    fun unavailableReason(): String = when (biometricManager.canAuthenticate(candidateAuthenticators())) {
        BiometricManager.BIOMETRIC_ERROR_NONE_ENROLLED -> "设备尚未录入指纹或设置锁屏密码，请先在系统设置中配置。"
        BiometricManager.BIOMETRIC_ERROR_NO_HARDWARE -> "当前设备不支持可用的生物识别或锁屏验证。"
        BiometricManager.BIOMETRIC_ERROR_HW_UNAVAILABLE -> "验证硬件暂不可用，请稍后重试。"
        else -> "当前系统状态无法使用应用锁。"
    }

    /**
     * 更新应用锁开关（必须在用户通过系统验证之后调用）。
     */
    fun setEnabledAfterAuth(enabled: Boolean) {
        activeRequestToken++
        _state.value = if (enabled) LockState.UNLOCKED else LockState.DISABLED
    }

    /**
     * Activity 进入后台或系统锁屏时立即上锁，取消任何过期验证请求。
     */
    fun lockImmediately() {
        if (_state.value == LockState.DISABLED) return
        activeRequestToken++
        _state.value = LockState.LOCKED
    }

    /**
     * 发起系统身份验证。回调仅对当前有效请求令牌生效。
     * [onFailure] 第二参数表示是否为系统取消（如切到后台/息屏触发的 ERROR_CANCELED），便于区分用户主动取消。
     */
    fun authenticate(
        activity: FragmentActivity,
        title: String,
        subtitle: String,
        onSuccess: () -> Unit,
        onFailure: (message: String?, isSystemCanceled: Boolean) -> Unit = { _, _ -> },
    ) {
        val authenticators = resolveAllowedAuthenticators()
        if (authenticators == 0) {
            onFailure(unavailableReason(), false)
            return
        }
        val requestToken = ++activeRequestToken
        val previousState = _state.value
        if (previousState == LockState.LOCKED) {
            _state.value = LockState.AUTHENTICATING
        }
        val executor = ContextCompat.getMainExecutor(activity)
        val callback = object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                if (requestToken != activeRequestToken) return
                if (_state.value == LockState.AUTHENTICATING || _state.value == LockState.LOCKED) {
                    _state.value = LockState.UNLOCKED
                }
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                if (requestToken != activeRequestToken) return
                if (_state.value == LockState.AUTHENTICATING) {
                    _state.value = LockState.LOCKED
                }
                val isSystemCanceled = errorCode == BiometricPrompt.ERROR_CANCELED
                val isCancel = isSystemCanceled ||
                    errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON
                onFailure(if (isCancel) null else errString.toString(), isSystemCanceled)
            }

            override fun onAuthenticationFailed() {
                // 单次识别失败由系统弹窗提示，保持锁定状态等待用户重试或取消。
            }
        }
        val prompt = BiometricPrompt(activity, executor, callback)
        val promptInfo = BiometricPrompt.PromptInfo.Builder()
            .setTitle(title)
            .setSubtitle(subtitle)
            .setAllowedAuthenticators(authenticators)
            .build()
        prompt.authenticate(promptInfo)
    }

    private fun candidateAuthenticators(): Int =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BIOMETRIC_STRONG or DEVICE_CREDENTIAL
        } else {
            BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }

    private fun resolveAllowedAuthenticators(): Int {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val strongPlusCred = BIOMETRIC_STRONG or DEVICE_CREDENTIAL
            if (biometricManager.canAuthenticate(strongPlusCred) == BiometricManager.BIOMETRIC_SUCCESS) {
                return strongPlusCred
            }
            val weakPlusCred = BIOMETRIC_WEAK or DEVICE_CREDENTIAL
            if (biometricManager.canAuthenticate(weakPlusCred) == BiometricManager.BIOMETRIC_SUCCESS) {
                return weakPlusCred
            }
            if (biometricManager.canAuthenticate(DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS) {
                return DEVICE_CREDENTIAL
            }
            return 0
        }
        // API 29：分别检测弱生物识别和设备凭据，不直接传入不支持的 STRONG | CREDENTIAL 组合
        if (biometricManager.canAuthenticate(BIOMETRIC_WEAK) == BiometricManager.BIOMETRIC_SUCCESS) {
            return BIOMETRIC_WEAK or DEVICE_CREDENTIAL
        }
        if (biometricManager.canAuthenticate(DEVICE_CREDENTIAL) == BiometricManager.BIOMETRIC_SUCCESS) {
            return DEVICE_CREDENTIAL
        }
        return 0
    }
}
