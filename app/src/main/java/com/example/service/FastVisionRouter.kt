package com.example.service

import android.graphics.Bitmap
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.coroutines.resume

/**
 * Vision mode supported by [FastVisionRouter].
 */
enum class FastVisionMode(val wireName: String) {
    FAST_UI_TREE("fast_ui_tree"),
    LIVE_SCREEN("live_screen"),
    AUTO("auto");

    companion object {
        fun fromWire(raw: String?): FastVisionMode {
            return when (raw?.trim()?.lowercase(Locale.ROOT)) {
                "fast_ui_tree", "ui_tree", "tree" -> FAST_UI_TREE
                "live_screen", "screen", "screenshot" -> LIVE_SCREEN
                else -> AUTO
            }
        }
    }
}

/**
 * Unified perception payload returned by [FastVisionRouter] for MCP `multimodal_see_screen`.
 */
data class FastVisionResult(
    val requestedMode: String,
    val resolvedMode: String,
    val latencyMs: Long,
    val packageName: String = "",
    val windowTitle: String = "",
    val screenWidth: Int = 0,
    val screenHeight: Int = 0,
    val isKeyboardVisible: Boolean = false,
    val uiTreeAvailable: Boolean = false,
    val uiNodeCount: Int = 0,
    val clickableCount: Int = 0,
    val textNodesJson: JSONArray = JSONArray(),
    val clickableElementsJson: JSONArray = JSONArray(),
    val imageAttached: Boolean = false,
    val jpegBase64: String = "",
    val imageWidth: Int = 0,
    val imageHeight: Int = 0,
    val jpegBytes: Int = 0,
    val visualSummary: String = "",
    val note: String = ""
) {
    fun toJson(includeBase64Field: Boolean = true): JSONObject = JSONObject().apply {
        put("requested_mode", requestedMode)
        put("resolved_mode", resolvedMode)
        put("latency_ms", latencyMs)
        put("package_name", packageName)
        put("window_title", windowTitle)
        put("screen_resolution", if (screenWidth > 0 && screenHeight > 0) "${screenWidth}x${screenHeight}" else "")
        put("screen_width", screenWidth)
        put("screen_height", screenHeight)
        put("keyboard_visible", isKeyboardVisible)
        put("ui_tree_available", uiTreeAvailable)
        put("ui_node_count", uiNodeCount)
        put("clickable_count", clickableCount)
        put("visible_text_nodes", textNodesJson)
        put("clickable_elements", clickableElementsJson)
        put("image_attached", imageAttached)
        if (imageAttached) {
            put("image_width", imageWidth)
            put("image_height", imageHeight)
            put("image_mime_type", "image/jpeg")
            put("image_bytes", jpegBytes)
            if (includeBase64Field) {
                put("image_base64", jpegBase64)
            }
        }
        put("visual_summary", visualSummary)
        if (note.isNotBlank()) {
            put("note", note)
        }
    }
}

/**
 * Ultra-fast multimodal screen perception router for Antigravity MCP (`multimodal_see_screen`).
 *
 * Modes:
 * - `"fast_ui_tree"`: Reads active package, visible text nodes, clickable elements, and screen bounds
 *   directly from [CubeAccessibilityService] in milliseconds without bitmap encoding.
 * - `"live_screen"`: Captures the latest screen frame via [PermanentScreenCaptureService] /
 *   [ScreenCaptureSessionBus] as a compact JPEG base64 string + resolution + visual summary.
 * - `"auto"` (default): Runs `"fast_ui_tree"` first. Returns immediately when the UI tree is rich;
 *   automatically attaches `"live_screen"` when the foreground screen is visual/graphic/WebView-heavy
 *   or when Accessibility UI nodes are sparse/unavailable.
 */
object FastVisionRouter {

    private const val MAX_TEXT_NODES = 90
    private const val MAX_CLICKABLE_NODES = 60
    private const val MAX_SCREEN_JPEG_DIM = 720
    private const val SCREEN_JPEG_QUALITY = 62

    // Thresholds for deciding whether a UI tree alone is rich enough in "auto" mode.
    private const val RICH_TEXT_NODE_THRESHOLD = 4
    private const val RICH_CHAR_COUNT_THRESHOLD = 45

