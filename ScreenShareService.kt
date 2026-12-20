package com.family.screensafety

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.projection.MediaProjection
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import io.socket.client.IO
import io.socket.client.Socket
import org.json.JSONObject
import org.webrtc.Camera2Enumerator
import org.webrtc.DataChannel
import org.webrtc.DefaultVideoDecoderFactory
import org.webrtc.DefaultVideoEncoderFactory
import org.webrtc.EglBase
import org.webrtc.IceCandidate
import org.webrtc.MediaConstraints
import org.webrtc.MediaStream
import org.webrtc.PeerConnection
import org.webrtc.PeerConnectionFactory
import org.webrtc.RtpReceiver
import org.webrtc.ScreenCapturerAndroid
import org.webrtc.SdpObserver
import org.webrtc.SessionDescription
import org.webrtc.SurfaceTextureHelper
import org.webrtc.VideoCapturer
import org.webrtc.VideoSource
import org.webrtc.VideoTrack

class ScreenShareService : Service() {

    private var socket: Socket? = null
    private var deviceId: String? = null
    private var ownerToken: String? = null
    private var serverUrl: String? = null
    private var currentViewerId: String? = null

    private var eglBase: EglBase? = null
    private var peerConnectionFactory: PeerConnectionFactory? = null
    private var peerConnection: PeerConnection? = null
    private var surfaceTextureHelper: SurfaceTextureHelper? = null
    private var videoCapturer: VideoCapturer? = null
    private var videoSource: VideoSource? = null
    private var videoTrack: VideoTrack? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        initWebRtc()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: return START_NOT_STICKY

        when (action) {
            ACTION_START_SCREEN -> {
                readExtras(intent)
                val projectionData: Intent? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra("data", Intent::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    intent.getParcelableExtra("data")
                }
                if (projectionData == null) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                startForegroundWithType(
                    "Sharing screen",
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    } else {
                        0
                    }
                )
                connectSocketIfNeeded()
                startScreenCapture(projectionData)
            }

