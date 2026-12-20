package com.family.screensafety

import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import java.io.BufferedReader
import java.io.InputStreamReader
import java.io.OutputStreamWriter
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

object HttpHelper {
    private val main = Handler(Looper.getMainLooper())

    fun post(url: String, body: String, onResult: (JSONObject) -> Unit) {
        thread {
            try {
                val conn = URL(url).openConnection() as HttpURLConnection
                conn.requestMethod = "POST"
                conn.setRequestProperty("Content-Type", "application/json")
                conn.doOutput = true
                conn.connectTimeout = 15000
                conn.readTimeout = 15000
                OutputStreamWriter(conn.outputStream).use { it.write(body) }
                val text = BufferedReader(InputStreamReader(conn.inputStream)).use { it.readText() }
                val obj = JSONObject(text)
                main.post { onResult(obj) }
            } catch (e: Exception) {
                e.printStackTrace()
            }
        }
    }
}
