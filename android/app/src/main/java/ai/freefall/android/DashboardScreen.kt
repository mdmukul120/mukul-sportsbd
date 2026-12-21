package ai.freefall.android

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDone
import androidx.compose.material.icons.rounded.GraphicEq
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.Mic
import androidx.compose.material.icons.rounded.NorthEast
import androidx.compose.material.icons.rounded.PauseCircle
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.ScreenShare
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material.icons.rounded.StopCircle
import androidx.compose.material.icons.rounded.TaskAlt
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.WifiTethering
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val Ink = Color(0xFF0A1730)
private val Muted = Color(0xFF69758D)
private val Canvas = Color(0xFFF3F6FC)
private val Blue = Color(0xFF4169F5)
private val Mint = Color(0xFF34D6B1)
private val Line = Color(0xFFE4EAF3)

@Composable
fun FreefallTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = lightColorScheme(
            primary = Blue,
            onPrimary = Color.White,
            secondary = Mint,
            background = Canvas,
            surface = Color.White,
            onSurface = Ink,
            onBackground = Ink,
            outline = Line,
            error = Color(0xFFCF4558)
        ),
        content = content
    )
}

@Composable
fun FreefallDashboard(
    provider: String,
    onProviderChange: (String) -> Unit,
    model: String,
    onModelChange: (String) -> Unit,
    grokKeyDraft: String,
    onGrokKeyDraftChange: (String) -> Unit,
    geminiKeyDraft: String,
    onGeminiKeyDraftChange: (String) -> Unit,
    grokKeySaved: Boolean,
    geminiKeySaved: Boolean,
    onSaveApiKey: (String, String) -> Unit,
    onDeleteApiKey: (String) -> Unit,
    status: String,
    running: Boolean,
    accessibilityEnabled: Boolean,
    disclosureAccepted: Boolean,
    onDisclosureChange: (Boolean) -> Unit,
    allowActions: Boolean,
    onAllowActionsChange: (Boolean) -> Unit,
    task: String,
    onTaskChange: (String) -> Unit,
    onStart: () -> Unit,
    onStop: () -> Unit,
    onOpenAccessibility: () -> Unit,
    onSendTask: () -> Unit,
    onVoice: () -> Unit
) {
    val transition = rememberInfiniteTransition(label = "hero-pulse")
    val pulse by transition.animateFloat(
        initialValue = 0.92f,
        targetValue = 1.06f,
        animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "hero-orbit"
    )

    Surface(color = Canvas) {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 34.dp),
            verticalArrangement = Arrangement.spacedBy(18.dp)
        ) {
            item {
                Header(running = running)
            }
            item {
                HeroCard(running = running, status = status, pulse = pulse, onStart = onStart, onStop = onStop)
            }
            item {
                ApiSettingsCard(
                    provider = provider, onProviderChange = onProviderChange,
                    model = model, onModelChange = onModelChange,
                    grokKeyDraft = grokKeyDraft, onGrokKeyDraftChange = onGrokKeyDraftChange,
                    geminiKeyDraft = geminiKeyDraft, onGeminiKeyDraftChange = onGeminiKeyDraftChange,
                    grokKeySaved = grokKeySaved, geminiKeySaved = geminiKeySaved,
                    onSaveApiKey = onSaveApiKey, onDeleteApiKey = onDeleteApiKey, running = running
                )
            }
            item {
                PermissionCard(
                    accessibilityEnabled = accessibilityEnabled,
                    disclosureAccepted = disclosureAccepted,
                    onDisclosureChange = onDisclosureChange,
                    onOpenAccessibility = onOpenAccessibility
                )
            }
            item {
                ActionGuardCard(allowActions = allowActions, running = running, onAllowActionsChange = onAllowActionsChange)
            }
            item {
                TaskComposer(task = task, onTaskChange = onTaskChange, running = running, onSendTask = onSendTask, onVoice = onVoice)
            }
            item { PrivacyCard() }
            item {
                Text(
                    "FREEFALL ANDROID · AI COMPANION",
                    modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                    color = Muted.copy(alpha = 0.72f),
                    fontSize = 10.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp
                )
            }
        }
    }
}

@Composable
private fun Header(running: Boolean) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier.size(44.dp).clip(RoundedCornerShape(15.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF647EFF), Color(0xFF344CD2)))),
            contentAlignment = Alignment.Center
        ) {
            Icon(Icons.Rounded.AutoAwesome, null, tint = Color.White, modifier = Modifier.size(24.dp))
        }
        Spacer(Modifier.width(11.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text("FREEFALL", fontSize = 15.sp, fontWeight = FontWeight.Black, letterSpacing = 1.25.sp, color = Ink)
            Text("Android companion", fontSize = 12.sp, color = Muted)
        }
        StatusPill(running)
    }
}

