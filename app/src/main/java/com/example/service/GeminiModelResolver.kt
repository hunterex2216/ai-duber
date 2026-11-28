package com.example.service

import android.graphics.Bitmap
import android.util.Base64
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ResolvedModels(val live: List<String>, val brain: List<String>)

/**
 * Dynamically discovers the latest available Gemini Live & Multimodal Brain models for the
 * active API key, prioritizing Gemini 3.8 / 4.x official models and excluding deprecated tiers.
 */
object GeminiModelResolver {
    @Volatile var cached: ResolvedModels? = null
    @Volatile private var cachedAt = 0L

    private val brainExclude = Regex("tts|image|live|embedding|audio|robotics|computer-use|learnlm|customtools|nano|veo|lyria|aqa|translate|exp-|gemma|diffusion|1\\.5|2\\.0")

    private fun version(name: String): Double =
        Regex("gemini-(\\d+(?:\\.\\d+)?)").find(name)?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0

    private fun stable(name: String) = !(name.contains("preview") || name.contains("exp"))

    fun resolve(key: String): ResolvedModels? {
        val now = System.currentTimeMillis()
        cached?.let { if (now - cachedAt < 6 * 3600_000L) return it }
        if (key.isBlank()) return null
        return try {
            val c = URL("https://generativelanguage.googleapis.com/v1beta/models?pageSize=200&key=$key")
                .openConnection() as HttpURLConnection
            c.connectTimeout = 4000; c.readTimeout = 5000
            if (c.responseCode != 200) return null
            val arr: JSONArray = JSONObject(c.inputStream.bufferedReader().readText()).optJSONArray("models") ?: return null
            val live = mutableListOf<String>()
            val brain = mutableListOf<String>()
            for (i in 0 until arr.length()) {
                val o = arr.getJSONObject(i)
                val name = o.optString("name")
                val methods = o.optJSONArray("supportedGenerationMethods")
                val has = { m: String -> (0 until (methods?.length() ?: 0)).any { methods!!.optString(it) == m } }
                val low = name.lowercase()
                if (has("bidiGenerateContent") &&
                    !low.contains("translate") &&
                    !low.contains("image") &&
                    !low.contains("transcribe") &&
                    !low.contains("genie") &&
                    !low.contains("robotics")
                ) {
                    live.add(name)
                } else if (has("generateContent") && low.startsWith("models/gemini-") && !brainExclude.containsMatchIn(low)) {
                    brain.add(name)
                }
            }
            val liveSorted = live.sortedWith(
                compareByDescending<String> { version(it) }
                    .thenByDescending { !it.contains("thinking") && !it.contains("extended") }
                    .thenByDescending { stable(it) }
            )
            val brainSorted = brain.sortedWith(
                compareByDescending<String> { version(it) }
                    .thenByDescending { it.contains("flash") && !it.contains("lite") }
                    .thenByDescending { it.contains("-pro") }
                    .thenByDescending { stable(it) }
            )
            ResolvedModels(liveSorted, brainSorted).also { cached = it; cachedAt = now }
        } catch (_: Exception) { null }
    }
}

/**
 * Official Archer AI Multi-Step Planning Brain:
 * Uses the latest Gemini 3.8 Flash / 3.5 Flash Lite / 4-series planning models to analyze
 * live UI trees and screen frames and produce concrete, screen-verified multi-step plans.
 */
object GeminiBrainClient {
    private val FALLBACK = listOf(
        "models/gemini-3.8-flash",
        "models/gemini-3.5-flash-lite",
        "models/gemini-4-argon"
    )

