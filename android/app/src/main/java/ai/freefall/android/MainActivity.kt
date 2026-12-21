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
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat

class MainActivity : ComponentActivity() {
    private var uiStatus by mutableStateOf("প্রস্তুত · আপনার API keys প্রথমে সেভ করুন")
    private var provider by mutableStateOf("gemini")
    private var grokModel by mutableStateOf("grok-4")
    private var geminiModel by mutableStateOf("gemini-2.5-flash")
    private var grokKeyDraft by mutableStateOf("")
    private var geminiKeyDraft by mutableStateOf("")
    private var grokKeySaved by mutableStateOf(false)
    private var geminiKeySaved by mutableStateOf(false)
    private var task by mutableStateOf("")
    private var sessionRunning by mutableStateOf(false)
    private var accessibilityEnabled by mutableStateOf(false)
    private var disclosureAccepted by mutableStateOf(false)
    private var allowActions by mutableStateOf(false)

    private val selectedModel: String get() = if (provider == "grok") grokModel else geminiModel

    private val projectionRequest = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK && result.data != null) startSession(result.resultCode, result.data!!)
        else uiStatus = "স্ক্রিন শেয়ারের অনুমতি দেওয়া হয়নি; session শুরু হয়নি।"
    }

    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) beginConsentFlow() else uiStatus = "চলমান session দেখাতে notification permission দরকার।"
    }

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) launchSpeechRecognition() else uiStatus = "মাইক্রোফোন permission দেওয়া হয়নি; voice input বন্ধ।"
    }

    private val speechRecognition = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        if (result.resultCode == RESULT_OK) {
            val recognized = result.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull().orEmpty()
            if (recognized.isNotBlank()) {
                task = listOf(task.trim(), recognized).filter { it.isNotBlank() }.joinToString(" ")
                uiStatus = "Voice text তৈরি হয়েছে—পাঠানোর আগে দেখে নিন।"
            }
        }
    }

    private val events = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            when (intent.action) {
                ApiAgentService.ACTION_STATUS -> uiStatus = intent.getStringExtra("message") ?: "AI session চলছে"
                ApiAgentService.ACTION_APPROVAL_REQUEST -> askForApproval(
                    intent.getStringExtra("action_id") ?: return,
                    intent.getStringExtra("summary") ?: "একটি action"
                )
                ApiAgentService.ACTION_STOPPED -> {
                    sessionRunning = false
                    allowActions = false
                    disclosureAccepted = false
                    uiStatus = intent.getStringExtra("message") ?: "Session বন্ধ"
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getPreferences(MODE_PRIVATE)
        provider = prefs.getString("provider", "gemini") ?: "gemini"
        grokModel = prefs.getString("grok_model", "grok-4") ?: "grok-4"
        geminiModel = prefs.getString("gemini_model", "gemini-2.5-flash") ?: "gemini-2.5-flash"
        grokKeySaved = SecureKeyStore.has(this, "grok") && !SecureKeyStore.read(this, "grok").isNullOrBlank()
        geminiKeySaved = SecureKeyStore.has(this, "gemini") && !SecureKeyStore.read(this, "gemini").isNullOrBlank()
        accessibilityEnabled = isAccessibilityEnabled()
        val filter = IntentFilter().apply {
            addAction(ApiAgentService.ACTION_STATUS)
            addAction(ApiAgentService.ACTION_APPROVAL_REQUEST)
            addAction(ApiAgentService.ACTION_STOPPED)
        }
        ContextCompat.registerReceiver(this, events, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        setContent {
            FreefallTheme {
                FreefallDashboard(
                    provider = provider,
                    onProviderChange = { selected ->
                        provider = selected
                        prefs.edit().putString("provider", selected).apply()
                    },
                    model = selectedModel,
                    onModelChange = { value ->
                        if (provider == "grok") {
                            grokModel = value
                            prefs.edit().putString("grok_model", value).apply()
                        } else {
                            geminiModel = value
                            prefs.edit().putString("gemini_model", value).apply()
                        }
                    },
                    grokKeyDraft = grokKeyDraft,
                    onGrokKeyDraftChange = { grokKeyDraft = it },
                    geminiKeyDraft = geminiKeyDraft,
                    onGeminiKeyDraftChange = { geminiKeyDraft = it },
                    grokKeySaved = grokKeySaved,
                    geminiKeySaved = geminiKeySaved,
                    onSaveApiKey = { keyProvider, key -> saveApiKey(keyProvider, key) },
                    onDeleteApiKey = { keyProvider -> deleteApiKey(keyProvider) },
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

    private fun saveApiKey(keyProvider: String, key: String) {
        try {
            SecureKeyStore.save(this, keyProvider, key)
            if (keyProvider == "grok") {
                grokKeySaved = true
                grokKeyDraft = ""
            } else {
                geminiKeySaved = true
                geminiKeyDraft = ""
            }
            uiStatus = "${if (keyProvider == "grok") "Grok" else "Gemini"} key Android Keystore দিয়ে encrypted করে এই ফোনে সেভ হয়েছে।"
        } catch (_: Exception) {
            uiStatus = "Key secure storage-এ সেভ হয়নি; আবার চেষ্টা করুন।"
        }
    }

    private fun deleteApiKey(keyProvider: String) {
        runCatching { SecureKeyStore.delete(this, keyProvider) }
        if (keyProvider == "grok") grokKeySaved = false else geminiKeySaved = false
        uiStatus = "${if (keyProvider == "grok") "Grok" else "Gemini"} API key এই ফোন থেকে মুছে ফেলা হয়েছে।"
    }

    private fun requestStart() {
        if (!disclosureAccepted) {
            uiStatus = "চালুর আগে নির্বাচিত AI provider-এ screen পাঠানোর সম্মতি দিন।"
            return
        }
        if (selectedModel.isBlank()) {
            uiStatus = "নির্বাচিত provider-এর Model ID লিখুন।"
            return
        }
        if (SecureKeyStore.read(this, provider).isNullOrBlank()) {
            uiStatus = "${if (provider == "grok") "Grok" else "Gemini"}-এর API key লিখে সেভ করুন।"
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
        uiStatus = "Android-এর screen-share system confirmation-এর অপেক্ষায়…"
        projectionRequest.launch(manager.createScreenCaptureIntent())
    }

    private fun startSession(resultCode: Int, data: Intent) {
        val intent = Intent(this, ApiAgentService::class.java).apply {
            action = ApiAgentService.ACTION_START
            putExtra("result_code", resultCode)
            putExtra("projection_data", data)
            putExtra("provider", provider)
            putExtra("model", selectedModel.trim())
            putExtra("allow_actions", allowActions)
        }
        ContextCompat.startForegroundService(this, intent)
        sessionRunning = true
        uiStatus = "${if (provider == "grok") "Grok" else "Gemini"} AI session শুরু হচ্ছে…"
    }

    private fun stopSession() {
        startService(Intent(this, ApiAgentService::class.java).setAction(ApiAgentService.ACTION_STOP))
        sessionRunning = false
        allowActions = false
        disclosureAccepted = false
        uiStatus = "Session থামানোর অনুরোধ পাঠানো হয়েছে।"
    }

    private fun sendTask() {
        val message = task.trim()
        if (message.isBlank()) return
        if (!sessionRunning) {
            uiStatus = "আগে permission দিয়ে AI session চালু করুন।"
            return
        }
        startService(Intent(this, ApiAgentService::class.java).apply {
            action = ApiAgentService.ACTION_SEND_TASK
            putExtra("text", message)
        })
        task = ""
        uiStatus = "অনুরোধ নির্বাচিত AI provider-এ পাঠানো হচ্ছে।"
    }

    private fun requestVoiceInput() {
        if (!sessionRunning) {
            uiStatus = "Voice request-এর আগে session চালু করুন।"
            return
        }
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            microphonePermission.launch(Manifest.permission.RECORD_AUDIO)
        } else launchSpeechRecognition()
    }

    private fun launchSpeechRecognition() {
        val speechIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_PROMPT, "AI assistant-কে কী করতে বলবেন?")
        }
        if (speechIntent.resolveActivity(packageManager) == null) {
            uiStatus = "এই ফোনে Android speech recognition service পাওয়া যায়নি।"
            return
        }
        uiStatus = "Android speech recognizer চালু হচ্ছে; audio AI provider-এ পাঠানো হবে না।"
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

    private fun askForApproval(actionId: String, summary: String) {
        if (isFinishing) {
            sendDecision(actionId, false)
            return
        }
        if (!hasWindowFocus()) return // অন্য app সামনে থাকলে notification-এর Allow/Deny ব্যবহার করুন
        android.app.AlertDialog.Builder(this)
            .setTitle("AI action চালানোর অনুমতি চাইছে")
            .setMessage("এই কাজটি এখন চালানো হবে?\n\n$summary")
            .setNegativeButton("না") { _, _ -> sendDecision(actionId, false) }
            .setPositiveButton("এইবার অনুমতি দিন") { _, _ -> sendDecision(actionId, true) }
            .setOnCancelListener { sendDecision(actionId, false) }
            .show()
    }

    private fun sendDecision(id: String, approved: Boolean) {
        startService(Intent(this, ApiAgentService::class.java).apply {
            action = ApiAgentService.ACTION_DECISION
            putExtra("action_id", id)
            putExtra("approved", approved)
        })
    }
}
