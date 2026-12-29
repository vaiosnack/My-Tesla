package com.example.teslacam.tesla

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * v1.3.0 — Client Secret · Refresh Token · Access Token 전용 암호화 저장소.
 *
 * - Android Keystore에 생성한 AES-256 키로 AES/GCM/NoPadding 암호화한 뒤
 *   별도 SharedPreferences(`teslacam_tesla_secrets`)에 `Base64(IV):Base64(암호문)`으로 보관한다.
 * - 평문으로 저장하지 않으며, 어떤 로그에도 비밀값을 남기지 않는다.
 * - 앱 매니페스트의 `allowBackup="false"` 설정으로 클라우드 백업 대상에서도 제외된다.
 * - Keystore 키가 무효화되어 복호화에 실패하면 해당 값을 삭제하고 빈 문자열을 돌려준다(재입력 유도).
 *
 * [업데이트 시 데이터 보존] SharedPreferences 이름(`teslacam_tesla_secrets`)·키 이름·Android Keystore
 * 키 별칭(`teslacam_tesla_secret_key_v1`)은 바꾸지 않는다. versionCode와 무관하게 지우는 로직이 없으며,
 * `clearAll()`은 사용자가 「테슬라 연결 설정 삭제」를 누를 때만 호출된다. 서명이 같은 키로 덮어쓰기
 * 업데이트하면 기존 비밀값과 Keystore 키가 그대로 유지된다. (앱을 삭제하면 Keystore 키도 함께 사라진다.)
 */
class TeslaSecureStore(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    /** 비밀값을 암호화해 저장한다. 빈 값이면 기존 값을 지운다. 성공 여부를 돌려준다. */
    fun putSecret(key: String, value: String): Boolean {
        if (value.isEmpty()) {
            prefs.edit().remove(key).apply()
            return true
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
            val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
            val payload = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) +
                ":" + Base64.encodeToString(encrypted, Base64.NO_WRAP)
            prefs.edit().putString(key, payload).apply()
            true
        } catch (e: Exception) {
            Log.w(TAG, "보안값 암호화 저장 실패: ${e.javaClass.simpleName}")
            false
        }
    }

    /** 암호화 저장된 값을 복호화해 돌려준다. 없거나 복호화 실패 시 빈 문자열. */
    fun getSecret(key: String): String {
        val payload = prefs.getString(key, null) ?: return ""
        return try {
            val separator = payload.indexOf(':')
            if (separator <= 0) {
                prefs.edit().remove(key).apply()
                return ""
            }
            val iv = Base64.decode(payload.substring(0, separator), Base64.NO_WRAP)
            val cipherText = Base64.decode(payload.substring(separator + 1), Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.w(TAG, "보안값 복호화 실패(키 무효화 등): ${e.javaClass.simpleName}")
            prefs.edit().remove(key).apply()
            ""
        }
    }

    fun hasSecret(key: String): Boolean = getSecret(key).isNotEmpty()

    fun removeSecret(key: String) {
        prefs.edit().remove(key).apply()
    }

    /** 저장된 모든 비밀값을 삭제한다(연결 설정 삭제 시 사용). */
    fun clearAll() {
        prefs.edit().clear().apply()
    }

    private fun getOrCreateKey(): SecretKey {
        val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
        val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
        if (existing != null) return existing.secretKey

        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE)
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        generator.init(spec)
        return generator.generateKey()
    }

    companion object {
        private const val TAG = "TeslaSecureStore"
        private const val PREFS_NAME = "teslacam_tesla_secrets"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val KEY_ALIAS = "teslacam_tesla_secret_key_v1"
        private const val TRANSFORMATION = "AES/GCM/NoPadding"
        private const val GCM_TAG_BITS = 128

        const val KEY_CLIENT_SECRET = "tesla_client_secret"
        const val KEY_REFRESH_TOKEN = "tesla_refresh_token"
        const val KEY_ACCESS_TOKEN = "tesla_access_token"

        /** v1.2.0: 차량에 등록한 가상 키의 EC P-256 개인키 PEM. 다른 비밀값과 똑같이 AES-GCM으로 암호화 저장한다. */
        const val KEY_VEHICLE_PRIVATE_KEY_PEM = "tesla_vehicle_private_key_pem"
    }
}