    private data class CapturedFramePayload(
        val jpegBase64: String,
        val width: Int,
        val height: Int,
        val byteCount: Int
    )

    suspend fun captureScreen(
        modeRaw: String? = "auto",
        includeVisualContextDescription: Boolean = true
    ): FastVisionResult {
        val startedAt = System.currentTimeMillis()
        val mode = FastVisionMode.fromWire(modeRaw)

        return when (mode) {
            FastVisionMode.FAST_UI_TREE -> {
                val obs = readUiTreeFast()
                buildResult(
                    requestedMode = mode.wireName,
                    resolvedMode = "fast_ui_tree",
                    startedAtMs = startedAt,
                    observation = obs,
                    frame = null,
                    includeVisualContextDescription = includeVisualContextDescription,
                    note = if (obs == null) {
                        "CubeAccessibilityService is not active or active window root is unavailable."
                    } else ""
                )
            }

            FastVisionMode.LIVE_SCREEN -> {
                // Lightweight metadata lookup if accessibility is active, paired with live JPEG capture.
                val obs = readUiTreeFast()
                val frame = captureLiveScreenJpeg()
                buildResult(
                    requestedMode = mode.wireName,
                    resolvedMode = "live_screen",
                    startedAtMs = startedAt,
                    observation = obs,
                    frame = frame,
                    includeVisualContextDescription = includeVisualContextDescription,
                    note = if (frame == null) {
                        "Screen frame unavailable — enable Permanent Screen Capture or Accessibility screenshot."
                    } else ""
                )
            }

            FastVisionMode.AUTO -> {
                val obs = readUiTreeFast()
                if (obs != null && isUiTreeRichEnough(obs)) {
                    buildResult(
                        requestedMode = mode.wireName,
                        resolvedMode = "fast_ui_tree",
                        startedAtMs = startedAt,
                        observation = obs,
                        frame = null,
                        includeVisualContextDescription = includeVisualContextDescription,
                        note = "Returned UI tree immediately (rich structured screen detected)."
                    )
                } else {
                    val frame = captureLiveScreenJpeg()
                    val resolved = when {
                        obs != null && frame != null -> "fast_ui_tree+live_screen"
                        frame != null -> "live_screen"
                        obs != null -> "fast_ui_tree"
                        else -> "unavailable"
                    }
                    val reason = when {
                        obs == null && frame != null -> "Accessibility UI tree unavailable; attached live_screen frame."
                        obs != null && frame != null -> "Screen appears visual/graphic or WebView-heavy; attached live_screen JPEG alongside UI tree."
                        obs == null && frame == null -> "Neither CubeAccessibilityService nor PermanentScreenCaptureService returned screen data."
                        else -> "Sparse UI tree returned; live_screen frame was unavailable."
                    }
                    buildResult(
                        requestedMode = mode.wireName,
                        resolvedMode = resolved,
                        startedAtMs = startedAt,
                        observation = obs,
                        frame = frame,
                        includeVisualContextDescription = includeVisualContextDescription,
                        note = reason
                    )
                }
            }
        }
    }

    /**
     * Reads the active foreground window hierarchy directly from [CubeAccessibilityService]
     * on the Main thread with a tight timeout so it completes in milliseconds.
     */
    private suspend fun readUiTreeFast(): RichScreenObservation? {
        val service = AccessibilityAutomationBus.serviceInstance ?: return null
        return withTimeoutOrNull(1800L) {
            withContext(Dispatchers.Main) {
                runCatching { service.captureRichScreenObservation() }.getOrNull()
            }
        }
    }

