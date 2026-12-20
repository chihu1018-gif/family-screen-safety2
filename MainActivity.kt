package com.family.screensafety

import android.Manifest
import android.content.Intent
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject

class MainActivity : AppCompatActivity() {
    private lateinit var socket: Socket
    private lateinit var tvCode: TextView
    private lateinit var tvStatus: TextView
    private var deviceId: String? = null
    private var ownerToken: String? = null
    private var pairingCode: String? = null

    private val camPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { ok ->
        if (!ok) Toast.makeText(this, "Camera permission denied", Toast.LENGTH_SHORT).show()
    }

    private val notifLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { }

    private val projectionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            val svc = Intent(this, ScreenShareService::class.java).apply {
                action = ScreenShareService.ACTION_START_SCREEN
                putExtra("data", result.data)
                putExtra("deviceId", deviceId)
                putExtra("ownerToken", ownerToken)
                putExtra("serverUrl", SERVER_URL)
            }
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        tvCode = findViewById(R.id.tvCode)
        tvStatus = findViewById(R.id.tvStatus)

        if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        camPermLauncher.launch(Manifest.permission.CAMERA)

        registerDevice()

        findViewById<Button>(R.id.btnScreen).setOnClickListener { requestScreenShare() }
        findViewById<Button>(R.id.btnFront).setOnClickListener { startCamera("front") }
        findViewById<Button>(R.id.btnBack).setOnClickListener { startCamera("back") }
        findViewById<Button>(R.id.btnStop).setOnClickListener { stopSharing() }
    }

    private fun registerDevice() {
        val prefs = getSharedPreferences("fss", MODE_PRIVATE)
        deviceId = prefs.getString("deviceId", null)
        ownerToken = prefs.getString("ownerToken", null)
        pairingCode = prefs.getString("pairingCode", null)
        if (deviceId != null && ownerToken != null) {
            showCode()
            connectSocket()
        } else {
            HttpHelper.post("$SERVER_URL/api/device/register",
                JSONObject().put("name", "${Build.MANUFACTURER} ${Build.MODEL}").toString()) { obj ->
                deviceId = obj.getString("deviceId")
                ownerToken = obj.getString("ownerToken")
                pairingCode = obj.getString("pairingCode")
                prefs.edit().putString("deviceId", deviceId)
                    .putString("ownerToken", ownerToken)
                    .putString("pairingCode", pairingCode).apply()
                runOnUiThread { showCode() }
                connectSocket()
            }
        }
    }

    private fun showCode() {
        tvCode.text = pairingCode
        tvStatus.text = "Ready — code $pairingCode"
    }

    private fun connectSocket() {
        socket = IO.socket(SERVER_URL)
        socket.on(Socket.EVENT_CONNECT) {
            runOnUiThread {
                tvStatus.text = "Connected to server — code $pairingCode"
            }
            socket.emit("device:join", JSONObject().apply {
                put("deviceId", deviceId)
                put("ownerToken", ownerToken)
            })
        }
        socket.on("viewer:request") { args ->
            runOnUiThread {
                val obj = args[0] as JSONObject
                val source = obj.optString("source")
                when (source) {
                    "screen" -> requestScreenShare()
                    "front" -> startCamera("front")
                    "back" -> startCamera("back")
                }
            }
        }
        socket.on("viewer:stop") {
            runOnUiThread { stopSharing() }
        }
        socket.on(Socket.EVENT_DISCONNECT) {
            runOnUiThread { tvStatus.text = "Disconnected — reconnecting…" }
        }
        socket.connect()
    }

    private fun requestScreenShare() {
        val mgr = getSystemService(MediaProjectionManager::class.java)
        projectionLauncher.launch(mgr.createScreenCaptureIntent())
    }

    private fun startCamera(source: String) {
        if (androidx.core.content.ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA)
            != android.content.pm.PackageManager.PERMISSION_GRANTED) {
            camPermLauncher.launch(Manifest.permission.CAMERA)
            return
        }
        val svc = Intent(this, ScreenShareService::class.java).apply {
            action = ScreenShareService.ACTION_START_CAMERA
            putExtra("source", source)
            putExtra("deviceId", deviceId)
            putExtra("ownerToken", ownerToken)
            putExtra("serverUrl", SERVER_URL)
        }
        if (Build.VERSION.SDK_INT >= 26) startForegroundService(svc) else startService(svc)
    }

    private fun stopSharing() {
        val svc = Intent(this, ScreenShareService::class.java).apply {
            action = ScreenShareService.ACTION_STOP
        }
        startService(svc)
        tvStatus.text = "Stopped"
    }

    override fun onDestroy() {
        super.onDestroy()
        try { socket.disconnect() } catch (_: Exception) {}
    }

    companion object {
        const val SERVER_URL = "https://your-domain.com"
    }
}
