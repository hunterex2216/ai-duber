package com.example.service

import android.net.Uri
import android.webkit.WebView
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong

data class BrowserConsoleEntry(
    val id: Long,
    val level: String,
    val message: String,
    val timestamp: String
)

data class BrowserBridgeState(
    val isAttached: Boolean = false,
    val currentUrl: String = "",
    val pageTitle: String = "",
    val isLoading: Boolean = false,
    val canGoBack: Boolean = false,
    val canGoForward: Boolean = false,
    val consoleLogs: List<BrowserConsoleEntry> = emptyList()
)

/**
 * Real Browser Automation MCP Bridge connecting Archer AI's built-in sandboxed `WebView`
 * (Tab 4: Browser & DevTools) directly to [ArcherMultimodalMcpServer] (`127.0.0.1:1236`).
 *
 * Exposes live DOM inspection, CSS selector clicking/typing, JS evaluation, and navigation
 * restricted strictly to allowlisted loopback dev servers and HTTPS URLs.
 */
object AntigravityBrowserBridge {

    private const val MAX_CONSOLE_LOGS = 120
    private val logSeq = AtomicLong(1L)

    @Volatile
    private var webViewWeakRef: WeakReference<WebView>? = null

    private val _state = MutableStateFlow(BrowserBridgeState())
    val state: StateFlow<BrowserBridgeState> = _state.asStateFlow()

    private val _pendingNavUrl = MutableStateFlow<String?>(null)
    val pendingNavUrl: StateFlow<String?> = _pendingNavUrl.asStateFlow()

    fun attachWebView(webView: WebView) {
        webViewWeakRef = WeakReference(webView)
        _state.update { it.copy(isAttached = true) }
    }

    fun detachWebView(webView: WebView) {
        if (webViewWeakRef?.get() === webView) {
            webViewWeakRef = null
            _state.update { it.copy(isAttached = false) }
        }
    }

    fun updatePageState(
        url: String? = null,
        title: String? = null,
        isLoading: Boolean? = null,
        canGoBack: Boolean? = null,
        canGoForward: Boolean? = null
    ) {
        _state.update { cur ->
            cur.copy(
                currentUrl = url ?: cur.currentUrl,
                pageTitle = title ?: cur.pageTitle,
                isLoading = isLoading ?: cur.isLoading,
                canGoBack = canGoBack ?: cur.canGoBack,
                canGoForward = canGoForward ?: cur.canGoForward
            )
        }
    }

    fun appendConsoleLog(level: String, message: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        val entry = BrowserConsoleEntry(
            id = logSeq.getAndIncrement(),
            level = level.uppercase(Locale.ROOT),
            message = message.take(500),
            timestamp = ts
        )
        _state.update { cur ->
            cur.copy(consoleLogs = (cur.consoleLogs + entry).takeLast(MAX_CONSOLE_LOGS))
        }
    }

    fun clearConsoleLogs() {
        _state.update { it.copy(consoleLogs = emptyList()) }
    }

    fun consumePendingNavUrl(): String? {
        val current = _pendingNavUrl.value
        _pendingNavUrl.value = null
        return current
    }

    /**
     * Strict URI allowlist for the built-in browser:
     * - Local loopback dev servers (`http://127.0.0.1:<port>/...` or `http://localhost:<port>/...`)
     * - Public HTTPS (`https://...`)
     * Blocks `file://`, `content://`, `javascript:`, `intent:`, and plaintext remote HTTP.
     */
    fun isAllowedBrowserUrl(rawUrl: String): Boolean {
        val uri = runCatching { Uri.parse(rawUrl.trim()) }.getOrNull() ?: return false
        return isAllowedBrowserUri(uri)
    }

    fun isAllowedBrowserUri(uri: Uri): Boolean {
        val scheme = uri.scheme?.lowercase(Locale.ROOT) ?: return false
        val host = uri.host?.lowercase(Locale.ROOT).orEmpty()
        return when {
            scheme == "https" && host.isNotBlank() -> true
            scheme == "http" && (host == "127.0.0.1" || host == "localhost") -> true
            else -> false
        }
    }

