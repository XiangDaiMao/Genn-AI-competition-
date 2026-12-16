package com.luma.local.data.prefs

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * 只用于 API 凭据。非机密设置继续以普通 DataStore 值保存。
 *
 * 带版本前缀的信封可避免迁移时重复加密，也能区分旧版本明文与已保护值。
 * 解密失败**绝不**转换成空凭据：那会静默销毁用户已保存的密钥。
 */
internal interface ApiKeyCipher {
    /** 用户输入的新凭据一律加密。 */
    fun protect(value: String): String

    /** 仅用于迁移已存字段：已加密的原样保留，避免双重加密。 */
    fun protectStored(value: String): String = protect(value)

    fun reveal(value: String): String
}

/** 仅供 DataStore 隔离测试；生产环境始终使用 Keystore 实现。 */
internal object PlaintextApiKeyCipher : ApiKeyCipher {
    override fun protect(value: String) = value
    override fun reveal(value: String) = value
}

/**
 * AES-256-GCM + 不可导出的 Android Keystore 密钥；minSdk 26。
 * 每个值使用新的随机 IV，信封格式 `genn-keystore-v1:<base64(ivSize|iv|ciphertext)>`。
 */
internal class AndroidKeystoreApiKeyCipher : ApiKeyCipher {
    private val secretKey: SecretKey by lazy(LazyThreadSafetyMode.SYNCHRONIZED) {
        val keyStore = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (keyStore.getKey(KEY_ALIAS, null) as? SecretKey) ?: KeyGenerator
            .getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply {
                init(
                    KeyGenParameterSpec.Builder(
                        KEY_ALIAS,
                        KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                    )
                        .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                        .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                        .setKeySize(256)
                        .setRandomizedEncryptionRequired(true)
                        .build(),
                )
            }
            .generateKey()
    }

    override fun protect(value: String): String {
        if (value.isEmpty()) return value
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val encrypted = cipher.doFinal(value.toByteArray(Charsets.UTF_8))
        require(iv.size in 12..16) { "Unsupported Keystore IV length." }
        val payload = byteArrayOf(iv.size.toByte()) + iv + encrypted
        return PREFIX + Base64.encodeToString(payload, Base64.NO_WRAP)
    }

    override fun protectStored(value: String): String =
        if (value.startsWith(PREFIX)) value else protect(value)

    override fun reveal(value: String): String {
        if (!value.startsWith(PREFIX)) return value // 旧安装值：等迁移；不在此处隐式加密。
        val bytes = try {
            Base64.decode(value.removePrefix(PREFIX), Base64.NO_WRAP)
        } catch (error: IllegalArgumentException) {
            throw IllegalStateException("Stored API credential is damaged.", error)
        }
        val ivSize = bytes.firstOrNull()?.toInt()?.and(0xff) ?: 0
        require(ivSize in 12..16 && bytes.size >= 1 + ivSize + 16) {
            "Stored API credential has an invalid envelope."
        }
        return try {
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(
                Cipher.DECRYPT_MODE,
                secretKey,
                GCMParameterSpec(128, bytes.copyOfRange(1, 1 + ivSize)),
            )
            String(cipher.doFinal(bytes, 1 + ivSize, bytes.size - 1 - ivSize), Charsets.UTF_8)
        } catch (error: Exception) {
            // Keystore 被重置或密文被篡改时，保留密文并让上层提示重新输入，不静默清空。
            throw IllegalStateException("Cannot unlock a stored API credential.", error)
        }
    }

    private companion object {
        const val PREFIX = "genn-keystore-v1:"
        const val KEY_ALIAS = "genn_cloud_api_keys_v1"
        const val TRANSFORMATION = "AES/GCM/NoPadding"
    }
}
