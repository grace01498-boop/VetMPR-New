package com.vetmpr.mpr.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CameraAlt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.filled.RotateRight
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import androidx.exifinterface.media.ExifInterface
import com.vetmpr.mpr.R
import com.vetmpr.mpr.data.AiThinkingMode
import com.vetmpr.mpr.model.AiExtractionState
import com.vetmpr.mpr.model.CapturedRegisterPhoto
import com.vetmpr.mpr.model.MprSheet
import com.vetmpr.mpr.ui.theme.Grid
import com.vetmpr.mpr.ui.theme.LocalIsDarkTheme
import com.vetmpr.mpr.ui.theme.Radii
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun PhotoScannerCard(
    photos: List<CapturedRegisterPhoto>,
    aiState: AiExtractionState,
    statusBanner: String,
    statusIsError: Boolean,
    progressText: String,
    scanTargetSheet: MprSheet? = null,
    activePageSheet: MprSheet = MprSheet.TREATMENT,
    onSelectTargetSheet: (MprSheet?) -> Unit = {},
    onPhotosAdded: (List<Bitmap>) -> Unit,
    onPhotoRemoved: (String) -> Unit,
    onRotatePhoto: (String) -> Unit = {},
    onClearPhotos: () -> Unit,
    onAnalyzeClick: () -> Unit,
    geminiSaved: Boolean = false,
    maskedKey: String = "",
    keyVerified: Boolean = false,
    verifiedModel: String = "",
    thinkingMode: AiThinkingMode = AiThinkingMode.BALANCED,
    isTestingKey: Boolean = false,
    serverProxyUrl: String = "",
    serverProxyActive: Boolean = false,
    onSaveProxyUrl: (String) -> Unit = {},
    onClearProxyUrl: () -> Unit = {},
    onSaveKey: (String) -> Unit = {},
    onClearKey: () -> Unit = {},
    onTestKey: () -> Unit = {},
    onThinkingModeChange: (AiThinkingMode) -> Unit = {},
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val dark = LocalIsDarkTheme.current
    var zoomedPhoto by remember { mutableStateOf<CapturedRegisterPhoto?>(null) }
    var pendingCameraUri by remember { mutableStateOf<Uri?>(null) }
    var showAiSettings by remember { mutableStateOf(false) }
    var keyVisible by remember { mutableStateOf(false) }
    var keyText by remember { mutableStateOf("") }
    var proxyInput by remember(serverProxyUrl) { mutableStateOf(serverProxyUrl) }

    val readClipboard: () -> String = {
        val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? android.content.ClipboardManager
        cm?.primaryClip?.getItemAt(0)?.coerceToText(context)?.toString()?.trim().orEmpty()
    }

    // Zero-permission Android Photo Picker (up to 8 photos — can upload all 4 proformas at once!)
    val galleryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 8)
    ) { uris ->
        if (uris.isNotEmpty()) {
            scope.launch {
                val decoded = withContext(Dispatchers.IO) {
                    uris.mapNotNull { decodeScaledOrientedBitmap(context, it, maxDim = 2048) }
                }
                if (decoded.isNotEmpty()) {
                    onPhotosAdded(decoded)
                }
            }
        }
    }

    // Zero-permission Camera capture via FileProvider with EXIF auto-rotation
    val cameraLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { success ->
        val uri = pendingCameraUri
        if (success && uri != null) {
            scope.launch {
                val bmp = withContext(Dispatchers.IO) {
                    decodeScaledOrientedBitmap(context, uri, maxDim = 2048)
                }
                if (bmp != null) {
                    onPhotosAdded(listOf(bmp))
                }
            }
        }
    }

    val isExtracting = aiState is AiExtractionState.Extracting
    val glowBorderColor = if (photos.isNotEmpty() || isExtracting) {
        MaterialTheme.colorScheme.tertiary.copy(alpha = if (dark) 0.72f else 0.58f)
    } else {
        MaterialTheme.colorScheme.tertiary.copy(alpha = if (dark) 0.34f else 0.24f)
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = Radii.MediumShape,
        colors = CardDefaults.cardColors(
            containerColor = if (dark) {
                MaterialTheme.colorScheme.surface.copy(alpha = 0.84f)
            } else {
                Color.White.copy(alpha = 0.92f)
            }
        ),
        border = BorderStroke(if (photos.isNotEmpty() || isExtracting) 1.5.dp else 1.dp, glowBorderColor),
        elevation = CardDefaults.cardElevation(defaultElevation = if (photos.isNotEmpty()) 6.dp else 3.dp)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(Grid.Base),
            verticalArrangement = Arrangement.spacedBy(Grid.Unit)
        ) {
            // Header row with AI engine badge + Settings toggle
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(Grid.Unit),
                    modifier = Modifier.weight(1f)
                ) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(Radii.SmallShape)
                            .background(
                                androidx.compose.ui.graphics.Brush.linearGradient(
                                    colors = listOf(
                                        com.vetmpr.mpr.ui.theme.BrandGradientStart,
                                        com.vetmpr.mpr.ui.theme.BrandGradientEnd
                                    )
                                )
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Default.AutoAwesome,
                            contentDescription = stringResource(R.string.cd_ai_scanner),
                            tint = Color.White,
                            modifier = Modifier.size(19.dp)
                        )
                    }
                    Column {
                        Text(
                            text = stringResource(R.string.scanner_title),
                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = when {
                                serverProxyActive -> "✨ Server AI Active • कोई API Key डालने की ज़रूरत नहीं!"
                                keyVerified -> "✨ AI Verified (${verifiedModel.ifBlank { "Gemini" }}) • 2-Pass Total Check"
                                geminiSaved -> "✨ AI Active ($maskedKey) • 2-Pass Total Check"
                                else -> "Offline Table AI तैयार • Server AI या 1-बार Key सेव करें"
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.tertiary
                        )
                    }
                }
                IconButton(onClick = { showAiSettings = !showAiSettings }) {
                    Icon(
                        imageVector = Icons.Default.Settings,
                        contentDescription = "AI Settings",
                        tint = if (serverProxyActive || geminiSaved) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            // Once Server Proxy or Device Key is saved: show ONLY a clean status pill (API key input stays hidden unless user taps ⚙)
            if (serverProxyActive) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFFE8F5E9),
                    border = BorderStroke(1.dp, Color(0xFFA5D6A7))
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(if (isTestingKey) Color(0xFFF59E0B) else Color(0xFF16A34A))
                        )
                        Text(
                            text = if (isTestingKey) {
                                "Server AI जाँचा जा रहा है..."
                            } else {
                                "Server AI चालू है — Key सर्वर पर सुरक्षित है, बार-बार नहीं माँगेगा!"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color(0xFF1B5E20)
                        )
                    }
                }
            } else if (geminiSaved) {
                Surface(
                    shape = RoundedCornerShape(20.dp),
                    color = Color(0xFFE8F5E9),
                    border = BorderStroke(1.dp, Color(0xFFA5D6A7))
                ) {
                    Row(
                        modifier = Modifier
                            .padding(horizontal = 10.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .clip(CircleShape)
                                .background(
                                    when {
                                        isTestingKey -> Color(0xFFF59E0B)
                                        keyVerified -> Color(0xFF16A34A)
                                        else -> Color(0xFF0284C7)
                                    }
                                )
                        )
                        Text(
                            text = when {
                                isTestingKey -> "AI वेरिफाई हो रहा है... ($maskedKey)"
                                keyVerified -> "AI Verified (${verifiedModel.ifBlank { "Gemini" }} • $maskedKey) — फिर नहीं माँगेगा"
                                else -> "AI Ready ($maskedKey) — Key स्थायी रूप से सेव है"
                            },
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                            color = Color(0xFF1B5E20)
                        )
                    }
                }
            } else {
                // First-time ONLY setup card (auto-hides permanently right after 1 save!)
                Surface(
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.35f),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "एक बार Google AI Key सेव करें — फिर कभी नहीं माँगेगा",
                            style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "Google AI Studio (aistudio.google.com) की Key पेस्ट करें — सेव करते ही ऑटो-वेरिफाई हो जाएगी और चारों प्रपत्र परफेक्ट भरेंगे।",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        OutlinedTextField(
                            value = keyText,
                            onValueChange = { keyText = it },
                            label = { Text("API Key पेस्ट करें (AIza...)") },
                            singleLine = true,
                            visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { keyVisible = !keyVisible }) {
                                    Icon(
                                        imageVector = if (keyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = "Toggle key visibility"
                                    )
                                }
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .testTag("gemini_api_key_field")
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            OutlinedButton(
                                onClick = {
                                    val clip = readClipboard()
                                    if (clip.isNotEmpty()) keyText = clip
                                },
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text("Paste", style = MaterialTheme.typography.labelMedium)
                            }
                            Button(
                                onClick = {
                                    if (keyText.trim().isNotEmpty()) {
                                        onSaveKey(keyText.trim())
                                        keyText = ""
                                    }
                                },
                                enabled = keyText.trim().isNotEmpty() && !isTestingKey,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                if (isTestingKey) {
                                    CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("वेरिफाई हो रहा है...", style = MaterialTheme.typography.labelMedium)
                                } else {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Save & Activate AI", style = MaterialTheme.typography.labelMedium)
                                }
                            }
                        }
                    }
                }
            }

            // Collapsible AI Settings (for replacing/removing key or changing accuracy mode)
            AnimatedVisibility(visible = showAiSettings) {
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(10.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = if (geminiSaved) "Saved Key: $maskedKey" else "AI Settings",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            if (geminiSaved) {
                                TextButton(
                                    onClick = {
                                        onClearKey()
                                        showAiSettings = false
                                    },
                                    contentPadding = PaddingValues(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text("Remove", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        if (geminiSaved) {
                            OutlinedTextField(
                                value = keyText,
                                onValueChange = { keyText = it },
                                label = { Text("नई Key से बदलें (वैकल्पिक)") },
                                singleLine = true,
                                visualTransformation = if (keyVisible) VisualTransformation.None else PasswordVisualTransformation(),
                                trailingIcon = {
                                    IconButton(onClick = { keyVisible = !keyVisible }) {
                                        Icon(
                                            imageVector = if (keyVisible) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                            contentDescription = "Toggle key visibility"
                                        )
                                    }
                                },
                                modifier = Modifier.fillMaxWidth()
                            )

                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Button(
                                    onClick = {
                                        if (keyText.trim().isNotEmpty()) {
                                            onSaveKey(keyText.trim())
                                            keyText = ""
                                            showAiSettings = false
                                        }
                                    },
                                    enabled = keyText.trim().isNotEmpty() && !isTestingKey,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    Icon(Icons.Default.CheckCircle, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Replace Key", style = MaterialTheme.typography.labelMedium)
                                }
                                OutlinedButton(
                                    onClick = onTestKey,
                                    enabled = !isTestingKey,
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                    modifier = Modifier.weight(1f)
                                ) {
                                    if (isTestingKey) {
                                        CircularProgressIndicator(modifier = Modifier.size(14.dp), strokeWidth = 2.dp)
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("जाँच...", style = MaterialTheme.typography.labelMedium)
                                    } else {
                                        Text("Verify Again", style = MaterialTheme.typography.labelMedium)
                                    }
                                }
                            }
                        }

                        // Server-Side AI Proxy URL (keeps API key strictly on the server — zero key on phone!)
                        Text(
                            text = "Server AI URL (वैकल्पिक — Key सर्वर पर रहे):",
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        OutlinedTextField(
                            value = proxyInput,
                            onValueChange = { proxyInput = it },
                            label = { Text("https://your-vetmpr-proxy.a.run.app") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Button(
                                onClick = {
                                    onSaveProxyUrl(proxyInput.trim())
                                    showAiSettings = false
                                },
                                enabled = proxyInput.trim().startsWith("http", ignoreCase = true) && !isTestingKey,
                                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                                modifier = Modifier.weight(1f)
                            ) {
                                Text("Save Server URL", style = MaterialTheme.typography.labelMedium)
                            }
                            if (serverProxyActive) {
                                OutlinedButton(
                                    onClick = {
                                        onClearProxyUrl()
                                        proxyInput = ""
                                    },
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp)
                                ) {
                                    Text("Reset", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.labelSmall)
                                }
                            }
                        }

                        // AI Accuracy / Speed Mode Chips
                        Text(
                            text = "AI Reading Mode:",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            AiThinkingMode.entries.forEach { mode ->
                                FilterChip(
                                    selected = thinkingMode == mode,
                                    onClick = { onThinkingModeChange(mode) },
                                    label = { Text(mode.label, style = MaterialTheme.typography.labelSmall) }
                                )
                            }
                        }
                    }
                }
            }

            // Target Sheet Selector (helps cropped photos without header map with 100% accuracy!)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FilterChip(
                    selected = scanTargetSheet == null,
                    onClick = { onSelectTargetSheet(null) },
                    label = { Text("Auto (4 पेज)", style = MaterialTheme.typography.labelSmall) }
                )
                MprSheet.entries.forEach { sh ->
                    FilterChip(
                        selected = scanTargetSheet == sh,
                        onClick = { onSelectTargetSheet(sh) },
                        label = {
                            Text(
                                text = if (sh == activePageSheet) "● ${sh.shortTitle}" else sh.shortTitle,
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontWeight = if (sh == activePageSheet) FontWeight.Bold else FontWeight.Medium
                                )
                            )
                        }
                    )
                }
            }

            // Action Buttons Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        galleryLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                        )
                    },
                    enabled = !isExtracting,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("pick_photos_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.PhotoLibrary,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.btn_pick_photos),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                }

                OutlinedButton(
                    onClick = {
                        val uri = createTempCaptureUri(context)
                        pendingCameraUri = uri
                        cameraLauncher.launch(uri)
                    },
                    enabled = !isExtracting,
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 48.dp)
                        .testTag("camera_capture_button"),
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.CameraAlt,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = stringResource(R.string.btn_camera),
                        style = MaterialTheme.typography.labelLarge,
                        maxLines = 1
                    )
                }
            }

            // Photo Thumbnail Strip
            if (photos.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "${photos.size}/8 फोटो तैयार (एक साथ चारों प्रपत्रों की फोटो चुन सकते हैं)",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f)
                    )
                    TextButton(
                        onClick = onClearPhotos,
                        enabled = !isExtracting,
                        contentPadding = PaddingValues(horizontal = 6.dp, vertical = 0.dp)
                    ) {
                        Text("Clear photos", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.error)
                    }
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    itemsIndexed(photos, key = { _, p -> p.id }) { idx, photo ->
                        Box(
                            modifier = Modifier
                                .size(width = 82.dp, height = 64.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .border(1.5.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(8.dp))
                                .clickable { zoomedPhoto = photo }
                        ) {
                            Image(
                                bitmap = photo.bitmap.asImageBitmap(),
                                contentDescription = photo.label,
                                contentScale = ContentScale.Crop,
                                modifier = Modifier.fillMaxSize()
                            )
                            Surface(
                                color = Color.Black.copy(alpha = 0.6f),
                                shape = RoundedCornerShape(bottomEnd = 6.dp),
                                modifier = Modifier.align(Alignment.TopStart)
                            ) {
                                Text(
                                    text = "#${idx + 1}",
                                    color = Color.White,
                                    style = MaterialTheme.typography.labelSmall,
                                    modifier = Modifier.padding(horizontal = 4.dp, vertical = 1.dp)
                                )
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(2.dp)
                                    .size(20.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.error)
                                    .clickable { onPhotoRemoved(photo.id) },
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Default.Close,
                                    contentDescription = "Remove ${photo.label}",
                                    tint = Color.White,
                                    modifier = Modifier.size(12.dp)
                                )
                            }
                        }
                    }
                }
            }

            // Primary Fill-from-Photo CTA
            Button(
                onClick = onAnalyzeClick,
                enabled = !isExtracting && photos.isNotEmpty(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.tertiary,
                    contentColor = MaterialTheme.colorScheme.onTertiary
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .testTag("fill_sheets_ai_button")
            ) {
                if (isExtracting) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        color = MaterialTheme.colorScheme.onTertiary,
                        strokeWidth = 2.dp
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = progressText.ifBlank { stringResource(R.string.status_extracting) },
                        style = MaterialTheme.typography.labelLarge
                    )
                } else {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = if (photos.size > 1) {
                            "${photos.size} फोटो से चारों शीट भरें"
                        } else {
                            stringResource(R.string.btn_fill_from_photos)
                        },
                        style = MaterialTheme.typography.labelLarge
                    )
                }
            }

            // Smooth shimmer skeleton while AI reads photos
            AnimatedVisibility(visible = isExtracting) {
                ScanningShimmerCard()
            }

            // Status Banner
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = if (statusIsError) {
                    MaterialTheme.colorScheme.errorContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f)
                }
            ) {
                Text(
                    text = statusBanner,
                    style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                    color = if (statusIsError) {
                        MaterialTheme.colorScheme.onErrorContainer
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 8.dp)
                        .testTag("status_banner_text")
                )
            }
        }
    }

    // Full-screen Zoom Photo Dialog
    zoomedPhoto?.let { photo ->
        Dialog(
            onDismissRequest = { zoomedPhoto = null },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.92f))
                    .clickable { zoomedPhoto = null },
                contentAlignment = Alignment.Center
            ) {
                Image(
                    bitmap = photo.bitmap.asImageBitmap(),
                    contentDescription = photo.label,
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(16.dp)
                )
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(20.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IconButton(
                        onClick = {
                            onRotatePhoto(photo.id)
                            zoomedPhoto = null
                        },
                        modifier = Modifier
                            .size(48.dp)
                            .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.RotateRight,
                            contentDescription = "Rotate 90°",
                            tint = Color.White
                        )
                    }
                    IconButton(
                        onClick = { zoomedPhoto = null },
                        modifier = Modifier
                            .size(48.dp)
                            .background(Color.Black.copy(alpha = 0.65f), CircleShape)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close zoomed photo",
                            tint = Color.White
                        )
                    }
                }
            }
        }
    }
}