    /**
     * Determines whether the Accessibility UI tree carries enough readable native content
     * to skip JPEG capture in `"auto"` mode.
     */
    private fun isUiTreeRichEnough(obs: RichScreenObservation): Boolean {
        if (obs.nodes.isEmpty()) return false

        val pkgLower = obs.packageName.lowercase(Locale.ROOT)
        // Media/camera/game/canvas-centric apps benefit from a real visual frame.
        val visualHeavyPackage = pkgLower.contains("camera") ||
            pkgLower.contains("gallery") ||
            pkgLower.contains("photos") ||
            pkgLower.contains("youtube") ||
            pkgLower.contains("netflix") ||
            pkgLower.contains("maps")

        var meaningfulTextNodes = 0
        var totalReadableChars = 0
        var webViewOrSurfaceCount = 0

        for (node in obs.nodes) {
            val clsLower = node.className.lowercase(Locale.ROOT)
            if (clsLower.contains("webview") || clsLower.contains("surfaceview") || clsLower.contains("textureview") || clsLower.contains("opengl")) {
                webViewOrSurfaceCount++
            }
            val label = node.text.ifBlank { node.contentDesc }.trim()
            if (label.length >= 2) {
                meaningfulTextNodes++
                totalReadableChars += label.length
            }
        }

        if (visualHeavyPackage && meaningfulTextNodes < 10) return false
        if (webViewOrSurfaceCount > 0 && meaningfulTextNodes < 6) return false

        return meaningfulTextNodes >= RICH_TEXT_NODE_THRESHOLD &&
            totalReadableChars >= RICH_CHAR_COUNT_THRESHOLD
    }