@Composable
private fun StatusPill(running: Boolean) {
    val color = if (running) Color(0xFF139D79) else Muted
    Surface(color = if (running) Color(0xFFE4FBF3) else Color(0xFFE9EEF6), shape = CircleShape) {
        Row(Modifier.padding(horizontal = 11.dp, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(7.dp).clip(CircleShape).background(color))
            Spacer(Modifier.width(6.dp))
            Text(if (running) "LIVE" else "READY", color = color, fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp)
        }
    }
}

@Composable
private fun HeroCard(running: Boolean, status: String, pulse: Float, onStart: () -> Unit, onStop: () -> Unit) {
    Card(
        shape = RoundedCornerShape(28.dp),
        colors = CardDefaults.cardColors(containerColor = Ink),
        elevation = CardDefaults.cardElevation(defaultElevation = 2.dp)
    ) {
        Box(Modifier.fillMaxWidth().background(Brush.linearGradient(listOf(Color(0xFF101D3A), Color(0xFF263F9B), Color(0xFF314ED1))))) {
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 24.dp, end = 22.dp).size(110.dp).scale(pulse)
                    .clip(CircleShape).background(Color.White.copy(alpha = 0.055f))
            )
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 49.dp, end = 48.dp).size(60.dp)
                    .clip(CircleShape).background(Color(0xFF83F2D8).copy(alpha = 0.13f)),
                contentAlignment = Alignment.Center
            ) {
                Icon(if (running) Icons.Rounded.WifiTethering else Icons.Rounded.AutoAwesome, null, tint = Mint, modifier = Modifier.size(28.dp))
            }
            Column(Modifier.fillMaxWidth().padding(22.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Rounded.Shield, null, tint = Mint, modifier = Modifier.size(15.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("USER-CONTROLLED AI", color = Mint, fontSize = 10.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.1.sp)
                }
                Spacer(Modifier.height(15.dp))
                Text("আপনার ফোন।\nআপনার অনুমতি।", color = Color.White, fontSize = 27.sp, fontWeight = FontWeight.Bold, lineHeight = 33.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    if (running) "নির্বাচিত AI provider প্রস্তুত। প্রতিটি কাজের আগে আপনি অনুমোদন দেবেন।" else "স্ক্রিন শেয়ার শুরু করুন—কোনো কাজ আপনার অনুমতি ছাড়া চলবে না।",
                    color = Color.White.copy(alpha = 0.76f), fontSize = 13.sp, lineHeight = 19.sp,
                    modifier = Modifier.fillMaxWidth(0.82f)
                )
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = if (running) onStop else onStart,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (running) Color(0xFFEFEDF8) else Color.White,
                        contentColor = if (running) Color(0xFF27304A) else Color(0xFF263EAB)
                    ),
                    contentPadding = PaddingValues(horizontal = 17.dp, vertical = 13.dp)
                ) {
                    Icon(if (running) Icons.Rounded.StopCircle else Icons.Rounded.PlayArrow, null, modifier = Modifier.size(19.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(if (running) "সেশন থামান" else "সুরক্ষিত সেশন শুরু", fontWeight = FontWeight.Bold)
                    if (!running) {
                        Spacer(Modifier.width(9.dp))
                        Icon(Icons.Rounded.NorthEast, null, modifier = Modifier.size(15.dp))
                    }
                }
                AnimatedVisibility(visible = status.isNotBlank()) {
                    Text(status, color = Color.White.copy(alpha = 0.62f), fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 12.dp).fillMaxWidth(0.9f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, supporting: String? = null) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(34.dp).clip(RoundedCornerShape(11.dp)).background(Color(0xFFEEF2FF)), contentAlignment = Alignment.Center) {
            Icon(icon, null, tint = Blue, modifier = Modifier.size(18.dp))
        }
        Spacer(Modifier.width(10.dp))
        Column {
            Text(title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = Ink)
            if (supporting != null) Text(supporting, color = Muted, fontSize = 11.sp)
        }
    }
}