    fun think(key: String, prompt: String, image: Bitmap?): String {
        val models = (GeminiModelResolver.cached?.brain.orEmpty().take(3) + FALLBACK).distinct()
        var lastErr = ""
        AgentTaskProgressBus.update(
            phase = MultiStepPhase.PLANNING,
            taskTitle = "মাল্টি-স্টেপ এআই ব্রেইন পরিকল্পনা",
            stepLabel = "সর্বশেষ Gemini মডেল দিয়ে ধাপ বিশ্লেষণ হচ্ছে...",
            stepIndex = 1,
            totalSteps = 3,
            model = models.firstOrNull() ?: "gemini-3.8-flash"
        )
        for (m in models.take(5)) {
            try {
                val r = call(key, m, prompt, image)
                if (!r.isNullOrBlank()) {
                    AgentTaskProgressBus.update(
                        phase = MultiStepPhase.ACTING,
                        taskTitle = "মাল্টি-স্টেপ পরিকল্পনা প্রস্তুত",
                        stepLabel = r.lines().firstOrNull().orEmpty().take(70),
                        stepIndex = 2,
                        totalSteps = 3,
                        model = m
                    )
                    return r
                }
            } catch (e: Exception) { lastErr = e.message ?: "" }
        }
        AgentTaskProgressBus.update(
            phase = MultiStepPhase.ERROR,
            taskTitle = "এআই ব্রেইন সংযোগ বিঘ্নিত",
            stepLabel = lastErr.ifBlank { "মডেল রেসপন্স পাওয়া যায়নি" }
        )
        return "deep_think unavailable ($lastErr)"
    }

    private fun call(key: String, model: String, prompt: String, image: Bitmap?): String? {
        val pkg = ScreenMemory.currentPkg
        val appGuide = AppKnowledgeRegistry.guideForPackage(pkg)
        val parts = JSONArray().put(JSONObject().put("text", "$prompt\n\nAPP BLUEPRINT ($pkg): $appGuide"))
        if (image != null) {
            val bos = ByteArrayOutputStream()
            val scaled = if (image.width > 1000) Bitmap.createScaledBitmap(image, 1000, image.height * 1000 / image.width, true) else image
            scaled.compress(Bitmap.CompressFormat.JPEG, 72, bos)
            parts.put(JSONObject().put("inlineData", JSONObject()
                .put("mimeType", "image/jpeg").put("data", Base64.encodeToString(bos.toByteArray(), Base64.NO_WRAP))))
        }
        val body = JSONObject()
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text",
                "You are the official Archer AI Multi-Step Planning Brain for an autonomous Android OS agent. " +
                    "Given the user's goal, live UI elements (label@x,y), and screenshot, reply with a SHORT numbered plan of concrete, screen-verified UI actions. " +
                    "CRITICAL: (1) Always verify the current foreground app and visible elements before tapping or typing. " +
                    "(2) For WhatsApp/messaging, locate the recipient via visible chat rows or top Search bar, open the exact chat, type ONLY in the bottom message composer, and verify delivery. " +
                    "(3) For YouTube searches, use OPEN_APP target='YouTube' extra='<clean query>' or type ONLY the clean query with extra='TYPE' (never tap 'Voice search' mic). " +
                    "(4) Never type command words like 'CLICK' or coordinates into input boxes. Be precise, max 6 steps, zero fluff."))))
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
            .put("generationConfig", JSONObject().put("temperature", 0.2).put("maxOutputTokens", 1500))
        val c = URL("https://generativelanguage.googleapis.com/v1beta/$model:generateContent?key=$key")
            .openConnection() as HttpURLConnection
        c.requestMethod = "POST"; c.doOutput = true
        c.connectTimeout = 6000; c.readTimeout = 40000
        c.setRequestProperty("Content-Type", "application/json")
        c.outputStream.use { it.write(body.toString().toByteArray()) }
        if (c.responseCode != 200) throw RuntimeException("$model http ${c.responseCode}")
        val resp = JSONObject(c.inputStream.bufferedReader().readText())
        val ps = resp.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts") ?: return null
        val sb = StringBuilder()
        for (i in 0 until ps.length()) sb.append(ps.optJSONObject(i)?.optString("text").orEmpty())
        return sb.toString().trim()
    }
}