    /**
     * Resolves either a full URL (`https://...` / `http://127.0.0.1:...`) or a workspace
     * relative `.html` path (e.g. `index.html`) into a safe browser URL.
     */
    fun resolveTargetUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val normalized = if (trimmed.contains("://")) {
            trimmed
        } else if (trimmed.startsWith("127.0.0.1:") || trimmed.startsWith("localhost:")) {
            "http://$trimmed"
        } else {
            val encoded = trimmed.trimStart('/').split('/')
                .filter { it.isNotBlank() }
                .joinToString("/") { seg ->
                    URLEncoder.encode(seg, StandardCharsets.UTF_8.name()).replace("+", "%20")
                }
            AntigravityHubService.HUB_PREVIEW_BASE_URL + encoded
        }
        return if (isAllowedBrowserUrl(normalized)) normalized else null
    }

    suspend fun navigate(rawTarget: String): JSONObject {
        val safeUrl = resolveTargetUrl(rawTarget)
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "URL blocked by browser policy. Use https://, http://127.0.0.1:<port>, or a workspace HTML path.")

        val webView = webViewWeakRef?.get()
        if (webView == null) {
            _pendingNavUrl.value = safeUrl
            _state.update { it.copy(currentUrl = safeUrl) }
            return JSONObject()
                .put("ok", true)
                .put("queued", true)
                .put("url", safeUrl)
                .put("note", "Browser tab is not open yet; URL queued and will load immediately when Browser tab is opened.")
        }

        withContext(Dispatchers.Main) {
            webView.loadUrl(safeUrl)
        }
        // Brief settle wait so DOM title & state update
        delay(650L)
        val snap = _state.value
        return JSONObject()
            .put("ok", true)
            .put("url", snap.currentUrl.ifBlank { safeUrl })
            .put("title", snap.pageTitle)
    }

    suspend fun inspectDom(): JSONObject {
        val webView = webViewWeakRef?.get()
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "Built-in Browser tab is not active. Open the Browser tab first to inspect live DOM.")

        val js = """
            (function() {
              try {
                var els = Array.from(document.querySelectorAll('a,button,input,textarea,select,[role="button"],[onclick]')).slice(0, 40).map(function(el, i) {
                  var r = el.getBoundingClientRect();
                  var sel = el.id ? ('#' + el.id) : (el.name ? (el.tagName.toLowerCase() + '[name="' + el.name + '"]') : (el.tagName.toLowerCase() + ':nth-of-type(' + (i+1) + ')'));
                  return {
                    tag: el.tagName.toLowerCase(),
                    id: el.id || '',
                    text: (el.innerText || el.value || el.placeholder || el.getAttribute('aria-label') || '').trim().slice(0, 80),
                    selector: sel,
                    x: Math.round(r.left),
                    y: Math.round(r.top),
                    w: Math.round(r.width),
                    h: Math.round(r.height)
                  };
                });
                return JSON.stringify({
                  ok: true,
                  title: document.title || '',
                  url: location.href || '',
                  text: (document.body ? document.body.innerText : '').trim().slice(0, 1800),
                  elements: els
                });
              } catch (e) {
                return JSON.stringify({ ok: false, error: String(e) });
              }
            })();
        """.trimIndent()

        val rawResult = evaluateJsRaw(webView, js)
        val parsed = decodeJsStringReturn(rawResult)
        val obj = runCatching { JSONObject(parsed) }.getOrElse {
            JSONObject().put("ok", false).put("error", "Failed to parse DOM snapshot: ${parsed.take(200)}")
        }
        val errors = JSONArray()
        _state.value.consoleLogs.filter { it.level == "ERROR" }.takeLast(8).forEach {
            errors.put("[${it.timestamp}] ${it.message}")
        }
        obj.put("console_errors", errors)
        return obj
    }

    suspend fun interact(
        action: String,
        selector: String = "",
        text: String = "",
        script: String = ""
    ): JSONObject {
        val webView = webViewWeakRef?.get()
            ?: return JSONObject()
                .put("ok", false)
                .put("error", "Built-in Browser tab is not active. Open the Browser tab first.")

        val safeSel = JSONObject.quote(selector)
        val safeText = JSONObject.quote(text)

        val js = when (action.lowercase(Locale.ROOT)) {
            "click" -> """
                (function() {
                  var el = document.querySelector($safeSel);
                  if (!el) return JSON.stringify({ ok: false, error: 'Element not found for selector: ' + $safeSel });
                  el.scrollIntoView({ block: 'center' });
                  el.click();
                  return JSON.stringify({ ok: true, action: 'click', selector: $safeSel, tag: el.tagName.toLowerCase() });
                })();
            """.trimIndent()

            "type" -> """
                (function() {
                  var el = document.querySelector($safeSel);
                  if (!el) return JSON.stringify({ ok: false, error: 'Input not found for selector: ' + $safeSel });
                  el.focus();
                  el.value = $safeText;
                  el.dispatchEvent(new Event('input', { bubbles: true }));
                  el.dispatchEvent(new Event('change', { bubbles: true }));
                  return JSON.stringify({ ok: true, action: 'type', selector: $safeSel, length: ($safeText).length });
                })();
            """.trimIndent()

            "eval_js" -> {
                if (script.isBlank()) {
                    return JSONObject().put("ok", false).put("error", "'script' is required for eval_js")
                }
                """
                (function() {
                  try {
                    var res = (function() { $script })();
                    return JSON.stringify({ ok: true, action: 'eval_js', result: res === undefined ? 'undefined' : String(res).slice(0, 2000) });
                  } catch (e) {
                    return JSON.stringify({ ok: false, action: 'eval_js', error: String(e) });
                  }
                })();
                """.trimIndent()
            }

            else -> return JSONObject().put("ok", false).put("error", "Unsupported browser action '$action'")
        }

        val raw = evaluateJsRaw(webView, js)
        val decoded = decodeJsStringReturn(raw)
        return runCatching { JSONObject(decoded) }.getOrElse {
            JSONObject().put("ok", true).put("raw", decoded.take(1000))
        }
    }

    private suspend fun evaluateJsRaw(webView: WebView, script: String): String {
        val deferred = CompletableDeferred<String>()
        withContext(Dispatchers.Main) {
            webView.evaluateJavascript(script) { value ->
                if (!deferred.isCompleted) deferred.complete(value ?: "null")
            }
        }
        return withTimeoutOrNull(6000L) { deferred.await() } ?: "null"
    }

    private fun decodeJsStringReturn(raw: String): String {
        val trimmed = raw.trim()
        if (trimmed.startsWith("\"") && trimmed.endsWith("\"")) {
            return runCatching { JSONObject("{\"v\":$trimmed}").getString("v") }.getOrDefault(trimmed)
        }
        return trimmed
    }
}