private fun createTempCaptureUri(context: Context): Uri {
    val dir = File(context.cacheDir, "captures").apply { mkdirs() }
    val file = File(dir, "register_${System.currentTimeMillis()}.jpg")
    return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
}

/**
 * Decodes image at high resolution (up to 2048px) AND applies EXIF rotation
 * so sideways/upside-down camera captures are straightened before AI/OCR reads them.
 */
private fun decodeScaledOrientedBitmap(context: Context, uri: Uri, maxDim: Int = 2048): Bitmap? {
    return try {
        val orientation = try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                ExifInterface(stream).getAttributeInt(
                    ExifInterface.TAG_ORIENTATION,
                    ExifInterface.ORIENTATION_NORMAL
                )
            } ?: ExifInterface.ORIENTATION_NORMAL
        } catch (_: Exception) {
            ExifInterface.ORIENTATION_NORMAL
        }

        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, boundsOpts)
        }
        val maxSide = maxOf(boundsOpts.outWidth, boundsOpts.outHeight)
        var sampleSize = 1
        while (maxSide / sampleSize > maxDim * 2) {
            sampleSize *= 2
        }
        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = context.contentResolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, decodeOpts)
        } ?: return null

        val scaled = if (decoded.width <= maxDim && decoded.height <= maxDim) {
            decoded
        } else {
            val scale = maxDim.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
            val out = Bitmap.createScaledBitmap(
                decoded,
                (decoded.width * scale).toInt().coerceAtLeast(1),
                (decoded.height * scale).toInt().coerceAtLeast(1),
                true
            )
            if (out !== decoded && !decoded.isRecycled) decoded.recycle()
            out
        }

        val matrix = Matrix()
        when (orientation) {
            ExifInterface.ORIENTATION_ROTATE_90 -> matrix.postRotate(90f)
            ExifInterface.ORIENTATION_ROTATE_180 -> matrix.postRotate(180f)
            ExifInterface.ORIENTATION_ROTATE_270 -> matrix.postRotate(270f)
            ExifInterface.ORIENTATION_FLIP_HORIZONTAL -> matrix.preScale(-1f, 1f)
            ExifInterface.ORIENTATION_FLIP_VERTICAL -> matrix.preScale(1f, -1f)
            ExifInterface.ORIENTATION_TRANSPOSE -> {
                matrix.postRotate(90f)
                matrix.preScale(-1f, 1f)
            }
            ExifInterface.ORIENTATION_TRANSVERSE -> {
                matrix.postRotate(270f)
                matrix.preScale(-1f, 1f)
            }
            else -> return scaled
        }

        val rotated = Bitmap.createBitmap(scaled, 0, 0, scaled.width, scaled.height, matrix, true)
        if (rotated !== scaled && !scaled.isRecycled) scaled.recycle()
        rotated
    } catch (_: OutOfMemoryError) {
        null
    } catch (_: Exception) {
        null
    }
}
