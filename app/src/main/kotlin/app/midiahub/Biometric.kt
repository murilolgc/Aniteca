package app.midiahub
import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity

/** Bloqueio do app por biometria (ou pelo bloqueio de tela) do celular. */
object AppLock {
    var locked by mutableStateOf(false)
    var leftAt = 0L

    private fun auth(): Int =
        if (Build.VERSION.SDK_INT >= 30) BiometricManager.Authenticators.BIOMETRIC_WEAK or BiometricManager.Authenticators.DEVICE_CREDENTIAL
        else BiometricManager.Authenticators.BIOMETRIC_WEAK

    fun available(act: FragmentActivity): Boolean = BiometricManager.from(act).canAuthenticate(auth()) == BiometricManager.BIOMETRIC_SUCCESS

    fun prompt(act: FragmentActivity, title: String, onOk: () -> Unit, onFail: (String) -> Unit) {
        val bp = BiometricPrompt(act, ContextCompat.getMainExecutor(act), object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) { onOk() }
            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) { onFail(errString.toString()) }
        })
        val b = BiometricPrompt.PromptInfo.Builder().setTitle(title).setAllowedAuthenticators(auth())
        if (Build.VERSION.SDK_INT < 30) b.setNegativeButtonText("Cancelar")
        bp.authenticate(b.build())
    }
}
