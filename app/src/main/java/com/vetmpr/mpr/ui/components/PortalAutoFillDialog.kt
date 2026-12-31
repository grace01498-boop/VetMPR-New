package com.vetmpr.mpr.ui.components

import android.annotation.SuppressLint
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.vetmpr.mpr.data.AuditCategory
import com.vetmpr.mpr.data.AuditLogStore
import com.vetmpr.mpr.data.GeminiKeyStore
import com.vetmpr.mpr.data.GeminiPhotoReader
import com.vetmpr.mpr.data.NetworkMonitor
import com.vetmpr.mpr.data.PortalFieldMapper
import com.vetmpr.mpr.data.PortalFillEntry
import com.vetmpr.mpr.data.PortalLink
import com.vetmpr.mpr.data.PortalStore
import com.vetmpr.mpr.model.MprSheet
import kotlinx.coroutines.launch

/**
 * Online Portal Auto-Fill Hub (v3.1):
 * - Save multiple government/online portal URLs (https/http only).
 * - Opens portals inside a hardened Android WebView (user logs in themselves!).
 * - Reads visible form fields (NEVER passwords, OTPs, CAPTCHAs, hidden, file inputs).
 * - Uses Gemini AI (if saved key & online) + offline Hindi/English fuzzy matcher to map MPR data.
 * - Shows a clear preview before injecting, highlights filled fields green, NEVER auto-submits!
 */
@Composable
fun PortalAutoFillDialog(
    computedCells: Map<String, String>,
    onStatusToast: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var activePortal by remember { mutableStateOf<PortalLink?>(null) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var showAddDialog by remember { mutableStateOf(false) }

    val savedPortals = remember(refreshTick) { PortalStore.loadAll(ctx) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            color = MaterialTheme.colorScheme.background,
            modifier = Modifier.fillMaxSize()
        ) {
            if (activePortal == null) {
                PortalManagerView(
                    portals = savedPortals,
                    computedCells = computedCells,
                    onOpenPortal = { p ->
                        PortalStore.markUsed(ctx, p.id)
                        activePortal = p
                    },
                    onQuickOpenUrl = { rawUrl, sh ->
                        val saved = PortalStore.upsert(ctx, "", rawUrl, sh)
                        if (saved != null) {
                            refreshTick++
                            AuditLogStore.log(ctx, AuditCategory.SYSTEM, "Portal link saved", saved.url)
                            activePortal = saved
                        } else {
                            onStatusToast("सही https:// या http:// पोर्टल लिंक डालें।", true)
                        }
                    },
                    onDeletePortal = { p ->
                        PortalStore.delete(ctx, p.id)
                        refreshTick++
                    },
                    onAddClick = { showAddDialog = true },
                    onCopySummary = {
                        copyText(ctx, PortalFieldMapper.buildCopySummary(computedCells), "VetMPR Data")
                        onStatusToast("✅ पूरा MPR डेटा कॉपी हो गया — किसी भी पोर्टल में पेस्ट करें।", false)
                    },
                    onDismiss = onDismiss
                )
            } else {
                PortalBrowserView(
                    portal = activePortal!!,
                    computedCells = computedCells,
                    scope = scope,
                    onBackToList = {
                        activePortal = null
                        refreshTick++
                    },
                    onCopySummary = {
                        copyText(ctx, PortalFieldMapper.buildCopySummary(computedCells), "VetMPR Data")
                    },
                    onDismiss = onDismiss
                )
            }
        }
    }

    if (showAddDialog) {
        AddPortalLinkDialog(
            onSave = { name, url, sheet ->
                val saved = PortalStore.upsert(ctx, name, url, sheet)
                if (saved != null) {
                    refreshTick++
                    showAddDialog = false
                    AuditLogStore.log(ctx, AuditCategory.SYSTEM, "Portal added", saved.name)
                } else {
                    onStatusToast("कृपया सही https:// या http:// लिंक डालें।", true)
                }
            },
            onDismiss = { showAddDialog = false }
        )
    }
}

