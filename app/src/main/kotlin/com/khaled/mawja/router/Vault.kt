package com.khaled.mawja.router

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import org.json.JSONObject
import java.io.File
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Pass(
    val user: String, val password: String, val certificate: String? = null,
    /** اسم الشبكة يوم الحفظ. null: لم يسمح أندرويد بقراءته. */
    val place: String? = null,
    /** رفضها راوتر بالنوع والعنوان نفسيهما، ولا نعرف أهو راوترنا: تبقى محفوظة وتُجرَّب بضغطة فقط. */
    val doubt: Boolean = false,
) {
    /** ندخل بها وحدنا دائمًا، إلا إن عرفنا أن هذه شبكة أخرى: راوتر الجيران قد يكون بالنوع والعنوان نفسيهما. */
    fun opens(here: String?) = !doubt && (here == null || place == null || place == here)
}

/** كلمة سر الراوتر مشفّرة بمفتاح لا يغادر الهاتف، وفي مجلد لا يدخل النسخ الاحتياطي. */
class Vault(context: Context) {
    private val file = File(context.noBackupFilesDir, "routers")

    fun load(id: String): Pass? = runCatching {
        val saved = all().getString(id).split('.').map(Base64.getDecoder()::decode)
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, saved[0])) }
        val data = JSONObject(String(cipher.doFinal(saved[1])))
        Pass(data.getString("user"), data.getString("password"), data.optString("certificate").ifEmpty { null }, data.optString("place").ifEmpty { null }, data.optBoolean("doubt"))
    }.getOrNull()

    fun save(id: String, pass: Pass) {
        val cipher = Cipher.getInstance(MODE).apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = JSONObject().put("user", pass.user).put("password", pass.password).put("certificate", pass.certificate.orEmpty()).put("place", pass.place.orEmpty()).put("doubt", pass.doubt)
        val parts = listOf(cipher.iv, cipher.doFinal(data.toString().toByteArray())).joinToString(".", transform = Base64.getEncoder()::encodeToString)
        file.writeText(all().put(id, parts).toString())
    }

    fun any(): Boolean = all().length() > 0

    fun forget(id: String) {
        file.writeText(all().apply { remove(id) }.toString())
    }

    private fun all() = runCatching { JSONObject(file.readText()) }.getOrDefault(JSONObject())

    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build(),
            )
        }.generateKey()
    }

    private companion object {
        const val ALIAS = "routers"
        const val MODE = "AES/GCM/NoPadding"
    }
}