    /**
     * Captures the latest screen bitmap via [ScreenCaptureSessionBus] (backed by
     * [PermanentScreenCaptureService] with Accessibility screenshot fallback) and encodes it
     * to a compact base64 JPEG on [Dispatchers.Default].
     */
    private suspend fun captureLiveScreenJpeg(): CapturedFramePayload? {
        val bitmap: Bitmap = withTimeoutOrNull(4200L) {
            // Fast path: if MediaProjection is actively streaming frames, grab latest cached frame directly.
            val busState = ScreenCaptureSessionBus.state.value
            val cached = ScreenCaptureSessionBus.latestCapturedBitmap
            if (busState.hasMediaProjectionGrant && busState.isCapturingFrames && cached != null && !cached.isRecycled) {
                return@withTimeoutOrNull cached
            }

            // Otherwise request best available frame from ScreenCaptureSessionBus.
            val busFrame = suspendCancellableCoroutine<Bitmap?> { cont ->
                var resumed = false
                try {
                    ScreenCaptureSessionBus.captureBestAvailableScreenFrame { bmp ->
                        if (!resumed && cont.isActive) {
                            resumed = true
                            cont.resume(bmp)
                        }
                    }
                } catch (_: Exception) {
                    if (!resumed && cont.isActive) {
                        resumed = true
                        cont.resume(null)
                    }
                }
            }
            busFrame ?: AccessibilityAutomationBus.serviceInstance?.captureRealScreenBitmapForAgent()
        } ?: return null

        return withContext(Dispatchers.Default) {
            runCatching {
                if (bitmap.isRecycled) return@runCatching null
                val origW = bitmap.width.coerceAtLeast(1)
                val origH = bitmap.height.coerceAtLeast(1)
                val scaled: Bitmap = if (origW > MAX_SCREEN_JPEG_DIM || origH > MAX_SCREEN_JPEG_DIM) {
                    val ratio = MAX_SCREEN_JPEG_DIM.toFloat() / maxOf(origW, origH).toFloat()
                    val targetW = (origW * ratio).toInt().coerceAtLeast(1)
                    val targetH = (origH * ratio).toInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(bitmap, targetW, targetH, true)
                } else {
                    bitmap
                }
                val out = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, SCREEN_JPEG_QUALITY, out)
                val bytes = out.toByteArray()
                val encodedW = scaled.width
                val encodedH = scaled.height
                if (scaled !== bitmap) {
                    runCatching { scaled.recycle() }
                }
                CapturedFramePayload(
                    jpegBase64 = Base64.encodeToString(bytes, Base64.NO_WRAP),
                    width = encodedW,
                    height = encodedH,
                    byteCount = bytes.size
                )
            }.getOrNull()
        }
    }

    private fun buildResult(
        requestedMode: String,
        resolvedMode: String,
        startedAtMs: Long,
        observation: RichScreenObservation?,
        frame: CapturedFramePayload?,
        includeVisualContextDescription: Boolean,
        note: String
    ): FastVisionResult {
        val textNodesArr = JSONArray()
        val clickableArr = JSONArray()
        var textCount = 0
        var clickCount = 0

        if (observation != null) {
            for (node in observation.nodes) {
                val label = node.bestLabel
                val boundsArr = JSONArray()
                    .put(node.bounds.left)
                    .put(node.bounds.top)
                    .put(node.bounds.right)
                    .put(node.bounds.bottom)

                if (textCount < MAX_TEXT_NODES && (node.text.isNotBlank() || node.contentDesc.isNotBlank() || node.hintText.isNotBlank())) {
                    textNodesArr.put(
                        JSONObject().apply {
                            put("index", node.index)
                            put("zone", node.zone)
                            put("class", node.className)
                            if (node.text.isNotBlank()) put("text", node.text)
                            if (node.contentDesc.isNotBlank() && node.contentDesc != node.text) put("desc", node.contentDesc)
                            if (node.hintText.isNotBlank()) put("hint", node.hintText)
                            if (node.viewId.isNotBlank()) put("id", node.viewId)
                            put("bounds", boundsArr)
                            put("center", JSONArray().put(node.cx).put(node.cy))
                            put("clickable", node.clickable)
                            if (node.editable) put("editable", true)
                        }
                    )
                    textCount++
                }

                if (clickCount < MAX_CLICKABLE_NODES && (node.clickable || node.editable)) {
                    clickableArr.put(
                        JSONObject().apply {
                            put("index", node.index)
                            put("label", label.ifBlank { node.className })
                            put("class", node.className)
                            if (node.viewId.isNotBlank()) put("id", node.viewId)
                            put("bounds", boundsArr)
                            put("center", JSONArray().put(node.cx).put(node.cy))
                            if (node.editable) put("editable", true)
                            if (node.scrollable) put("scrollable", true)
                        }
                    )
                    clickCount++
                }
            }
        }

        val summary = if (includeVisualContextDescription) {
            buildVisualContextSummary(observation, frame, resolvedMode)
        } else ""

        val latencyMs = (System.currentTimeMillis() - startedAtMs).coerceAtLeast(1L)
        return FastVisionResult(
            requestedMode = requestedMode,
            resolvedMode = resolvedMode,
            latencyMs = latencyMs,
            packageName = observation?.packageName.orEmpty(),
            windowTitle = observation?.windowTitle.orEmpty(),
            screenWidth = observation?.screenWidth ?: frame?.width ?: 0,
            screenHeight = observation?.screenHeight ?: frame?.height ?: 0,
            isKeyboardVisible = observation?.isKeyboardVisible ?: false,
            uiTreeAvailable = observation != null,
            uiNodeCount = observation?.nodes?.size ?: 0,
            clickableCount = clickCount,
            textNodesJson = textNodesArr,
            clickableElementsJson = clickableArr,
            imageAttached = frame != null,
            jpegBase64 = frame?.jpegBase64.orEmpty(),
            imageWidth = frame?.width ?: 0,
            imageHeight = frame?.height ?: 0,
            jpegBytes = frame?.byteCount ?: 0,
            visualSummary = summary,
            note = note
        )
    }

    private fun buildVisualContextSummary(
        observation: RichScreenObservation?,
        frame: CapturedFramePayload?,
        resolvedMode: String
    ): String = buildString {
        append("Mode: ").append(resolvedMode)
        if (observation != null) {
            append(" | App: ").append(observation.packageName.ifBlank { "unknown" })
            if (observation.windowTitle.isNotBlank()) {
                append(" (").append(observation.windowTitle).append(")")
            }
            append(" | Screen: ").append(observation.screenWidth).append("x").append(observation.screenHeight)
            append(" | Nodes: ").append(observation.nodes.size)
            if (observation.isKeyboardVisible) append(" | Keyboard: open")
            val topPreview = observation.nodes
                .map { it.bestLabel }
                .filter { it.isNotBlank() }
                .distinct()
                .take(8)
                .joinToString(", ")
            if (topPreview.isNotBlank()) {
                append(" | Visible highlights: ").append(topPreview.take(260))
            }
        }
        if (frame != null) {
            append(" | Live JPEG: ").append(frame.width).append("x").append(frame.height)
                .append(" (").append(frame.byteCount / 1024).append(" KB)")
        }
    }
}
