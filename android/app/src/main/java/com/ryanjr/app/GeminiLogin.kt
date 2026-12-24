package com.ryanjr.app

import android.annotation.SuppressLint
import android.webkit.CookieManager
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

/**
 * A small in-app browser that signs in to gemini.google.com. The user logs in once inside this window;
 * Android's CookieManager can then read the whole cookie string for the domain (HttpOnly ones included,
 * such as __Secure-1PSID and SAPISID), which we hand back. The server needs the full set, not just one
 * or two cookies, so we capture the entire header. This is the only way on Android to read these without devtools.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun GeminiWebLogin(close: () -> Unit, captured: (String) -> Unit) {
    var status by remember { mutableStateOf("Sign in to your Google account") }
    var done by remember { mutableStateOf(false) }

    fun grab(): Boolean {
        val all = CookieManager.getInstance().getCookie("https://gemini.google.com") ?: ""
        // Wait until the real session cookie is present, then capture the full header.
        if (!all.contains("__Secure-1PSID=")) return false
        CookieManager.getInstance().flush()
        if (!done) { done = true; captured(all) }
        return true
    }

    Dialog(close, DialogProperties(usePlatformDefaultWidth = false, dismissOnClickOutside = false)) {
        Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    IconButton(close) { Icon(Icons.Rounded.Close, "Close") }
                    Text(status, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, maxLines = 1)
                    TextButton({ if (!grab()) status = "Not signed in yet. Finish logging in." }) { Text("Done") }
                }
                AndroidView(
                    factory = { c ->
                        CookieManager.getInstance().setAcceptCookie(true)
                        WebView(c).apply {
                            CookieManager.getInstance().setAcceptThirdPartyCookies(this, true)
                            settings.javaScriptEnabled = true
                            settings.domStorageEnabled = true
                            // A real Chrome user-agent so Google does not block the login as an unsafe browser.
                            settings.userAgentString = "Mozilla/5.0 (Linux; Android 13; Pixel 7) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/125.0.0.0 Mobile Safari/537.36"
                            webViewClient = object : WebViewClient() {
                                override fun onPageFinished(view: WebView?, url: String?) {
                                    if (url != null && url.startsWith("https://gemini.google.com") && grab()) status = "Signed in. Connecting..."
                                }
                            }
                            loadUrl("https://gemini.google.com/app")
                        }
                    },
                    modifier = Modifier.weight(1f).fillMaxWidth(),
                )
            }
        }
    }
}
