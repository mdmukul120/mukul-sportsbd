package ai.freefall.android

import android.Manifest
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

class MainActivity : ComponentActivity() {
    private var uiStatus by mutableStateOf("Ready · permission-first session")
    private var endpoint by mutableStateOf("")
    private var task by mutableStateOf("")
    private var sessionRunning by mutableStateOf(false)
    private var accessibilityEnabled by mutableStateOf(false)
    private var disclosureAccepted by mutableStateOf(false)
    private var allowActions by mutableStateOf(false)

    private val projectionRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) {
            startSession(result.resultCode, result.data!!)
        } else {
            uiStatus = "স্ক্রিন শেয়ারের অনুমতি দেওয়া হয়নি; সেশন শুরু হয়নি।"
        }
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginConsentFlow() else uiStatus = "সুরক্ষিত সেশনের visible notification অনুমতি দরকার।"
    }

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchSpeechRecognition() else uiStatus = "মাইক্রোফোন অনুমতি দেওয়া হয়নি; ভয়েস ইনপুট বন্ধ।"
    }

    private val speechRecognition = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val recognized = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (recognized.isNotBlank()) {
                task = listOf(task.trim(), recognized).filter { it.isNotBlank() }.joinToString(" ")
                uiStatus = "ভয়েস টেক্সটে রূপান্তর হয়েছে—পাঠানোর আগে অনুরোধটি দেখে নিন।"
            }
        }
    }

    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                FreefallSessionService.ACTION_STATUS -> uiStatus = intent.getStringExtra("message") ?: "সেশন চলছে"
                FreefallSessionService.ACTION_APPROVAL_REQUEST -> askForApproval(
                    intent.getStringExtra("cmd_id") ?: return,
                    intent.getStringExtra("line") ?: "একটি কাজ"
                )
                FreefallSessionService.ACTION_CONFIRM_REQUEST -> askForBrainConfirmation(
                    intent.getStringExtra("confirm_id") ?: return,
                    intent.getStringExtra("summary") ?: "Freefall নিশ্চিতকরণ চাইছে"
                )
                FreefallSessionService.ACTION_STOPPED -> {
                    sessionRunning = false
                    allowActions = false
                    disclosureAccepted = false
                    uiStatus = intent.getStringExtra("message") ?: "সেশন বন্ধ"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        endpoint = getPreferences(MODE_PRIVATE).getString("brain_endpoint", "") ?: ""
        accessibilityEnabled = isAccessibilityEnabled()
        val filter = IntentFilter().apply {
            addAction(FreefallSessionService.ACTION_STATUS)
            addAction(FreefallSessionService.ACTION_APPROVAL_REQUEST)
            addAction(FreefallSessionService.ACTION_CONFIRM_REQUEST)
            addAction(FreefallSessionService.ACTION_STOPPED)
        }
        ContextCompat.registerReceiver(this, events, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        setContent {
            FreefallTheme {
                FreefallDashboard(
                    endpoint = endpoint,
                    onEndpointChange = { endpoint = it },
                    status = uiStatus,
                    running = sessionRunning,
                    accessibilityEnabled = accessibilityEnabled,
                    disclosureAccepted = disclosureAccepted,
                    onDisclosureChange = { checked ->
                        disclosureAccepted = checked
                        if (!checked && sessionRunning) stopSession()
                    },
                    allowActions = allowActions,
                    onAllowActionsChange = { checked ->
                        allowActions = checked
                        if (!checked && sessionRunning) stopSession()
                    },
                    task = task,
                    onTaskChange = { task = it },
                    onStart = { requestStart() },
                    onStop = { stopSession() },
                    onOpenAccessibility = { openAccessibilitySettings() },
                    onSendTask = { sendTask() },
                    onVoice = { requestVoiceInput() }
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        accessibilityEnabled = isAccessibilityEnabled()
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(events) }
        super.onDestroy()
    }

    private fun requestStart() {
        if (!disclosureAccepted) {
            uiStatus = "চালুর আগে স্ক্রিন শেয়ারের disclosure-এ সম্মতি দিন।"
            return
        }
        val uri = runCatching { Uri.parse(endpoint.trim()) }.getOrNull()
        if (uri?.scheme != "wss" || uri.host.isNullOrBlank() || uri.path != "/v1/session") {
            uiStatus = "নিরাপদ brain URL দিন: wss://host/v1/session"
            return
        }
        if (!isAccessibilityEnabled()) {
            uiStatus = "Settings-এ Freefall Accessibility নিজে চালু করে আবার Start চাপুন।"
            openAccessibilitySettings()
            return
        }
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
            return
        }
        beginConsentFlow()
    }

    private fun beginConsentFlow() {
        if (!disclosureAccepted) return
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        uiStatus = "Android-এর screen-share confirmation-এর অপেক্ষায়…"
        projectionRequest.launch(manager.createScreenCaptureIntent())
    }

    private fun startSession(resultCode: Int, data: Intent) {
        getPreferences(MODE_PRIVATE).edit().putString("brain_endpoint", endpoint.trim()).apply()
        val intent = Intent(this, FreefallSessionService::class.java).apply {
            action = FreefallSessionService.ACTION_START
            putExtra("result_code", resultCode)
            putExtra("projection_data", data)
            putExtra("endpoint", endpoint.trim())
            putExtra("allow_actions", allowActions)
        }
        ContextCompat.startForegroundService(this, intent)
        sessionRunning = true
        uiStatus = "সেশন শুরু হচ্ছে… notification থেকে Stop করা যাবে।"
    }

    private fun stopSession() {
        startService(Intent(this, FreefallSessionService::class.java).apply { action = FreefallSessionService.ACTION_STOP })
        sessionRunning = false
        allowActions = false
        disclosureAccepted = false
        uiStatus = "সেশন থামানোর অনুরোধ পাঠানো হয়েছে।"
    }

    private fun sendTask() {
        val message = task.trim()
        if (message.isBlank()) return
        if (!sessionRunning) {
            uiStatus = "আগে অনুমতি দিয়ে সেশন চালু করুন।"
            return
        }
        startService(Intent(this, FreefallSessionService::class.java).apply {
            action = FreefallSessionService.ACTION_SEND_TEXT
            putExtra("text", message)
        })
        task = ""
        uiStatus = "আপনার অনুরোধ brain-এ পাঠানো হয়েছে।"
    }

    private fun requestVoiceInput() {
        if (!sessionRunning) {
            uiStatus = "ভয়েস অনুরোধের আগে সেশন চালু করুন।"
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        } else {
            launchSpeechRecognition()
        }
    }

    private fun launchSpeechRecognition() {
        val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "Freefall-কে কী করতে বলবেন?")
        }
        if (speechIntent.resolveActivity(packageManager) == null) {
            uiStatus = "এই ফোনে Android speech recognition service পাওয়া যায়নি।"
            return
        }
        uiStatus = "Android speech recognizer চালু হচ্ছে; audio সরাসরি brain-এ stream হয় না।"
        speechRecognition.launch(speechIntent)
    }

    private fun openAccessibilitySettings() {
        startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
    }

    private fun isAccessibilityEnabled(): Boolean {
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: return false
        return enabled.split(':').any {
            it.equals("${packageName}/${FreefallAccessibilityService::class.java.name}", ignoreCase = true)
        }
    }

    private fun askForApproval(cmdId: String, line: String) {
        if (isFinishing) {
            sendDecision(cmdId, false)
            return
        }
        if (!hasWindowFocus()) return // অন্য app সামনে থাকলে notification-এর Allow/Deny ব্যবহার করুন
        android.app.AlertDialog.Builder(this)
            .setTitle("Freefall কাজের অনুমতি চাইছে")
            .setMessage("এই কাজটি এখন চালানো হবে?\n\n$line")
            .setNegativeButton("না") { _, _ -> sendDecision(cmdId, false) }
            .setPositiveButton("এইবার অনুমতি দিন") { _, _ -> sendDecision(cmdId, true) }
            .setOnCancelListener { sendDecision(cmdId, false) }
            .show()
    }

    private fun askForBrainConfirmation(confirmId: String, summary: String) {
        if (isFinishing || !hasWindowFocus()) {
            sendConfirmation(confirmId, false)
            return
        }
        android.app.AlertDialog.Builder(this)
            .setTitle("Freefall নিশ্চিতকরণ চাইছে")
            .setMessage(summary)
            .setNegativeButton("বাতিল") { _, _ -> sendConfirmation(confirmId, false) }
            .setPositiveButton("আমি নিশ্চিত করছি") { _, _ -> sendConfirmation(confirmId, true) }
            .setOnCancelListener { sendConfirmation(confirmId, false) }
            .show()
    }

    private fun sendDecision(id: String, approved: Boolean) {
        startService(Intent(this, FreefallSessionService::class.java).apply {
            action = FreefallSessionService.ACTION_COMMAND_DECISION
            putExtra("cmd_id", id)
            putExtra("approved", approved)
        })
    }

    private fun sendConfirmation(id: String, approved: Boolean) {
        startService(Intent(this, FreefallSessionService::class.java).apply {
            action = FreefallSessionService.ACTION_CONFIRM_DECISION
            putExtra("confirm_id", id)
            putExtra("approved", approved)
        })
    }
}
