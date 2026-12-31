package com.khaled.mawja

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** نسخة أحدث من التي على الهاتف. */
data class Update(val code: Int, val name: String)

/** يقرأ رقم آخر نسخة من ملف عام مرة في الأسبوع. لا يرسل شيئًا عن الهاتف ولا ينزّل شيئًا وحده. */
object Updates {
    const val PAGE = "https://mawja.khaledidrees.com/download/"
    private const val FILE = "https://github.com/ekhaledidrees-dot/mawja/raw/apk/latest.json"
    private const val WEEK = 7 * 86_400_000L

    fun parse(text: String, mine: Int): Update? = runCatching { JSONObject(text).let { Update(it.getInt("code"), it.getString("name")) } }
        .getOrNull()?.takeIf { it.code > mine && it.name.length < 12 }

    suspend fun weekly(context: Context, now: Long = System.currentTimeMillis()): Update? {
        val prefs = context.getSharedPreferences("update", Context.MODE_PRIVATE)
        if (now - prefs.getLong("at", 0) in 0 until WEEK) return null
        val text = read() ?: return null
        prefs.edit().putLong("at", now).apply()
        return parse(text, BuildConfig.VERSION_CODE)
    }

    /** null: لا اتصال. */
    suspend fun read(): String? = withContext(Dispatchers.IO) {
        runCatching {
            val http = URL(FILE).openConnection() as HttpURLConnection
            http.connectTimeout = 8_000
            http.readTimeout = 8_000
            try {
                if (http.responseCode != 200) null else http.inputStream.bufferedReader().use { it.readText().take(4_000) }
            } finally {
                http.disconnect()
            }
        }.getOrNull()
    }
}
