package ai.freefall.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.SystemClock
import android.util.DisplayMetrics
import android.view.WindowManager
import android.widget.Toast
import androidx.core.app.NotificationCompat
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.max

class FreefallSessionService : Service() {
    companion object {
        const val ACTION_START = "ai.freefall.android.START"
        const val ACTION_STOP = "ai.freefall.android.STOP"
        const val ACTION_SEND_TEXT = "ai.freefall.android.SEND_TEXT"
        const val ACTION_COMMAND_DECISION = "ai.freefall.android.COMMAND_DECISION"
        const val ACTION_CONFIRM_DECISION = "ai.freefall.android.CONFIRM_DECISION"
        const val ACTION_STATUS = "ai.freefall.android.STATUS"
        const val ACTION_APPROVAL_REQUEST = "ai.freefall.android.APPROVAL_REQUEST"
        const val ACTION_CONFIRM_REQUEST = "ai.freefall.android.CONFIRM_REQUEST"
        const val ACTION_STOPPED = "ai.freefall.android.STOPPED"
        private const val CHANNEL_ID = "freefall_session"
        private const val NOTIFICATION_ID = 4201
        private const val FRAME_INTERVAL_MS = 1500L
        private const val MAX_FRAME_EDGE = 1280
        @Volatile private var sessionActive = false
        fun isSessionActive(context: Context): Boolean = sessionActive
    }

