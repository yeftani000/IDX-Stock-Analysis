package com.idxtascope.ui

import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebStorage
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.ui.text.input.PasswordVisualTransformation
import org.json.JSONObject
import org.json.JSONTokener
import androidx.browser.customtabs.CustomTabsIntent
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

private const val LOGIN_URL = "https://stockbit.com/login"
private fun symbolUrl(code: String) = "https://stockbit.com/symbol/$code"

/** Hosts that stay inside the WebView (Stockbit itself + login providers). Everything else opens in a Custom Tab. */
private val STAY_HOSTS = listOf(
    "stockbit.com",
    "google.com", "gstatic.com", "googleusercontent.com", "googleapis.com",
    "apple.com",
    // Facebook login (dialog/oauth, SDK scripts, CDN and short links)
    "facebook.com", "facebook.net", "fbcdn.net", "fb.com", "fb.me", "fbsbx.com",
)

/** Origins whose cookies are saved/restored with the session file. */
private val SESSION_URLS = listOf(
    "https://stockbit.com", "https://www.stockbit.com", "https://api.stockbit.com", "https://accounts.stockbit.com",
)

private const val DUMP_LS_JS = """(function(){var o={};try{if(/(^|\.)stockbit\.com$/.test(location.hostname)){for(var i=0;i<localStorage.length;i++){var k=localStorage.key(i);o[k]=localStorage.getItem(k)}}}catch(e){}return JSON.stringify(o)})()"""

private fun hostMatches(host: String, suffix: String) = host == suffix || host.endsWith(".$suffix")

private fun staysInApp(uri: Uri): Boolean {
    val host = uri.host?.lowercase().orEmpty()
    if (host.isEmpty()) return true
    // Google Maps etc. should open externally, not as part of login
    if (hostMatches(host, "google.com") && (host.startsWith("maps.") || (uri.path ?: "").startsWith("/maps"))) return false
    return STAY_HOSTS.any { hostMatches(host, it) }
}

private fun openCustomTab(ctx: android.content.Context, url: String) {
    try {
        CustomTabsIntent.Builder().setShowTitle(true).build().launchUrl(ctx, Uri.parse(url))
    } catch (e: Exception) {
        try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }
}

/** Remove the "; wv" and "Version/x.y" tokens so the UA looks like Chrome Mobile. */
private fun chromeLikeUa(ua: String) = ua.replace("; wv", "").replace(Regex(" Version/\\d+(\\.\\d+)*"), "")