            ACTION_START_CAMERA -> {
                readExtras(intent)
                val source = intent.getStringExtra("source") ?: "front"
                startForegroundWithType(
                    if (source == "front") "Sharing front camera" else "Sharing back camera",
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
                    } else {
                        0
                    }
                )
                connectSocketIfNeeded()
                startCameraCapture(source == "front")
            }

            ACTION_STOP -> {
                notifyStopped()
                releaseMedia()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }

        return START_NOT_STICKY
    }

    private fun readExtras(intent: Intent) {
        intent.getStringExtra("deviceId")?.let { deviceId = it }
        intent.getStringExtra("ownerToken")?.let { ownerToken = it }
        intent.getStringExtra("serverUrl")?.let { serverUrl = it }
        intent.getStringExtra("viewerId")?.let { currentViewerId = it }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Family Screen Safety",
                NotificationManager.IMPORTANCE_LOW
            )
            val manager = getSystemService(NotificationManager::class.java)
            manager.createNotificationChannel(channel)
        }
    }

    private fun startForegroundWithType(text: String, serviceType: Int) {
        val notification: Notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Family Screen Safety")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setOngoing(true)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && serviceType != 0) {
            startForeground(NOTIFICATION_ID, notification, serviceType)
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun initWebRtc() {
        val options = PeerConnectionFactory.InitializationOptions.builder(applicationContext)
            .createInitializationOptions()
        PeerConnectionFactory.initialize(options)

        eglBase = EglBase.create()
        val encoderFactory = DefaultVideoEncoderFactory(eglBase!!.eglBaseContext, true, true)
        val decoderFactory = DefaultVideoDecoderFactory(eglBase!!.eglBaseContext)

        peerConnectionFactory = PeerConnectionFactory.builder()
            .setVideoEncoderFactory(encoderFactory)
            .setVideoDecoderFactory(decoderFactory)
            .createPeerConnectionFactory()
    }

    private fun connectSocketIfNeeded() {
        val url = serverUrl ?: return
        if (socket != null && socket!!.connected()) {
            return
        }
        try {
            socket?.disconnect()
            val s = IO.socket(url)
            socket = s

            s.on(Socket.EVENT_CONNECT) {
                val payload = JSONObject().apply {
                    put("deviceId", deviceId)
                    put("ownerToken", ownerToken)
                }
                s.emit("device:join", payload)
            }

            s.on("viewer:request") { args ->
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val obj = args[0] as JSONObject
                    currentViewerId = obj.optString("viewerId", currentViewerId)
                    videoTrack?.let { sendOfferToViewer(it) }
                }
            }

            s.on("viewer:stop") {
                notifyStopped()
                releaseMedia()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }

            s.on("signal:answer") { args ->
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val obj = args[0] as JSONObject
                    val sdpObj = obj.optJSONObject("sdp") ?: return@on
                    val sdpStr = sdpObj.optString("sdp")
                    val answer = SessionDescription(SessionDescription.Type.ANSWER, sdpStr)
                    peerConnection?.setRemoteDescription(NoOpSdpObserver(), answer)
                }
            }

            s.on("signal:ice") { args ->
                if (args.isNotEmpty() && args[0] is JSONObject) {
                    val obj = args[0] as JSONObject
                    val candObj = obj.optJSONObject("candidate") ?: return@on
                    val candidate = IceCandidate(
                        candObj.optString("sdpMid"),
                        candObj.optInt("sdpMLineIndex"),
                        candObj.optString("candidate")
                    )
                    peerConnection?.addIceCandidate(candidate)
                }
            }

            s.connect()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun startScreenCapture(projectionData: Intent) {
        releaseCapturerOnly()
        val capturer = ScreenCapturerAndroid(projectionData, object : MediaProjection.Callback() {
            override fun onStop() {
                super.onStop()
                notifyStopped()
                releaseMedia()
                stopSelf()
            }
        })
        attachVideoTrack(capturer, 720, 1280, 15)
    }

    private fun startCameraCapture(useFront: Boolean) {
        releaseCapturerOnly()
        val enumerator = Camera2Enumerator(applicationContext)
        val deviceName = enumerator.deviceNames.firstOrNull { name ->
            if (useFront) enumerator.isFrontFacing(name) else enumerator.isBackFacing(name)
        } ?: enumerator.deviceNames.firstOrNull() ?: return

        val capturer = enumerator.createCapturer(deviceName, null) ?: return
        attachVideoTrack(capturer, 640, 480, 24)
    }

    private fun attachVideoTrack(capturer: VideoCapturer, width: Int, height: Int, fps: Int) {
        val factory = peerConnectionFactory ?: return
        val egl = eglBase ?: return

        videoCapturer = capturer
        surfaceTextureHelper = SurfaceTextureHelper.create("CaptureThread", egl.eglBaseContext)
        videoSource = factory.createVideoSource(capturer.isScreencast)
        capturer.initialize(surfaceTextureHelper, applicationContext, videoSource!!.capturerObserver)
        capturer.startCapture(width, height, fps)

        val track = factory.createVideoTrack("FSS_VIDEO_TRACK", videoSource)
        track.setEnabled(true)
        videoTrack = track

        sendOfferToViewer(track)
    }

    private fun sendOfferToViewer(track: VideoTrack) {
        val factory = peerConnectionFactory ?: return
        closePeerConnection()

        val iceServers = listOf(
            PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer(),
            PeerConnection.IceServer.builder("stun:stun1.l.google.com:19302").createIceServer()
        )
        val rtcConfig = PeerConnection.RTCConfiguration(iceServers)

        peerConnection = factory.createPeerConnection(rtcConfig, object : PeerConnection.Observer {
            override fun onSignalingChange(state: PeerConnection.SignalingState?) {}
            override fun onIceConnectionChange(state: PeerConnection.IceConnectionState?) {}
            override fun onIceConnectionReceivingChange(receiving: Boolean) {}
            override fun onIceGatheringChange(state: PeerConnection.IceGatheringState?) {}
            override fun onIceCandidate(candidate: IceCandidate?) {
                if (candidate == null) return
                val candJson = JSONObject().apply {
                    put("sdpMid", candidate.sdpMid)
                    put("sdpMLineIndex", candidate.sdpMLineIndex)
                    put("candidate", candidate.sdp)
                }
                val payload = JSONObject().apply {
                    currentViewerId?.let { put("targetId", it) }
                    put("deviceId", deviceId)
                    put("candidate", candJson)
                }
                socket?.emit("signal:ice", payload)
            }
            override fun onIceCandidatesRemoved(candidates: Array<out IceCandidate>?) {}
            override fun onAddStream(stream: MediaStream?) {}
            override fun onRemoveStream(stream: MediaStream?) {}
            override fun onDataChannel(channel: DataChannel?) {}
            override fun onRenegotiationNeeded() {}
            override fun onAddTrack(receiver: RtpReceiver?, streams: Array<out MediaStream>?) {}
        })

        peerConnection?.addTrack(track, listOf("FSS_STREAM"))

        val constraints = MediaConstraints()
        peerConnection?.createOffer(object : SdpObserver {
            override fun onCreateSuccess(desc: SessionDescription?) {
                if (desc == null) return
                peerConnection?.setLocalDescription(NoOpSdpObserver(), desc)
                val sdpJson = JSONObject().apply {
                    put("type", "offer")
                    put("sdp", desc.description)
                }
                val payload = JSONObject().apply {
                    currentViewerId?.let { put("targetId", it) }
                    put("deviceId", deviceId)
                    put("sdp", sdpJson)
                }
                socket?.emit("signal:offer", payload)
            }
            override fun onSetSuccess() {}
            override fun onCreateFailure(error: String?) {}
            override fun onSetFailure(error: String?) {}
        }, constraints)
    }

    private fun notifyStopped() {
        socket?.emit("device:stopped")
    }

    private fun closePeerConnection() {
        try {
            peerConnection?.close()
            peerConnection?.dispose()
        } catch (_: Exception) {}
        peerConnection = null
    }

    private fun releaseCapturerOnly() {
        try {
            videoCapturer?.stopCapture()
            videoCapturer?.dispose()
        } catch (_: Exception) {}
        videoCapturer = null

        try {
            videoTrack?.dispose()
        } catch (_: Exception) {}
        videoTrack = null

        try {
            videoSource?.dispose()
        } catch (_: Exception) {}
        videoSource = null

        try {
            surfaceTextureHelper?.dispose()
        } catch (_: Exception) {}
        surfaceTextureHelper = null
    }

    private fun releaseMedia() {
        closePeerConnection()
        releaseCapturerOnly()
    }

    override fun onDestroy() {
        super.onDestroy()
        releaseMedia()
        try { socket?.disconnect() } catch (_: Exception) {}
        try { peerConnectionFactory?.dispose() } catch (_: Exception) {}
        try { eglBase?.release() } catch (_: Exception) {}
    }

    private open class NoOpSdpObserver : SdpObserver {
        override fun onCreateSuccess(p0: SessionDescription?) {}
        override fun onSetSuccess() {}
        override fun onCreateFailure(p0: String?) {}
        override fun onSetFailure(p0: String?) {}
    }

    companion object {
        const val ACTION_START_SCREEN = "com.family.screensafety.START_SCREEN"
        const val ACTION_START_CAMERA = "com.family.screensafety.START_CAMERA"
        const val ACTION_STOP = "com.family.screensafety.STOP"
        private const val CHANNEL_ID = "fss_share_channel"
        private const val NOTIFICATION_ID = 1001
    }
}
