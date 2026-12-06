package vn.agricard.mobile

import android.app.Activity
import android.hardware.biometrics.BiometricPrompt
import android.os.CancellationSignal
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

/** Per-operation biometric-protected signing. No boolean can replace this private-key operation. */
class BiometricSigner(private val activity: Activity, private val alias: String) {
    private fun store() = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
    fun publicKey(): String {
        val keys = store()
        if (!keys.containsAlias(alias)) {
            val spec = KeyGenParameterSpec.Builder(alias, KeyProperties.PURPOSE_SIGN)
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .setUserAuthenticationRequired(true)
                .setInvalidatedByBiometricEnrollment(true)
            if (android.os.Build.VERSION.SDK_INT >= 30)
                spec.setUserAuthenticationParameters(0, KeyProperties.AUTH_BIOMETRIC_STRONG)
            KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC,"AndroidKeyStore").apply {
                initialize(spec.build())
            }.generateKeyPair()
        }
        return Base64.encodeToString(store().getCertificate(alias).publicKey.encoded,Base64.NO_WRAP)
    }
    fun sign(payload: String, result: (String?, String?) -> Unit) {
        if (android.os.Build.VERSION.SDK_INT < 28) { result(null,"Sinh trắc học cần Android 9 trở lên."); return }
        try {
            publicKey()
            val signature = Signature.getInstance("SHA256withECDSA").apply {
                initSign(store().getKey(alias,null) as PrivateKey)
            }
            val prompt = BiometricPrompt.Builder(activity).setTitle("Xác thực thao tác AgriCard")
                .setSubtitle("Ký yêu cầu bằng khóa được bảo vệ trong Keystore")
                .setNegativeButton("Hủy",activity.mainExecutor) { _,_ -> result(null,"Đã hủy xác thực.") }.build()
            prompt.authenticate(BiometricPrompt.CryptoObject(signature),CancellationSignal(),activity.mainExecutor,
                object: BiometricPrompt.AuthenticationCallback() {
                    override fun onAuthenticationSucceeded(value: BiometricPrompt.AuthenticationResult) {
                        try {
                            val signer=value.cryptoObject?.signature ?: throw IllegalStateException()
                            signer.update(payload.toByteArray(Charsets.UTF_8))
                            result(Base64.encodeToString(signer.sign(),Base64.NO_WRAP),null)
                        } catch (_: Exception) { result(null,"Không ký được yêu cầu. Đăng ký lại khóa sinh trắc học.") }
                    }
                    override fun onAuthenticationError(code: Int, text: CharSequence) { result(null,text.toString()) }
                })
        } catch (_: Exception) { result(null,"Cần khóa màn hình và sinh trắc học mạnh. Nếu vừa đổi vân tay, hãy đăng ký lại khóa ứng dụng.") }
    }
    fun reset() { store().deleteEntry(alias) }
}
