package ai.freefall.android

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import androidx.core.app.NotificationCompat
import androidx.core.app.RemoteInput
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.max

class ApiAgentService : Service() {
    companion object {
        const val ACTION_START = "ai.freefall.android.API_START"
        const val ACTION_STOP = "ai.freefall.android.API_STOP"
        const val ACTION_SEND_TASK = "ai.freefall.android.API_SEND_TASK"
        const val ACTION_DECISION = "ai.freefall.android.API_ACTION_DECISION"
        const val ACTION_STATUS = "ai.freefall.android.API_STATUS"
        const val ACTION_APPROVAL_REQUEST = "ai.freefall.android.API_APPROVAL_REQUEST"
        const val ACTION_STOPPED = "ai.freefall.android.API_STOPPED"
        private const val CHANNEL_ID = "freefall_ai_session"
        private const val NOTIFICATION_ID = 5201
        private const val MAX_FRAME_EDGE = 1280
        private const val FRAME_INTERVAL_MS = 1200L
        private const val REMOTE_TASK_KEY = "task_text"
        @Volatile private var sessionActive = false
        fun isSessionActive(context: Context): Boolean = sessionActive
    }

    private data class PendingAction(val id: String, val action: AgentAction)

    private val api = AgentApiClient()
    private var taskExecutor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(mainLooper)
    private val lock = Any()
    private var projection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var reader: ImageReader? = null
    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var latestJpeg: ByteArray? = null
    private var latestFrameAt = 0L
    private var frameWidth = 0
    private var frameHeight = 0
    private var screenWidth = 0
    private var screenHeight = 0
    @Volatile private var allowActions = false
    private var provider = "gemini"
    private var model = "gemini-2.5-flash"
    private var endpointName = ""
    private var stopped = false
    @Volatile private var taskRunning = false
    @Volatile private var pendingAction: PendingAction? = null
    @Volatile private var actionLatch: CountDownLatch? = null
    @Volatile private var actionApproved = false
    private var notificationActionLabel: String? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START -> startSession(intent)
            ACTION_STOP -> stopSession("Session user-এর অনুরোধে থামানো হয়েছে।")
            ACTION_SEND_TASK -> {
                val inlineText = RemoteInput.getResultsFromIntent(intent)?.getCharSequence(REMOTE_TASK_KEY)?.toString()
                if (intent.getBooleanExtra("from_notification", false) && inlineText.isNullOrBlank()) {
                    announce("Ask AI reply খালি; কোনো task পাঠানো হয়নি।")
                } else {
                    startAgentTask(inlineText ?: intent.getStringExtra("text").orEmpty(), intent.getBooleanExtra("from_notification", false))
                }
            }
            ACTION_DECISION -> decidePendingAction(
                intent.getStringExtra("action_id"),
                intent.getBooleanExtra("approved", false)
            )
        }
        return START_NOT_STICKY
    }

    private fun startSession(intent: Intent) {
        if (projection != null || sessionActive) {
            announce("একটি AI session চলছে; নতুন session শুরু হয়নি।")
            return
        }
        stopped = false
        if (taskExecutor.isShutdown) taskExecutor = Executors.newSingleThreadExecutor()
        sessionActive = true
        provider = intent.getStringExtra("provider") ?: "gemini"
        model = intent.getStringExtra("model") ?: ""
        if (provider != "grok" && provider != "gemini") {
            stopSession("AI provider নির্বাচন গ্রহণযোগ্য নয়।")
            return
        }
        allowActions = intent.getBooleanExtra("allow_actions", false)
        endpointName = if (provider == "grok") "Grok · xAI" else "Gemini · Google"
        if (model.isBlank() || SecureKeyStore.read(this, provider).isNullOrBlank()) {
            stopSession("$endpointName-এর API key বা model ID পাওয়া যায়নি।")
            return
        }
        createNotificationChannel()
        startForeground(NOTIFICATION_ID, notification("User-approved screen session · $endpointName"))
        val resultCode = intent.getIntExtra("result_code", 0)
        val resultData = projectionIntent(intent)
        if (resultData == null) {
            stopSession("Screen-share permission token নেই; session বন্ধ।")
            return
        }
        val manager = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        projection = runCatching { manager.getMediaProjection(resultCode, resultData) }.getOrNull()
        if (projection == null) {
            stopSession("Android screen capture শুরু করতে পারেনি।")
            return
        }
        projection?.registerCallback(object : MediaProjection.Callback() {
            override fun onStop() { if (!stopped) stopSession("Android screen-sharing permission বন্ধ হয়েছে।") }
        }, mainHandler)
        startCapture()
        announce("$endpointName প্রস্তুত। Task পাঠালে তবেই বর্তমান screen provider-এ যাবে।")
    }

    @Suppress("DEPRECATION")
    private fun projectionIntent(intent: Intent): Intent? =
        if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra("projection_data", Intent::class.java)
        else intent.getParcelableExtra("projection_data")

    private fun startAgentTask(goal: String, waitForFreshFrame: Boolean = false) {
        val safeGoal = goal.trim().take(1200)
        if (safeGoal.isBlank()) return
        if (!sessionActive || stopped) {
            announce("আগে screen-share permission দিয়ে session চালু করুন।")
            return
        }
        if (waitForFreshFrame && !allowActions) {
            announce("অন্য app-এ task পাঠাতে Action permission চালু করতে হবে।")
            return
        }
        if (taskRunning) {
            announce("একটি task চলছে; সেটি শেষ বা Stop না হওয়া পর্যন্ত অপেক্ষা করুন।")
            return
        }
        if (waitForFreshFrame && !stopped) synchronized(lock) {
            latestJpeg?.fill(0)
            latestJpeg = null
            latestFrameAt = 0L
        }
        val key = SecureKeyStore.read(this, provider)
        if (key.isNullOrBlank()) {
            announce("$endpointName API key secure storage-এ নেই; Settings-এ key সেভ করুন।")
            return
        }
        taskRunning = true
        taskExecutor.execute { runAgentLoop(safeGoal, key, waitForFreshFrame) }
    }

    private fun runAgentLoop(goal: String, apiKey: String, waitForFreshFrame: Boolean) {
        val history = mutableListOf<String>()
        var lastActionTime = if (waitForFreshFrame) SystemClock.elapsedRealtime() else latestFrameTimestamp()
        try {
            for (turnNumber in 1..12) {
                if (stopped || Thread.currentThread().isInterrupted) break
                announce("$endpointName screen বুঝছে · ধাপ $turnNumber/12")
                val frame = awaitFrame(afterTime = lastActionTime)
                if (frame == null) {
                    announce("নতুন নিরাপদ screen frame পাওয়া যায়নি; task থামানো হয়েছে।")
                    break
                }
                val decision = api.nextTurn(
                    provider = provider,
                    model = model,
                    apiKey = apiKey,
                    goal = goal,
                    history = history.toList(),
                    jpeg = frame.first,
                    frameWidth = frame.second,
                    frameHeight = frame.third
                )
                if (decision.done) {
                    announce(decision.message.ifBlank { "Task সম্পন্ন হয়েছে।" })
                    break
                }
                val action = decision.action
                if (action == null) {
                    announce(decision.message.ifBlank { "AI কোনো action দেয়নি; কিছু চালানো হয়নি।" })
                    break
                }
                if (!allowActions) {
                    announce("Dry run · ${decision.message}\nপরিকল্পিত কাজ: ${action.confirmationText()}\nAction permission বন্ধ—কিছু চালানো হয়নি।")
                    break
                }
                if (action.type == "wait") {
                    Thread.sleep(action.waitMs ?: 700L)
                    history += "আগের screen update-এর জন্য অপেক্ষা করা হয়েছে।"
                    lastActionTime = SystemClock.elapsedRealtime()
                    continue
                }
                announce(decision.message.ifBlank { "একটি action-এর জন্য আপনার অনুমতি অপেক্ষায়।" })
                if (!requestAndWaitForApproval(action)) {
                    announce("Action অনুমোদিত হয়নি; নিরাপত্তার জন্য task থামানো হয়েছে।")
                    break
                }
                history += when (action.type) {
                    "type" -> "অনুমোদিত text field-এ লেখা হয়েছে।"
                    else -> action.confirmationText()
                }
                lastActionTime = SystemClock.elapsedRealtime()
            }
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
        } catch (e: Exception) {
            if (!stopped) announce(e.message?.take(240) ?: "AI provider request ব্যর্থ; task থামানো হয়েছে।")
        } finally {
            taskRunning = false
        }
    }

    private fun requestAndWaitForApproval(action: AgentAction): Boolean {
        val id = UUID.randomUUID().toString()
        val latch = CountDownLatch(1)
        synchronized(lock) {
            pendingAction = PendingAction(id, action)
            actionLatch = latch
            actionApproved = false
            notificationActionLabel = action.confirmationText().take(160)
        }
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification("Action-এ আপনার অনুমতি প্রয়োজন"))
        broadcast(ACTION_APPROVAL_REQUEST) {
            putExtra("action_id", id)
            putExtra("summary", action.confirmationText())
        }
        val answered = latch.await(25, TimeUnit.SECONDS)
        if (!answered) {
            synchronized(lock) {
                if (pendingAction?.id == id) {
                    pendingAction = null
                    actionLatch = null
                    notificationActionLabel = null
                }
            }
            mainHandler.post { refreshNotification("সময় শেষ—action অনুমোদিত হয়নি") }
            return false
        }
        return actionApproved && !stopped
    }

    private fun decidePendingAction(actionId: String?, approved: Boolean) {
        val pending = pendingAction
        if (actionId.isNullOrBlank() || pending?.id != actionId) return
        var accepted = approved && allowActions && !stopped
        if (accepted) {
            val command = pending.action.toAccessibilityCommand()
            val result = if (command == null) null else synchronized(lock) {
                if (pendingAction?.id != actionId || stopped || !allowActions) null
                else FreefallAccessibilityService.instance?.performApprovedCommand(
                    command,
                    if (frameWidth > 0) screenWidth.toFloat() / frameWidth else 1f,
                    if (frameHeight > 0) screenHeight.toFloat() / frameHeight else 1f
                )
            }
            if (result == null || !result.ok) {
                accepted = false
                announce("Action চালানো যায়নি: ${result?.error ?: "Accessibility service বন্ধ"}")
            }
        }
        synchronized(lock) {
            if (pendingAction?.id != actionId) return
            actionApproved = accepted
            pendingAction = null
            notificationActionLabel = null
            actionLatch?.countDown()
            actionLatch = null
        }
        refreshNotification(if (accepted) "Action user-এর অনুমতিতে চালানো হয়েছে" else "Action বাতিল হয়েছে")
    }

    private fun latestFrameTimestamp(): Long = synchronized(lock) { latestFrameAt }

    private fun awaitFrame(afterTime: Long): Triple<ByteArray, Int, Int>? {
        val until = SystemClock.elapsedRealtime() + 10_000L
        while (!stopped && !Thread.currentThread().isInterrupted && SystemClock.elapsedRealtime() < until) {
            synchronized(lock) {
                val jpeg = latestJpeg
                if (jpeg != null && (afterTime == 0L || latestFrameAt > afterTime)) {
                    return Triple(jpeg.copyOf(), frameWidth, frameHeight)
                }
            }
            Thread.sleep(250L)
        }
        return null
    }

    private fun startCapture() {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION")
        (getSystemService(Context.WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        screenWidth = metrics.widthPixels
        screenHeight = metrics.heightPixels
        if (screenWidth <= 0 || screenHeight <= 0) {
            stopSession("Screen-এর মাপ পাওয়া যায়নি।")
            return
        }
        captureThread = HandlerThread("freefall-approved-screen-capture").apply { start() }
        captureHandler = Handler(captureThread!!.looper)
        reader = ImageReader.newInstance(screenWidth, screenHeight, PixelFormat.RGBA_8888, 3)
        reader?.setOnImageAvailableListener({ source ->
            val image = runCatching { source.acquireLatestImage() }.getOrNull() ?: return@setOnImageAvailableListener
            try {
                if (stopped || SystemClock.elapsedRealtime() - latestFrameAt < FRAME_INTERVAL_MS) return@setOnImageAvailableListener
                val bitmap = runCatching { imageToBitmap(image) }.getOrNull() ?: return@setOnImageAvailableListener
                val accessibility = FreefallAccessibilityService.instance
                if (accessibility == null || !accessibility.maskPasswordFields(bitmap)) {
                    bitmap.recycle()
                    return@setOnImageAvailableListener
                }
                val outgoing = scaleForTransport(bitmap)
                if (outgoing !== bitmap) bitmap.recycle()
                val width = outgoing.width
                val height = outgoing.height
                val jpeg = ByteArrayOutputStream().use { out ->
                    outgoing.compress(Bitmap.CompressFormat.JPEG, 68, out)
                    outgoing.recycle()
                    out.toByteArray()
                }
                synchronized(lock) {
                    latestJpeg?.fill(0)
                    latestJpeg = jpeg
                    latestFrameAt = SystemClock.elapsedRealtime()
                    frameWidth = width
                    frameHeight = height
                }
            } finally {
                image.close()
            }
        }, captureHandler)
        virtualDisplay = projection?.createVirtualDisplay(
            "Freefall Android user-approved screen capture",
            screenWidth,
            screenHeight,
            metrics.densityDpi,
            DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
            reader?.surface,
            null,
            captureHandler
        )
        if (virtualDisplay == null) stopSession("Android virtual display তৈরি হয়নি।")
    }

    private fun imageToBitmap(image: Image): Bitmap? {
        val plane = image.planes.firstOrNull() ?: return null
        val padding = plane.rowStride - plane.pixelStride * image.width
        val paddedWidth = image.width + max(0, padding / plane.pixelStride)
        val padded = Bitmap.createBitmap(paddedWidth, image.height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        return if (paddedWidth == image.width) padded else Bitmap.createBitmap(padded, 0, 0, image.width, image.height).also { padded.recycle() }
    }

    private fun scaleForTransport(bitmap: Bitmap): Bitmap {
        val edge = max(bitmap.width, bitmap.height)
        if (edge <= MAX_FRAME_EDGE) return bitmap
        val ratio = MAX_FRAME_EDGE.toFloat() / edge
        return Bitmap.createScaledBitmap(bitmap, (bitmap.width * ratio).toInt().coerceAtLeast(1), (bitmap.height * ratio).toInt().coerceAtLeast(1), true)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL_ID, "Freefall AI session", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "User-controlled screen session, action approvals, and immediate Stop"
            }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }

    private fun notification(status: String): Notification {
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle(if (pendingAction == null) "$endpointName session active" else "Action approval required")
            .setContentText(notificationActionLabel ?: status)
            .setOngoing(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
        val pending = pendingAction
        if (pending != null) {
            val allow = PendingIntent.getService(
                this, pending.id.hashCode(),
                Intent(this, ApiAgentService::class.java).setAction(ACTION_DECISION)
                    .putExtra("action_id", pending.id).putExtra("approved", true),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            val deny = PendingIntent.getService(
                this, pending.id.hashCode() xor 0x55AA,
                Intent(this, ApiAgentService::class.java).setAction(ACTION_DECISION)
                    .putExtra("action_id", pending.id).putExtra("approved", false),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            builder.addAction(android.R.drawable.ic_menu_send, "Allow this step", allow)
                .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Deny", deny)
        }
        val ask = PendingIntent.getService(
            this, 5203,
            Intent(this, ApiAgentService::class.java)
                .setAction(ACTION_SEND_TASK)
                .putExtra("from_notification", true),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
        )
        val inlineTask = RemoteInput.Builder(REMOTE_TASK_KEY)
            .setLabel("বর্তমান app-এ AI-কে কী করতে বলবেন?")
            .build()
        builder.addAction(
            NotificationCompat.Action.Builder(android.R.drawable.ic_menu_edit, "Ask AI", ask)
                .addRemoteInput(inlineTask)
                .setAllowGeneratedReplies(false)
                .build()
        )
        val stop = PendingIntent.getService(
            this, 5202,
            Intent(this, ApiAgentService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        builder.addAction(android.R.drawable.ic_media_pause, "Stop", stop)
        return builder.build()
    }

    private fun refreshNotification(status: String) {
        if (sessionActive && !stopped) getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, notification(status))
    }

    private fun announce(message: String) {
        broadcast(ACTION_STATUS) { putExtra("message", message) }
        refreshNotification(message)
    }

    private inline fun broadcast(action: String, extras: Intent.() -> Unit) {
        sendBroadcast(Intent(action).setPackage(packageName).apply(extras))
    }

    private fun stopSession(message: String, sendBroadcast: Boolean = true) {
        if (stopped && projection == null) return
        stopped = true
        sessionActive = false
        taskRunning = false
        synchronized(lock) {
            pendingAction = null
            notificationActionLabel = null
            actionApproved = false
            actionLatch?.countDown()
            actionLatch = null
            latestJpeg?.fill(0)
            latestJpeg = null
        }
        taskExecutor.shutdownNow()
        api.cancelActiveCalls()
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
        if (sendBroadcast) broadcast(ACTION_STOPPED) { putExtra("message", message) }
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSession("App swipe করে বন্ধ হয়েছে; screen session থামানো হয়েছে।")
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        if (!stopped) stopSession("Freefall AI session বন্ধ হয়েছে।", sendBroadcast = false)
        super.onDestroy()
    }
}