/**
 * Stockbit sign-in inside a WebView, behaving like the Omnidex app: Chrome-like user agent and no
 * X-Requested-With header (compatibility mode, on by default), popup sign-in windows, login providers
 * kept in the WebView while other links open in Chrome Custom Tabs, a banner when Google refuses
 * the embedded browser, cookies that persist between launches, and an encrypted session file to save/restore the
 * login across reinstalls (best effort). The app never sees the password.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun StockbitScreen(symbol: String?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val prefs = remember { ctx.getSharedPreferences("idxtascope", 0) }
    val main = remember { Handler(Looper.getMainLooper()) }

    var canBack by remember { mutableStateOf(false) }
    var progress by remember { mutableIntStateOf(0) }
    var loginBlocked by remember { mutableStateOf(false) }
    var compat by remember { mutableStateOf(prefs.getBoolean("compat_login", true)) }
    var popup by remember { mutableStateOf<WebView?>(null) }
    var pendingLs by remember { mutableStateOf<String?>(null) }        // localStorage to inject after a restore
    var pendingExport by remember { mutableStateOf<String?>(null) }    // encrypted session waiting for a save location
    var exportAsk by remember { mutableStateOf(false) }
    var importText by remember { mutableStateOf<String?>(null) }       // encrypted file waiting for a passphrase
    fun toast(m: String) = Toast.makeText(ctx, m, Toast.LENGTH_LONG).show()

    fun applyUa(wv: WebView, on: Boolean) {
        wv.settings.userAgentString = if (on) chromeLikeUa(WebSettings.getDefaultUserAgent(ctx)) else null
    }
    fun checkBlocked(url: String?) {
        if (url != null && (url.contains("disallowed_useragent") || url.contains("/signin/rejected") || url.contains("deniedsigninrejected")))
            loginBlocked = true
    }
    fun closePopup() {
        val p = popup ?: return
        popup = null
        main.post { (p.parent as? ViewGroup)?.removeView(p); p.destroy() }
    }

    /** @return true when the navigation was handled outside the WebView. */
    fun handleNav(uri: Uri): Boolean = when (uri.scheme?.lowercase()) {
        null -> false
        "http", "https" -> if (staysInApp(uri)) false else { openCustomTab(ctx, uri.toString()); true }
        "about", "blob", "data", "javascript", "file" -> false
        // Facebook tries to hand login over to its native app; keep the flow in the WebView instead
        "fb", "fbapi", "fbauth2", "fb-messenger", "fbconnect" -> true
        "intent" -> {
            try {
                val i = Intent.parseUri(uri.toString(), Intent.URI_INTENT_SCHEME)
                i.addCategory(Intent.CATEGORY_BROWSABLE); i.component = null; i.selector = null
                i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                ctx.startActivity(i)
            } catch (_: Exception) {}
            true
        }
        else -> {
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, uri).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
            true
        }
    }

    fun createWebView(isPopup: Boolean): WebView {
        val wv = WebView(ctx)
        wv.layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            javaScriptCanOpenWindowsAutomatically = true
            setSupportMultipleWindows(true)   // needed for Google "popup" sign-in
            builtInZoomControls = false
        }
        applyUa(wv, compat)
        if (WebViewFeature.isFeatureSupported(WebViewFeature.REQUESTED_WITH_HEADER_ALLOW_LIST)) {
            // Don't send X-Requested-With: <package> (Google uses it to detect embedded WebViews)
            WebSettingsCompat.setRequestedWithHeaderOriginAllowList(wv.settings, emptySet())
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(wv, true)
        wv.setDownloadListener { u, _, _, _, _ ->
            try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(u)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean =
                request.isForMainFrame && handleNav(request.url)

            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                checkBlocked(url)
                if (isPopup) {
                    val u = Uri.parse(url)
                    if (u.scheme?.startsWith("http") == true && !staysInApp(u)) { openCustomTab(ctx, url); closePopup() }
                }
            }

            override fun onPageFinished(view: WebView, url: String) {
                CookieManager.getInstance().flush()
                if (!isPopup) {
                    canBack = view.canGoBack()
                    val ls = pendingLs
                    val h = Uri.parse(url).host.orEmpty()
                    if (ls != null && hostMatches(h, "stockbit.com")) {
                        pendingLs = null
                        view.evaluateJavascript("(function(){try{var d=$ls;for(var k in d)localStorage.setItem(k,d[k]);return 1}catch(e){return 0}})()") { view.reload() }
                    }
                }
            }

            override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
                if (!isPopup) canBack = view.canGoBack()
                checkBlocked(url)
            }
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onProgressChanged(view: WebView, newProgress: Int) { if (!isPopup) progress = newProgress }

            override fun onCreateWindow(view: WebView, isDialog: Boolean, isUserGesture: Boolean, resultMsg: Message): Boolean {
                closePopup()
                val child = createWebView(isPopup = true)
                popup = child
                (resultMsg.obj as WebView.WebViewTransport).webView = child
                resultMsg.sendToTarget()
                return true
            }

            override fun onCloseWindow(window: WebView) { if (window === popup) closePopup() }
        }
        return wv
    }

    val web = remember { createWebView(isPopup = false).also { it.loadUrl(LOGIN_URL) } }
    DisposableEffect(Unit) {
        onDispose {
            CookieManager.getInstance().flush()
            closePopup()
            web.destroy()
        }
    }
    val createDoc = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { uri ->
        if (uri != null) {
            try {
                ctx.contentResolver.openOutputStream(uri)?.use { it.write((pendingExport ?: "").toByteArray()) }
                toast("Session saved (encrypted). Keep this file somewhere safe.")
            } catch (e: Exception) { toast("Failed to save: ${e.message}") }
        }
        pendingExport = null
    }
    val openDoc = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try { importText = ctx.contentResolver.openInputStream(uri)?.use { String(it.readBytes()) } }
            catch (e: Exception) { toast("Failed to read file: ${e.message}") }
        }
    }
    fun exportSession(pass: String) {
        web.evaluateJavascript(DUMP_LS_JS) { raw ->
            val cookies = JSONObject()
            SESSION_URLS.forEach { u -> CookieManager.getInstance().getCookie(u)?.let { cookies.put(u, it) } }
            val o = JSONObject().put("v", 1).put("cookies", cookies)
            runCatching { (JSONTokener(raw ?: "null").nextValue() as? String)?.let { o.put("ls", JSONObject(it)) } }
            if (cookies.length() == 0 && !o.has("ls")) { toast("No login session to save yet. Log in first."); return@evaluateJavascript }
            pendingExport = SessionCrypto.encrypt(o.toString(), pass)
            createDoc.launch("idx-ta-scope-session.bin")
        }
    }
    /** @return error message, or null when restored. */
    fun importSession(pass: String): String? {
        val enc = importText ?: return "No file"
        val json = try { SessionCrypto.decrypt(enc, pass) } catch (e: Exception) { return "Wrong passphrase or damaged file" }
        val o = JSONObject(json)
        val cm = CookieManager.getInstance()
        o.optJSONObject("cookies")?.let { c ->
            c.keys().forEach { url ->
                c.getString(url).split("; ").forEach { pair -> cm.setCookie(url, "$pair; Max-Age=2592000; Path=/; Secure") }
            }
        }
        cm.flush()
        pendingLs = o.optJSONObject("ls")?.toString()
        importText = null
        loginBlocked = false
        web.loadUrl(LOGIN_URL)
        toast("Session restored.")
        return null
    }

    BackHandler(enabled = popup != null || canBack) { if (popup != null) closePopup() else web.goBack() }

    Column(modifier) {
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(onClick = { loginBlocked = false; web.loadUrl(LOGIN_URL) }) { Text("Login") }
            if (symbol != null) OutlinedButton(onClick = { web.loadUrl(symbolUrl(symbol)) }) { Text("Open $symbol") }
            OutlinedButton(onClick = { openCustomTab(ctx, web.url ?: symbol?.let(::symbolUrl) ?: LOGIN_URL) }) { Text("Open in Chrome") }
            OutlinedButton(onClick = { exportAsk = true }) { Text("Save session…") }
            OutlinedButton(onClick = { openDoc.launch(arrayOf("*/*")) }) { Text("Restore session…") }
            TextButton(onClick = {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
                WebStorage.getInstance().deleteAllData()
                web.clearCache(true)
                loginBlocked = false
                web.loadUrl(LOGIN_URL)
            }) { Text("Log out") }
        }
        Row(Modifier.padding(horizontal = 12.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Google sign-in compatibility mode", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
            Switch(compat, {
                compat = it
                prefs.edit().putBoolean("compat_login", it).apply()
                applyUa(web, it)
                loginBlocked = false
                web.reload()
            })
        }

        Box(Modifier.fillMaxSize()) {
            AndroidView(factory = { (web.parent as? ViewGroup)?.removeView(web); web }, modifier = Modifier.fillMaxSize())

            popup?.let { p ->
                Column(Modifier.fillMaxSize()) {
                    Surface(color = Color(0xFF141C2E), modifier = Modifier.fillMaxWidth()) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("  Sign-in window", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall)
                            IconButton({ closePopup() }) { Icon(Icons.Filled.Close, "Close") }
                        }
                    }
                    AndroidView(factory = { (p.parent as? ViewGroup)?.removeView(p); p }, modifier = Modifier.fillMaxWidth().weight(1f))
                }
            }

            if (progress in 1..99) LinearProgressIndicator(progress = { progress / 100f }, modifier = Modifier.fillMaxWidth().align(Alignment.TopCenter))

            if (loginBlocked) {
                Card(Modifier.fillMaxWidth().padding(8.dp).align(Alignment.TopCenter), colors = CardDefaults.cardColors(containerColor = Color(0xE6401A22))) {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Google refused sign-in inside the app.", style = MaterialTheme.typography.titleSmall)
                        Row(Modifier.horizontalScroll(rememberScrollState())) {
                            if (!compat) TextButton({
                                compat = true; prefs.edit().putBoolean("compat_login", true).apply()
                                applyUa(web, true); loginBlocked = false; web.reload()
                            }) { Text("Enable compatibility mode") }
                            TextButton({ openCustomTab(ctx, LOGIN_URL) }) { Text("Sign in with Chrome") }
                            TextButton({ loginBlocked = false }) { Text("Close") }
                        }
                    }
                }
            }
        }
    }

    val importing = importText != null
    if (exportAsk || importing) {
        var v by remember(exportAsk, importing) { mutableStateOf("") }
        val minLen = if (importing) 1 else 4
        AlertDialog(
            onDismissRequest = { exportAsk = false; importText = null },
            title = { Text(if (importing) "Session file passphrase" else "Create a passphrase to encrypt") },
            text = {
                OutlinedTextField(v, { v = it }, singleLine = true, label = { Text("Passphrase") },
                    visualTransformation = PasswordVisualTransformation())
            },
            confirmButton = {
                TextButton({
                    if (importing) importSession(v)?.let { toast(it) } else { exportSession(v); exportAsk = false }
                }, enabled = v.length >= minLen) { Text("OK") }
            },
            dismissButton = { TextButton({ exportAsk = false; importText = null }) { Text("Cancel") } },
        )
    }
}