@Composable
private fun PortalManagerView(
    portals: List<PortalLink>,
    computedCells: Map<String, String>,
    onOpenPortal: (PortalLink) -> Unit,
    onQuickOpenUrl: (String, MprSheet?) -> Unit,
    onDeletePortal: (PortalLink) -> Unit,
    onAddClick: () -> Unit,
    onCopySummary: () -> Unit,
    onDismiss: () -> Unit
) {
    var quickUrl by remember { mutableStateOf("") }
    var quickSheet by remember { mutableStateOf<MprSheet?>(null) }

    Column(modifier = Modifier.fillMaxSize()) {
        Surface(
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            shadowElevation = 2.dp
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.weight(1f)
                ) {
                    Icon(Icons.Default.Language, contentDescription = null, tint = Color.White)
                    Column {
                        Text(
                            text = "ऑनलाइन पोर्टल AI ऑटो-फिल",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White
                        )
                        Text(
                            text = "लिंक जोड़ें • लॉग-इन ख़ुद करें • AI से भरें • Submit ख़ुद करें",
                            style = MaterialTheme.typography.labelSmall,
                            color = Color.White.copy(alpha = 0.85f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                }
            }
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            // Security Guarantee Note
            Surface(
                shape = RoundedCornerShape(10.dp),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.35f)),
                modifier = Modifier.fillMaxWidth()
            ) {
                Text(
                    text = "सुरक्षा: ऐप पासवर्ड, OTP या CAPTCHA कभी नहीं पढ़ता/सेव करता और कभी अपने-आप Submit नहीं दबाता। आप जाँचकर ख़ुद Submit करें।",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer,
                    modifier = Modifier.padding(10.dp)
                )
            }

            // Quick URL Entry Card
            Card(
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
            ) {
                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("पोर्टल का लिंक यहाँ डालें", style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold))
                    OutlinedTextField(
                        value = quickUrl,
                        onValueChange = { quickUrl = it },
                        label = { Text("https://... (ऑनलाइन पोर्टल URL)") },
                        singleLine = true,
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                    Row(
                        modifier = Modifier.horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        FilterChip(
                            selected = quickSheet == null,
                            onClick = { quickSheet = null },
                            label = { Text("Auto (4 Sheets)", style = MaterialTheme.typography.labelSmall) }
                        )
                        MprSheet.entries.forEach { sh ->
                            FilterChip(
                                selected = quickSheet == sh,
                                onClick = { quickSheet = sh },
                                label = { Text(sh.shortTitle, style = MaterialTheme.typography.labelSmall) }
                            )
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (quickUrl.trim().isNotEmpty()) {
                                    onQuickOpenUrl(quickUrl.trim(), quickSheet)
                                    quickUrl = ""
                                }
                            },
                            enabled = quickUrl.trim().isNotEmpty(),
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Language, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("सेव कर खोलें")
                        }
                        OutlinedButton(onClick = onCopySummary) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy")
                        }
                    }
                }
            }

            // Saved Portals List Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "सेव किए गए पोर्टल (${portals.size})",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold)
                )
                TextButton(onClick = onAddClick) {
                    Icon(Icons.Default.Add, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("नाम के साथ जोड़ें")
                }
            }

            if (portals.isEmpty()) {
                Box(modifier = Modifier.fillMaxWidth().weight(1f), contentAlignment = Alignment.Center) {
                    Text(
                        text = "अभी कोई पोर्टल लिंक सेव नहीं है। ऊपर URL डालकर शुरू करें।",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(portals, key = { it.id }) { p ->
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = MaterialTheme.colorScheme.surface,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                            onClick = { onOpenPortal(p) },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = p.name,
                                        style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = p.url,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = p.targetSheet?.let { "Target: ${it.shortTitle}" } ?: "Target: All 4 Proformas",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant
                                    )
                                }
                                IconButton(onClick = { onDeletePortal(p) }) {
                                    Icon(Icons.Default.Delete, contentDescription = "Delete portal", tint = MaterialTheme.colorScheme.error)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun PortalBrowserView(
    portal: PortalLink,
    computedCells: Map<String, String>,
    scope: kotlinx.coroutines.CoroutineScope,
    onBackToList: () -> Unit,
    onCopySummary: () -> Unit,
    onDismiss: () -> Unit
) {
    val ctx = LocalContext.current
    var webViewRef by remember { mutableStateOf<WebView?>(null) }
    var currentUrl by remember { mutableStateOf(portal.url) }
    var pageProgress by remember { mutableIntStateOf(0) }
    var isMapping by remember { mutableStateOf(false) }
    var bannerMsg by remember { mutableStateOf("पोर्टल में लॉग-इन करके फ़ॉर्म खोलें, फिर नीचे 'AI Auto-Fill' दबाएं।") }
    var bannerIsError by remember { mutableStateOf(false) }
    var pendingEntries by remember { mutableStateOf<List<PortalFillEntry>?>(null) }

    DisposableEffect(Unit) {
        onDispose {
            webViewRef?.destroy()
        }
    }

    val startAiAutofill: () -> Unit = {
        val wv = webViewRef
        if (wv == null) {
            bannerMsg = "पोर्टल अभी लोड हो रहा है..."
            bannerIsError = true
        } else {
            isMapping = true
            bannerMsg = "वेबपेज के फ़ॉर्म खाने पढ़े जा रहे हैं..."
            bannerIsError = false
            wv.evaluateJavascript(PortalFieldMapper.EXTRACT_FIELDS_JS) { raw ->
                val fields = PortalFieldMapper.parseExtractedFields(raw ?: "[]")
                if (fields.isEmpty()) {
                    isMapping = false
                    bannerMsg = "इस पेज पर कोई भरने योग्य फ़ॉर्म नहीं मिला — लॉग-इन करके डेटा एंट्री पेज खोलें।"
                    bannerIsError = true
                } else {
                    scope.launch {
                        val apiKey = GeminiKeyStore.load(ctx)
                        val proxyUrl = GeminiKeyStore.loadProxyUrl(ctx)
                        val online = NetworkMonitor.isOnline(ctx)
                        val offlineMatches = PortalFieldMapper.matchOffline(fields, computedCells, portal.targetSheet)
                        val finalMatches = if ((proxyUrl.isNotEmpty() || apiKey.isNotEmpty()) && online) {
                            val aiRes = GeminiPhotoReader.mapPortalFields(fields, computedCells, portal.targetSheet, apiKey, proxyUrl)
                            aiRes.getOrNull()?.takeIf { it.isNotEmpty() } ?: offlineMatches
                        } else {
                            offlineMatches
                        }
                        isMapping = false
                        if (finalMatches.isEmpty()) {
                            bannerMsg = "${fields.size} खाने मिले, पर किसी MPR डेटा से मैच नहीं हुआ। 'Copy' से पेस्ट कर सकते हैं।"
                            bannerIsError = true
                        } else {
                            pendingEntries = finalMatches
                            bannerMsg = "${finalMatches.size} खाने मैच हुए — जाँचकर 'Fill Now' दबाएं।"
                            bannerIsError = false
                        }
                    }
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        // Top Browser Toolbar
        Surface(
            color = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 6.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = onBackToList) {
                    Icon(Icons.Default.ArrowBack, contentDescription = "Back to portals", tint = Color.White)
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(portal.name, style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold), color = Color.White, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(currentUrl, style = MaterialTheme.typography.labelSmall, color = Color.White.copy(alpha = 0.8f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                IconButton(onClick = { webViewRef?.reload() }) {
                    Icon(Icons.Default.Refresh, contentDescription = "Reload", tint = Color.White)
                }
                IconButton(onClick = {
                    val safe = PortalStore.sanitizeUrl(currentUrl)
                    if (safe != null) {
                        ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(safe)))
                    }
                }) {
                    Icon(Icons.Default.OpenInBrowser, contentDescription = "Open in browser", tint = Color.White)
                }
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close", tint = Color.White)
                }
            }
        }

        if (pageProgress in 1..99) {
            LinearProgressIndicator(
                progress = { pageProgress / 100f },
                modifier = Modifier.fillMaxWidth().height(3.dp)
            )
        }

        // Hardened WebView
        AndroidView(
            factory = { context ->
                WebView(context).apply {
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    settings.javaScriptCanOpenWindowsAutomatically = false
                    settings.setSupportMultipleWindows(false)
                    settings.useWideViewPort = true
                    settings.loadWithOverviewMode = true
                    webChromeClient = object : WebChromeClient() {
                        override fun onProgressChanged(view: WebView?, newProgress: Int) {
                            pageProgress = newProgress
                        }
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val u = request?.url?.toString().orEmpty()
                            val scheme = request?.url?.scheme?.lowercase().orEmpty()
                            // Allow only http/https inside the WebView
                            return !(scheme == "https" || scheme == "http" || u.isBlank())
                        }

                        override fun onPageStarted(view: WebView?, url: String?, favicon: Bitmap?) {
                            if (!url.isNullOrBlank()) currentUrl = url
                        }
                    }
                    loadUrl(portal.url)
                    webViewRef = this
                }
            },
            modifier = Modifier.fillMaxWidth().weight(1f)
        )

        // Bottom AI Auto-Fill Action Bar
        Surface(
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = bannerMsg,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (bannerIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = startAiAutofill,
                        enabled = !isMapping,
                        modifier = Modifier.weight(1f),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        if (isMapping) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp, color = MaterialTheme.colorScheme.onPrimary)
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("AI मैप कर रहा है...")
                        } else {
                            Icon(Icons.Default.AutoAwesome, contentDescription = null, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("AI से फ़ॉर्म भरें")
                        }
                    }
                    OutlinedButton(
                        onClick = {
                            onCopySummary()
                            bannerMsg = "✅ पूरा MPR डेटा कॉपी हो गया।"
                            bannerIsError = false
                        },
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp)
                    ) {
                        Icon(Icons.Default.ContentCopy, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Copy")
                    }
                }
            }
        }
    }

    // Confirm Mapped Fields Dialog before injecting into live government portal
    pendingEntries?.let { list ->
        var editable by remember(list) { mutableStateOf(list) }
        AlertDialog(
            onDismissRequest = { pendingEntries = null },
            shape = RoundedCornerShape(18.dp),
            title = {
                Text(
                    text = "AI मैपिंग जाँचें (${editable.count { it.enabled }}/${editable.size})",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold)
                )
            },
            text = {
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().height(280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    items(editable.indices.toList()) { idx ->
                        val item = editable[idx]
                        Surface(
                            shape = RoundedCornerShape(10.dp),
                            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.45f),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Checkbox(
                                    checked = item.enabled,
                                    onCheckedChange = { checked ->
                                        editable = editable.toMutableList().apply { this[idx] = item.copy(enabled = checked) }
                                    }
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = "${item.webLabel} ← ${item.mprLabel}",
                                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "Value: ${item.value}  (${item.source})",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                        }
                        if (idx < editable.lastIndex) HorizontalDivider(color = Color.Transparent, thickness = 2.dp)
                    }
                }
            },
            confirmButton = {
                Button(onClick = {
                    val js = PortalFieldMapper.buildInjectJs(editable)
                    webViewRef?.evaluateJavascript(js) { res ->
                        val count = res?.trim()?.toIntOrNull() ?: 0
                        bannerMsg = "✅ $count खाने हरे रंग में भर दिए गए — जाँचकर ख़ुद Submit दबाएं।"
                        bannerIsError = false
                        AuditLogStore.log(ctx, AuditCategory.AI, "Portal auto-filled", "${portal.name}: $count fields")
                    }
                    pendingEntries = null
                }) {
                    Text("Fill Now")
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingEntries = null }) { Text("रद्द करें") }
            }
        )
    }
}