    private val http = OkHttpClient.Builder()
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()
    private var socket: WebSocket? = null
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var serverSession: String? = null
    private var endpointHost = "Freefall brain"
    private var allowActions = false
    private var frameSeq = 0
    private var lastFrameAt = 0L
    private var screenWidth = 0
    private var screenHeight = 0
    private var lastSentWidth = 0
    private var lastSentHeight = 0
    private var stopped = false
    private var pendingCommands = mutableSetOf<String>()
    private val queuedCommands = java.util.ArrayDeque<JSONObject>()
    private var pendingConfirmations = mutableSetOf<String>()
    private var visiblePendingCommandId: String? = null
    private var visiblePendingCommandLine: String? = null
    private val mainHandler = Handler(mainLooper)

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> stopSession("আপনার অনুরোধে সেশন বন্ধ করা হয়েছে।")
            ACTION_SEND_TEXT -> sendText(intent.getStringExtra("text").orEmpty())
            ACTION_COMMAND_DECISION -> decideCommand(intent.getStringExtra("cmd_id"), intent.getBooleanExtra("approved", false))
            ACTION_CONFIRM_DECISION -> decideConfirmation(intent.getStringExtra("confirm_id"), intent.getBooleanExtra("approved", false))
        }
        return START_NOT_STICKY
    }

    private fun startSession(intent: Intent) {
        if (projection != null || socket != null) {
            announce("একটি Freefall session ইতিমধ্যে চলছে; নতুন সেশন শুরু করা হয়নি। আগে Stop চাপুন।")
            return
        }
        stopped = false
        sessionActive = true
        allowActions = intent.getBooleanExtra("allow_actions", false)
        val url = intent.getStringExtra("endpoint") ?: run {
            stopSession("Brain URL পাওয়া যায়নি।")
            return
        }
        endpointHost = runCatching { java.net.URI(url).host ?: "Freefall brain" }.getOrDefault("Freefall brain")
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification("স্ক্রিন শেয়ার হচ্ছে · $endpointHost"))
        announce("System screen-share অনুমতি দেওয়া হয়েছে; secure brain-এ সংযোগ হচ্ছে।")

        val resultCode = intent.getIntExtra("result_code", 0)
        val resultData = projectionIntent(intent)
        if (resultData == null) {
            stopSession("স্ক্রিন-অনুমতির token নেই; সেশন বন্ধ।")
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = runCatching { manager.getMediaProjection(resultCode, resultData) }.getOrNull()
        if (projection == null) {
            stopSession("Android স্ক্রিন capture চালু করতে পারেনি।")
            return
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { if (!stopped) stopSession("Android-এর screen-sharing permission বন্ধ হয়েছে।") }
        }, mainHandler)
        startCapture()
        connect(url)
    }

    @Suppress("DEPRECATION")
    private fun projectionIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("projection_data", Intent::class.java)
        else intent.getParcelableExtra("projection_data")

    private fun connect(url: String) {
        val request = runCatching { Request.Builder().url(url).build() }.getOrElse {
            stopSession("Brain URL গ্রহণযোগ্য নয়; screen share বন্ধ করা হয়েছে।")
            return
        }
        socket = http.newWebSocket(request, object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                sendEnvelope("session.create", JSONObject().apply {
                    put("client", "Freefall Android/0.1.0")
                    put("modes", JSONArray().put("dry-run").put("drive"))
                    put("mode", if (allowActions) "drive" else "dry-run")
                    put("input_backend", "android-accessibility")
                    put("drive_consent", allowActions)
                    put("capture", "screen")
                    put("confirmations", true)
                }, includeSession = false)
                announce("Brain-এ যুক্ত; Freefall-এর session handshake-এর অপেক্ষায়।")
                mainHandler.postDelayed({
                    if (serverSession == null && !stopped) stopSession("Freefall brain handshake সময়মতো আসেনি; screen share বন্ধ।")
                }, 15_000L)
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                runCatching { handleEnvelope(JSONObject(text)) }
                    .onFailure { announce("Brain message পড়তে সমস্যা হয়েছে; কোনো action চালানো হয়নি।") }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                // Spoken audio is intentionally not enabled in this first Android client.
                announce("Brain থেকে audio এসেছে; এই prototype-এ তা বাজানো হয় না।")
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                stopSession("Brain সংযোগ ব্যর্থ: ${t.message ?: "network error"}; screen share বন্ধ করা হয়েছে।")
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                stopSession("Brain সংযোগ বন্ধ হয়েছে।")
            }
        })
    }

    private fun handleEnvelope(env: JSONObject) {
        val type = env.optString("type")
        if (type != "session.created") {
            val acceptedSession = serverSession
            if (acceptedSession.isNullOrBlank() || env.optString("session") != acceptedSession) return
        }
        when (type) {
            "session.created" -> {
                val data = env.optJSONObject("data")
                val createdSession = data?.optString("session")
                val brainName = data?.optString("brain")
                if (createdSession.isNullOrBlank() || brainName.isNullOrBlank()) {
                    stopSession("Brain-এর session response অসম্পূর্ণ; নিরাপত্তার জন্য বন্ধ।")
                } else {
                    serverSession = createdSession
                    announce("Freefall brain session তৈরি হয়েছে।")
                }
            }
            "computer.commands" -> {
                val commands = env.optJSONObject("data")?.optJSONArray("cmds") ?: return
                for (i in 0 until commands.length()) {
                    val command = commands.optJSONObject(i) ?: continue
                    onBrainCommand(command)
                }
            }
            "confirm.request" -> {
                val data = env.optJSONObject("data") ?: return
                val id = data.optString("confirm_id")
                if (id.isNotBlank() && pendingConfirmations.add(id)) {
                    val summary = data.optString("summary", "Freefall একটি action নিশ্চিত করতে বলছে")
                    broadcast(ACTION_CONFIRM_REQUEST) {
                        putExtra("confirm_id", id)
                        putExtra("summary", summary)
                    }
                    mainHandler.postDelayed({
                        if (pendingConfirmations.remove(id)) sendConfirmation(id, false)
                    }, 20_000L)
                }
            }
            "error" -> announce("Freefall brain একটি error পাঠিয়েছে।")
        }
    }

    private fun onBrainCommand(command: JSONObject) {
        val cmdId = command.optString("cmd_id")
        val line = command.optString("line")
        if (cmdId.isBlank() || line.isBlank()) return
        val requestedMode = command.optString("mode", if (allowActions) "drive" else "dry-run")
        if (!allowActions || requestedMode != "drive") {
            sendCommandResult(cmdId, true, null, JSONObject().apply {
                put("via", "dry-run")
                put("planned", JSONArray().put(line))
            })
            return
        }
        if (pendingCommands.isNotEmpty()) {
            if (queuedCommands.size >= 8) sendCommandResult(cmdId, false, "approval_queue_full", null)
            else queuedCommands.addLast(JSONObject(command.toString()))
            return
        }
        requestCommandApproval(command)
    }

    private fun requestCommandApproval(command: JSONObject) {
        val cmdId = command.optString("cmd_id")
        val line = command.optString("line")
        if (cmdId.isBlank() || line.isBlank() || !pendingCommands.add(cmdId)) return
        pendingLineById[cmdId] = line
        visiblePendingCommandId = cmdId
        visiblePendingCommandLine = line
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification("কাজের জন্য আপনার অনুমতি অপেক্ষায়"))
        broadcast(ACTION_APPROVAL_REQUEST) {
            putExtra("cmd_id", cmdId)
            putExtra("line", line)
        }
        mainHandler.postDelayed({
            if (pendingCommands.remove(cmdId)) {
                pendingLineById.remove(cmdId)
                clearVisiblePending(cmdId)
                sendCommandResult(cmdId, false, "user_confirmation_timeout", null)
                rejectQueuedCommands("previous_action_not_approved")
            }
        }, 20_000L)
    }

    private fun decideCommand(cmdId: String?, approved: Boolean) {
        if (cmdId.isNullOrBlank() || !pendingCommands.remove(cmdId)) return
        clearVisiblePending(cmdId)
        if (!approved || !allowActions || stopped) {
            pendingLineById.remove(cmdId)
            sendCommandResult(cmdId, false, "user_denied", null)
            rejectQueuedCommands("previous_action_not_approved")
            return
        }
        // The approval is bound to one exact line; never execute a modified/replayed request.
        val line = pendingLineById.remove(cmdId)
        if (line == null) {
            sendCommandResult(cmdId, false, "missing_approved_command", null)
            rejectQueuedCommands("previous_action_failed")
            return
        }
        val scaleX = if (lastSentWidth > 0) screenWidth.toFloat() / lastSentWidth else 1f
        val scaleY = if (lastSentHeight > 0) screenHeight.toFloat() / lastSentHeight else 1f
        val result = FreefallAccessibilityService.instance?.performApprovedCommand(line, scaleX, scaleY)
        if (result == null) {
            sendCommandResult(cmdId, false, "accessibility_service_unavailable", null)
            rejectQueuedCommands("previous_action_failed")
        } else if (result.ok) {
            sendCommandResult(cmdId, true, null, JSONObject().apply { put("via", result.via) })
            processNextQueuedCommand()
        } else {
            sendCommandResult(cmdId, false, result.error ?: "unsupported_command", null)
            rejectQueuedCommands("previous_action_failed")
        }
    }

    private fun processNextQueuedCommand() {
        if (pendingCommands.isNotEmpty() || queuedCommands.isEmpty() || stopped) return
        requestCommandApproval(queuedCommands.removeFirst())
    }

    private fun rejectQueuedCommands(reason: String) {
        while (queuedCommands.isNotEmpty()) {
            val command = queuedCommands.removeFirst()
            sendCommandResult(command.optString("cmd_id"), false, reason, null)
        }
    }

    private val pendingLineById = mutableMapOf<String, String>()

    private fun decideConfirmation(confirmId: String?, approved: Boolean) {
        if (confirmId.isNullOrBlank() || !pendingConfirmations.remove(confirmId)) return
        sendConfirmation(confirmId, approved)
    }

    private fun sendConfirmation(id: String, approved: Boolean) {
        sendEnvelope("confirm.reply", JSONObject().apply {
            put("confirm_id", id)
            put("approved", approved)
        })
    }

    private fun sendText(text: String) {
        if (text.isBlank()) return
        if (serverSession == null) {
            announce("Brain session এখনো প্রস্তুত নয়; অনুরোধ পাঠানো হয়নি।")
            return
        }
        sendEnvelope("input.text.append", JSONObject().put("text", text))
    }

    private fun sendCommandResult(cmdId: String, ok: Boolean, error: String?, observed: JSONObject?) {
        val result = JSONObject().apply {
            put("cmd_id", cmdId)
            put("ok", ok)
            put("at", elapsedSeconds())
            if (error != null) put("error", error)
            if (observed != null) put("observed", observed)
        }
        sendEnvelope("computer.command.results", JSONObject().put("results", JSONArray().put(result)))
    }

    private fun sendEnvelope(type: String, data: JSONObject, includeSession: Boolean = true) {
        val current = socket ?: return
        val env = JSONObject().apply {
            put("type", type)
            put("id", UUID.randomUUID().toString())
            put("session", if (includeSession) serverSession ?: JSONObject.NULL else JSONObject.NULL)
            put("ts", elapsedSeconds())
            put("data", data)
        }
        current.send(env.toString())
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        val width = metrics.widthPixels
        val height = metrics.heightPixels
        screenWidth = width
        screenHeight = height
        if (width <= 0 || height <= 0) {
            stopSession("স্ক্রিনের মাপ পাওয়া যায়নি; capture বন্ধ।")
            return
        }
        captureThread = HandlerThread("freefall-screen-capture").apply { start() }
        captureHandler = Handler(captureThread!!.looper)
        reader = ImageReader.newInstance(width, height, PixelFormat.RGBA_8888, 3)
        reader?.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                val now = SystemClock.elapsedRealtime()
                if (now - lastFrameAt < FRAME_INTERVAL_MS || serverSession == null || stopped) return@setOnImageAvailableListener
                lastFrameAt = now
                val raw = imageToBitmap(image) ?: return@setOnImageAvailableListener
                val access = FreefallAccessibilityService.instance
                if (access == null || !access.maskPasswordFields(raw)) {
                    raw.recycle()
                    announce("Accessibility/password masking প্রস্তুত নয়; নিরাপদে screen frame পাঠানো হয়নি।")
                    return@setOnImageAvailableListener
                }
                val scaled = scaleForTransport(raw)
                if (scaled !== raw) raw.recycle()
                val sentWidth = scaled.width
                val sentHeight = scaled.height
                val jpeg = java.io.ByteArrayOutputStream().use { out ->
                    scaled.compress(Bitmap.CompressFormat.JPEG, 65, out)
                    scaled.recycle()
                    out.toByteArray()
                }
                sendFrame(jpeg, sentWidth, sentHeight)
            } finally {
                image.close()
            }
        }, captureHandler)
        val density = metrics.densityDpi
        virtualDisplay = projection?.createVirtualDisplay(
            "Freefall Android user-approved screen share",
            width,
            height,
            density,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface,
            null,
            captureHandler
        )
        if (virtualDisplay == null) stopSession("Android virtual display তৈরি হয়নি; সেশন বন্ধ।")
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val pixelStride = plane.pixelStride
        val rowStride = plane.rowStride
        val rowPadding = rowStride - pixelStride * image.width
        val paddedWidth = image.width + max(0, rowPadding / pixelStride)
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        val result = if (paddedWidth == image.width) padded else Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { padded.recycle() }
        return result
    }

    private fun scaleForTransport(bitmap: Bitmap): Bitmap {
        val edge = max(bitmap.width, bitmap.height)
        if (edge <= MAX_FRAME_EDGE) return bitmap
        val ratio = MAX_FRAME_EDGE.toFloat() / edge.toFloat()
        val result = Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
        bitmap.recycle()
        return result
    }

    private fun sendFrame(jpeg: ByteArray, width: Int, height: Int) {
        val current = socket ?: return
        lastSentWidth = width
        lastSentHeight = height
        val seq = ++frameSeq
        val ts = elapsedSeconds()
        val bytes = ByteBuffer.allocate(13 + jpeg.size).order(ByteOrder.BIG_ENDIAN)
            .put(1.toByte()) // Freefall protocol media kind 1 = JPEG screen frame
            .putDouble(ts)
            .putInt(seq)
            .put(jpeg)
            .array()
        current.send(ByteString.of(*bytes))
        sendEnvelope("media.frame.meta", JSONObject().apply {
            put("seq", seq)
            put("width", width)
            put("height", height)
            put("display", 1)
            put("scale", 1.0)
            put("captured", ts)
        })
    }

    private fun stopSession(message: String, broadcast: Boolean = true) {
        if (stopped && projection == null && socket == null) return
        stopped = true
        sessionActive = false
        mainHandler.removeCallbacksAndMessages(null)
        pendingCommands.clear()
        pendingLineById.clear()
        queuedCommands.clear()
        pendingConfirmations.clear()
        socket?.close(1000, "user stopped")
        socket = null
        serverSession = null
        virtualDisplay?.release()
        virtualDisplay = null
        reader?.close()
        reader = null
        captureThread?.quitSafely()
        captureThread = null
        captureHandler = null
        projection?.stop()
        projection = null
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
        if (broadcast) broadcast(ACTION_STOPPED) { putExtra("message", message) }
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Freefall screen session", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Visible indicator and stop control while Freefall Android shares your screen"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun clearVisiblePending(cmdId: String) {
        if (visiblePendingCommandId == cmdId) {
            visiblePendingCommandId = null
            visiblePendingCommandLine = null
            if (projection != null && !stopped) {
                getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification("স্ক্রিন শেয়ার হচ্ছে · $endpointHost"))
            }
        }
    }

    private fun notification(text: String): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(if (visiblePendingCommandId == null) "Freefall Android চালু" else "Freefall কাজের অনুমতি চাইছে")
            .setContentText(visiblePendingCommandLine ?: text)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
        val pendingId = visiblePendingCommandId
        if (pendingId != null) {
            val allow = PendingIntent.getService(
                this, pendingId.hashCode(),
                Intent(this, FreefallSessionService::class.java)
                    .setAction(ACTION_COMMAND_DECISION)
                    .putExtra("cmd_id", pendingId)
                    .putExtra("approved", true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val deny = PendingIntent.getService(
                this, pendingId.hashCode() xor 0x55AA,
                Intent(this, FreefallSessionService::class.java)
                    .setAction(ACTION_COMMAND_DECISION)
                    .putExtra("cmd_id", pendingId)
                    .putExtra("approved", false),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_send, "এই কাজটি Allow", allow)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Deny", deny)
        }
        val stopIntent = PendingIntent.getService(
            this, 22,
            Intent(this, FreefallSessionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(android.R.drawable.ic_media_pause, "Stop", stopIntent)
        return builder.build()
    }

    private fun announce(message: String) {
        broadcast(ACTION_STATUS) { putExtra("message", message) }
        if (projection != null && !stopped) {
            getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(message))
        }
    }

    private inline fun broadcast(action: String, extras: Intent.() -> Unit) {
        sendBroadcast(Intent(action).setPackage(packageName).apply(extras))
    }

    private fun elapsedSeconds() = SystemClock.elapsedRealtimeNanos() / 1_000_000_000.0

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSession("Freefall Android app swipe করে বন্ধ করা হয়েছে; session থামানো হয়েছে।")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (!stopped) stopSession("Freefall Android সেশন বন্ধ।", broadcast = false)
        http.dispatcher.cancelAll()
        super.onDestroy()
    }
}