@Composable
private fun ApiSettingsCard(
    provider: String,
    onProviderChange: (String) -> Unit,
    model: String,
    onModelChange: (String) -> Unit,
    grokKeyDraft: String,
    onGrokKeyDraftChange: (String) -> Unit,
    geminiKeyDraft: String,
    onGeminiKeyDraftChange: (String) -> Unit,
    grokKeySaved: Boolean,
    geminiKeySaved: Boolean,
    onSaveApiKey: (String, String) -> Unit,
    onDeleteApiKey: (String) -> Unit,
    running: Boolean
) {
    val isGrok = provider == "grok"
    val keyDraft = if (isGrok) grokKeyDraft else geminiKeyDraft
    val keySaved = if (isGrok) grokKeySaved else geminiKeySaved
    val providerName = if (isGrok) "Grok · xAI" else "Gemini · Google"
    Card(shape = RoundedCornerShape(23.dp), colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(13.dp)) {
            SectionTitle(Icons.Rounded.AutoAwesome, "AI provider ও API key", "Key এই ফোনেই encrypted থাকে")
            Row(horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                Button(
                    onClick = { onProviderChange("grok") }, enabled = !running,
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (isGrok) Blue else Color(0xFFF0F3F9),
                        contentColor = if (isGrok) Color.White else Ink
                    ), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp)
                ) { Text("Grok · xAI", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                Button(
                    onClick = { onProviderChange("gemini") }, enabled = !running,
                    modifier = Modifier.weight(1f), shape = RoundedCornerShape(14.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (!isGrok) Blue else Color(0xFFF0F3F9),
                        contentColor = if (!isGrok) Color.White else Ink
                    ), contentPadding = PaddingValues(horizontal = 8.dp, vertical = 12.dp)
                ) { Text("Gemini · Google", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
            }
            OutlinedTextField(
                value = model, onValueChange = onModelChange,
                modifier = Modifier.fillMaxWidth(), enabled = !running, singleLine = true,
                shape = RoundedCornerShape(15.dp), label = { Text("Model ID") },
                placeholder = { Text(if (isGrok) "grok-4" else "gemini-2.5-flash") },
                supportingText = { Text("আপনার API account-এ চালু থাকা vision model-এর ID দিন।", fontSize = 10.sp) }
            )
            OutlinedTextField(
                value = keyDraft,
                onValueChange = if (isGrok) onGrokKeyDraftChange else onGeminiKeyDraftChange,
                modifier = Modifier.fillMaxWidth(), enabled = !running, singleLine = true,
                shape = RoundedCornerShape(15.dp), label = { Text("$providerName API key") },
                placeholder = { Text(if (keySaved) "নতুন key দিলে পুরোনোটি বদলাবে" else "API key এখানে paste করুন") },
                visualTransformation = androidx.compose.ui.text.input.PasswordVisualTransformation(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, capitalization = KeyboardCapitalization.None),
                leadingIcon = { Icon(Icons.Rounded.Lock, null, tint = Blue, modifier = Modifier.size(18.dp)) },
                supportingText = {
                    Text(if (keySaved) "এই provider-এর key encrypted local storage-এ saved" else "কীটি শুধু নির্বাচিত provider-এর API-তে পাঠানো হবে", fontSize = 10.sp)
                }
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Button(
                    onClick = { onSaveApiKey(provider, keyDraft) },
                    enabled = !running && keyDraft.isNotBlank(),
                    shape = RoundedCornerShape(13.dp),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp)
                ) { Text(if (keySaved) "Key বদলান" else "Key সেভ করুন", fontWeight = FontWeight.Bold, fontSize = 12.sp) }
                if (keySaved) {
                    TextButton(onClick = { onDeleteApiKey(provider) }, enabled = !running) {
                        Text("মুছুন", color = Color(0xFFC44354), fontWeight = FontWeight.Bold, fontSize = 12.sp)
                    }
                    Spacer(Modifier.weight(1f))
                    Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF16A37E), modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@Composable
private fun PermissionCard(
    accessibilityEnabled: Boolean,
    disclosureAccepted: Boolean,
    onDisclosureChange: (Boolean) -> Unit,
    onOpenAccessibility: () -> Unit
) {
    Card(shape = RoundedCornerShape(23.dp), colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(11.dp)) {
            SectionTitle(Icons.Rounded.Tune, "আপনার অনুমতিগুলো", "কোনো permission লুকিয়ে চালু হয় না")
            PermissionRow(Icons.Rounded.ScreenShare, "স্ক্রিন শেয়ার", "প্রতি session-এ Android-এর system prompt", true)
            PermissionRow(Icons.Rounded.Security, "Accessibility control", "${if (accessibilityEnabled) "সক্রিয়" else "Settings-এ নিজে চালু করতে হবে"}", accessibilityEnabled)
            if (!accessibilityEnabled) {
                TextButton(onClick = onOpenAccessibility, contentPadding = PaddingValues(horizontal = 4.dp, vertical = 0.dp)) {
                    Text("Accessibility Settings খুলুন  ↗", fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
            HorizontalDivider(color = Line)
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(checked = disclosureAccepted, onCheckedChange = onDisclosureChange)
                Text("Task দিলে স্ক্রিনের ছবি আমার নির্বাচিত Grok/Gemini provider-এ পাঠাতে সম্মত।", fontSize = 12.sp, color = Ink, lineHeight = 17.sp)
            }
        }
    }
}

@Composable
private fun PermissionRow(icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, note: String, active: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (active) Color(0xFF12A27D) else Muted, modifier = Modifier.size(19.dp))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontWeight = FontWeight.SemiBold, fontSize = 12.sp, color = Ink)
            Text(note, color = Muted, fontSize = 10.sp)
        }
        if (active) Icon(Icons.Rounded.CheckCircle, null, tint = Color(0xFF16A37E), modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun ActionGuardCard(allowActions: Boolean, running: Boolean, onAllowActionsChange: (Boolean) -> Unit) {
    Card(shape = RoundedCornerShape(23.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFFEAF8F5)), border = BorderStroke(1.dp, Color(0xFFD5EEE7))) {
        Row(Modifier.fillMaxWidth().padding(17.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(42.dp).clip(RoundedCornerShape(14.dp)).background(Color.White), contentAlignment = Alignment.Center) {
                Icon(Icons.Rounded.TaskAlt, null, tint = Color(0xFF129A77), modifier = Modifier.size(21.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text("Action permission", color = Ink, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Text(if (allowActions) "প্রতিটি action-এ Allow/deny দেখাবে" else "বন্ধ · শুধু dry-run planning", color = Muted, fontSize = 11.sp, lineHeight = 15.sp)
            }
            Switch(checked = allowActions, onCheckedChange = onAllowActionsChange, enabled = !running)
        }
    }
}

@Composable
private fun TaskComposer(
    task: String,
    onTaskChange: (String) -> Unit,
    running: Boolean,
    onSendTask: () -> Unit,
    onVoice: () -> Unit
) {
    Card(shape = RoundedCornerShape(23.dp), colors = CardDefaults.cardColors(containerColor = Color.White), border = BorderStroke(1.dp, Line)) {
        Column(Modifier.padding(17.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionTitle(Icons.Rounded.AutoAwesome, "AI-কে বলুন", "অনুরোধ পাঠানোর আগে নিজে দেখে নিন")
            OutlinedTextField(
                value = task,
                onValueChange = onTaskChange,
                modifier = Modifier.fillMaxWidth(),
                enabled = running,
                minLines = 3,
                maxLines = 5,
                shape = RoundedCornerShape(16.dp),
                placeholder = { Text("যেমন: এই অ্যাপে সার্চ খুলে আমার লেখা খুঁজুন…") },
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences)
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(
                    onClick = onVoice,
                    enabled = running,
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Line),
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 12.dp)
                ) {
                    Icon(Icons.Rounded.Mic, null, tint = Blue, modifier = Modifier.size(17.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("বলুন", color = Ink, fontWeight = FontWeight.SemiBold)
                }
                Button(
                    onClick = onSendTask,
                    enabled = running && task.isNotBlank(),
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(14.dp),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 12.dp)
                ) {
                    Text("অনুরোধ পাঠান", fontWeight = FontWeight.Bold)
                    Spacer(Modifier.width(7.dp))
                    Icon(Icons.Rounded.NorthEast, null, modifier = Modifier.size(16.dp))
                }
            }
            Text("অন্য app চালাতে notification shade-এর Ask AI reply ব্যবহার করুন—তাহলে ওই app-এর screen-টাই দেখা হবে।", color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
            Text("মাইক্রোফোন permission শুধু Voice চাপলে চাওয়া হয়। Speech service audio process করতে পারে; শুধু text AI-তে পাঠানো হয়।", color = Muted, fontSize = 10.sp, lineHeight = 14.sp)
        }
    }
}

@Composable
private fun PrivacyCard() {
    Surface(shape = RoundedCornerShape(20.dp), color = Color(0xFFEBEFF8)) {
        Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.Top) {
            Icon(Icons.Rounded.Lock, null, tint = Color(0xFF536381), modifier = Modifier.size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column {
                Text("Private by design", color = Ink, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                Text("Screen frame disk-এ রাখা হয় না; শুধু task request-এ নির্বাচিত API-তে যায়। Password field mask না হলে পাঠানো হয় না। API key Android Keystore দিয়ে encrypted থাকে।", color = Muted, fontSize = 11.sp, lineHeight = 16.sp)
            }
        }
    }
}