@Composable
private fun AddPortalLinkDialog(
    onSave: (String, String, MprSheet?) -> Unit,
    onDismiss: () -> Unit
) {
    var name by remember { mutableStateOf("") }
    var url by remember { mutableStateOf("") }
    var target by remember { mutableStateOf<MprSheet?>(null) }
    AlertDialog(
        onDismissRequest = onDismiss,
        shape = RoundedCornerShape(18.dp),
        title = { Text("नया पोर्टल लिंक जोड़ें") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it.take(60) },
                    label = { Text("पोर्टल का नाम (जैसे: Bharat Pashudhan)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = url,
                    onValueChange = { url = it },
                    label = { Text("लिंक (https://...)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    FilterChip(selected = target == null, onClick = { target = null }, label = { Text("Auto") })
                    MprSheet.entries.forEach { sh ->
                        FilterChip(
                            selected = target == sh,
                            onClick = { target = sh },
                            label = { Text(sh.shortTitle, style = MaterialTheme.typography.labelSmall) }
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = { onSave(name, url, target) },
                enabled = url.trim().isNotEmpty()
            ) {
                Text("सेव करें")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("रद्द करें") }
        }
    )
}

private fun copyText(context: Context, text: String, label: String) {
    val cm = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
    cm.setPrimaryClip(ClipData.newPlainText(label, text))
}
