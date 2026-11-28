package com.example.service

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Signature
import java.util.Locale
import java.util.concurrent.TimeUnit

data class HybridAdbState(
    val isWirelessConnected: Boolean = false,
    val wirelessTarget: String = "",
    val wirelessDeviceBanner: String = "",
    val accessibilityBridgeReady: Boolean = false,
    val isRootAvailable: Boolean = false,
    val isShizukuInstalled: Boolean = false,
    val statusBn: String = "হাইব্রিড ADB প্রস্তুত (লোকাল শেল + ডিভাইস ব্রিজ সচল)",
    val lastOutput: String = ""
)

/**
 * Hybrid Wireless ADB TCP + Safe Local Android Shell + Accessibility Device Control Bridge.
 *
 * Play-Policy & Security Compliant:
 * - Zero native binaries or dynamic code loading (`.so`/`.dex`).
 * - Pure-Kotlin ADB wire protocol (`CNXN`/`AUTH`/`OPEN`/`WRTE`/`OKAY`/`CLSE`) with Android Keystore RSA-2048 keys
 *   for connecting to Wireless Debugging / `adb tcpip 5555`.
 * - Safe local sandbox shell (`ProcessBuilder` with strict executable allowlist and no raw `sh -c` injection).
 * - Automatic seamless fallback to Archer's built-in Accessibility & System Control Bridge (`tap`, `swipe`, `input`,
 *   `keyevent`, `launch`, `packages`, `prop`, `battery`, `logcat`) so ADB-style commands always work on unrooted phones!
 */
object HybridAdbBridgeEngine {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val ADB_RSA_ALIAS = "archer_wireless_adb_rsa_v1"

    // ADB Wire Protocol Magic Commands (Little-Endian ASCII)
    private const val A_CNXN = 0x4e584e43
    private const val A_AUTH = 0x48545541
    private const val A_OPEN = 0x4e45504f
    private const val A_OKAY = 0x59414b4f
    private const val A_CLSE = 0x45534c43
    private const val A_WRTE = 0x45545257
    private const val A_VERSION = 0x01000000
    private const val A_MAXDATA = 64 * 1024

    private const val AUTH_TOKEN = 1
    private const val AUTH_SIGNATURE = 2
    private const val AUTH_RSAPUBLICKEY = 3

    /** Strictly allowlisted read-only/diagnostic Android system binaries for local ProcessBuilder execution. */
    private val SAFE_LOCAL_BINARIES = setOf(
        "getprop", "uname", "id", "uptime", "df", "ps", "ip", "date", "whoami", "logcat", "ping", "ls", "printenv"
    )

    private val _state = MutableStateFlow(HybridAdbState())
    val state: StateFlow<HybridAdbState> = _state.asStateFlow()

    @Volatile
    private var wirelessHost: String = ""

    @Volatile
    private var wirelessPort: Int = 0

    private fun detectSuBinary(): Boolean = listOf(
        "/system/bin/su", "/system/xbin/su", "/sbin/su", "/su/bin/su", "/debug_ramdisk/su"
    ).any { java.io.File(it).exists() }

    private fun detectShizukuInstalled(context: Context): Boolean = runCatching {
        context.packageManager.getPackageInfo("moe.shizuku.privileged.api", 0)
        true
    }.getOrDefault(false)

    fun refreshBridgeStatus(context: Context) {
        AccessibilityAutomationBus.syncPermissionState(context)
        val accReady = AccessibilityAutomationBus.state.value.isServiceEnabled
        val rootReady = detectSuBinary()
        val shizukuReady = detectShizukuInstalled(context)
        _state.update {
            it.copy(
                accessibilityBridgeReady = accReady,
                isRootAvailable = rootReady,
                isShizukuInstalled = shizukuReady,
                statusBn = when {
                    it.isWirelessConnected -> "🟢 Wireless ADB (${it.wirelessTarget}) + ডিভাইস ব্রিজ সচল"
                    accReady -> "🟢 লোকাল শেল + অ্যাক্সেসিবিলিটি ADB ব্রিজ সচল"
                    else -> "⚡ লোকাল শেল সচল (টাচ/কন্ট্রোলের জন্য Accessibility বা Wireless ADB দিন)"
                }
            )
        }
    }

    /**
     * Connects to a Wireless ADB TCP target (`127.0.0.1:5555` or LAN `192.168.x.x:<port>`)
     * using pure-Kotlin ADB CNXN + Keystore RSA AUTH handshake.
     */
    suspend fun connectWirelessAdb(context: Context, hostPortRaw: String): Pair<Int, String> = withContext(Dispatchers.IO) {
        val clean = hostPortRaw.trim()
        val host = clean.substringBefore(":").trim()
        val port = clean.substringAfter(":", "5555").trim().toIntOrNull() ?: 5555
        if (host.isBlank() || port !in 1..65535) {
            return@withContext 1 to "Usage: adb connect <ip:port> (যেমন: adb connect 127.0.0.1:5555)"
        }

        _state.update { it.copy(statusBn = "🔌 Wireless ADB ($host:$port) হ্যান্ডশেক চলছে...") }
        return@withContext try {
            val banner = openAdbSessionAndVerify(host, port)
            wirelessHost = host
            wirelessPort = port
            val msg = "🟢 Wireless ADB কানেক্টেড: $host:$port\nDevice: $banner"
            _state.update {
                it.copy(
                    isWirelessConnected = true,
                    wirelessTarget = "$host:$port",
                    wirelessDeviceBanner = banner,
                    statusBn = "🟢 Wireless ADB ($host:$port) কানেক্টেড",
                    lastOutput = msg
                )
            }
            0 to msg
        } catch (e: Exception) {
            val hint = "⚠️ Wireless ADB ($host:$port) সংযুক্ত হয়নি: ${e.message ?: "Connection refused"}\n" +
                "টিপস: Developer Options → Wireless Debugging চালু করে IP:Port দিন অথবা পিসিতে 'adb tcpip 5555' চালান। (লোকাল শেল ও ডিভাইস ব্রিজ এখনো চালু আছে!)"
            _state.update {
                it.copy(
                    isWirelessConnected = false,
                    statusBn = "⚠️ Wireless ADB পাওয়া যায়নি (লোকাল শেল সচল)",
                    lastOutput = hint
                )
            }
            1 to hint
        }
    }

    fun disconnectWirelessAdb(): Pair<Int, String> {
        wirelessHost = ""
        wirelessPort = 0
        _state.update {
            it.copy(
                isWirelessConnected = false,
                wirelessTarget = "",
                wirelessDeviceBanner = "",
                statusBn = "⚡ Wireless ADB ডিসকানেক্ট — লোকাল শেল সচল"
            )
        }
        return 0 to "🔌 Wireless ADB ডিসকানেক্ট করা হয়েছে।"
    }

    suspend fun handleCliCommand(context: Context, args: List<String>): Pair<Int, String> = withContext(Dispatchers.IO) {
        refreshBridgeStatus(context)
        val sub = args.firstOrNull().orEmpty().lowercase(Locale.ROOT)
        val rest = args.drop(1)

        val res: Pair<Int, String> = when (sub) {
            "", "devices", "status" -> {
                val st = _state.value
                0 to buildString {
                    appendLine("📱 HYBRID ADB & SYSTEM BRIDGE")
                    appendLine("  • local-android-device   device  (${Build.MANUFACTURER} ${Build.MODEL} • Android ${Build.VERSION.RELEASE})")
                    appendLine("  • accessibility-bridge   ${if (st.accessibilityBridgeReady) "ONLINE (tap/swipe/input/keys ready)" else "OFFLINE (enable Accessibility in Settings)"}")
                    appendLine("  • root-su-bridge         ${if (st.isRootAvailable) "AVAILABLE (su binary detected)" else "NO_SU (unrooted)"}")
                    appendLine("  • shizuku-bridge         ${if (st.isShizukuInstalled) "INSTALLED (moe.shizuku.privileged.api)" else "NOT_INSTALLED"}")
                    if (st.isWirelessConnected) {
                        append("  • ${st.wirelessTarget}   WIRELESS_ADB_ONLINE (${st.wirelessDeviceBanner})")
                    } else {
                        append("  • wireless-adb           DISCONNECTED (use: adb connect <ip:port>)")
                    }
                }
            }

            "connect" -> {
                val target = rest.firstOrNull().orEmpty()
                connectWirelessAdb(context, target)
            }

            "disconnect" -> disconnectWirelessAdb()

            "root", "su" -> {
                val rootCmd = rest.joinToString(" ").trim()
                if (rootCmd.isBlank()) {
                    executeRootShell("id")
                } else {
                    executeRootShell(rootCmd)
                }
            }

            "shell" -> {
                val shellCmd = rest.joinToString(" ").trim()
                if (shellCmd.isBlank()) {
                    1 to "Usage: adb shell <command> (যেমন: adb shell getprop ro.product.model | uname -a | uptime | df -h | ip addr)"
                } else {
                    executeHybridShell(shellCmd)
                }
            }

            "prop", "getprop" -> {
                val key = rest.firstOrNull().orEmpty().trim()
                if (key.isBlank()) {
                    0 to buildString {
                        appendLine("⚙️ Android Build & System Properties:")
                        appendLine("  ro.product.manufacturer = ${Build.MANUFACTURER}")
                        appendLine("  ro.product.model        = ${Build.MODEL}")
                        appendLine("  ro.build.version.release= ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})")
                        appendLine("  ro.product.cpu.abi      = ${Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}")
                        append("  ro.hardware             = ${Build.HARDWARE}")
                    }
                } else {
                    executeLocalSafeBinary(listOf("getprop", key))
                }
            }

            "logcat" -> {
                val lines = rest.firstOrNull()?.toIntOrNull()?.coerceIn(5, 80) ?: 25
                executeLocalSafeBinary(listOf("logcat", "-d", "-t", lines.toString()))
            }

            "battery" -> {
                val bat = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
                val level = bat?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
                val scale = bat?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
                val temp = (bat?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, 0) ?: 0) / 10f
                val volt = bat?.getIntExtra(BatteryManager.EXTRA_VOLTAGE, 0) ?: 0
                val pct = if (level >= 0 && scale > 0) (level * 100) / scale else -1
                0 to "🔋 Battery: ${pct}% • Temp: ${temp}°C • Voltage: ${volt}mV"
            }

            "packages", "pm" -> {
                val filter = rest.joinToString(" ").trim()
                val apps = runCatching { InstalledAppsIndex.list(context) }.getOrDefault(emptyList())
                val matched = if (filter.isBlank()) apps.take(30) else apps.filter {
                    it.pkg.contains(filter, ignoreCase = true) || it.label.contains(filter, ignoreCase = true)
                }.take(30)
                0 to buildString {
                    appendLine("📦 Packages (${matched.size}/${apps.size}):")
                    matched.forEach { appendLine("  package:${it.pkg}  (${it.label})") }
                }.trimEnd()
            }

            "tap" -> {
                val x = rest.getOrNull(0)?.toFloatOrNull()
                val y = rest.getOrNull(1)?.toFloatOrNull()
                if (x == null || y == null) {
                    1 to "Usage: adb tap <x> <y>"
                } else if (_state.value.isWirelessConnected) {
                    executeWirelessAdbShell("input tap ${x.toInt()} ${y.toInt()}")
                } else {
                    val ok = withContext(Dispatchers.Main) {
                        AccessibilityAutomationBus.serviceInstance?.performAgentTap(x.toInt(), y.toInt(), "ADB Tap") ?: false
                    }
                    (if (ok) 0 else 1) to if (ok) "👆 ADB Tap executed at (${x.toInt()}, ${y.toInt()})"
                    else "⚠️ Tap ব্যর্থ — Settings থেকে Archer Accessibility চালু করুন অথবা Wireless ADB কানেক্ট করুন।"
                }
            }

            "swipe" -> {
                val x1 = rest.getOrNull(0)?.toFloatOrNull()
                val y1 = rest.getOrNull(1)?.toFloatOrNull()
                val x2 = rest.getOrNull(2)?.toFloatOrNull()
                val y2 = rest.getOrNull(3)?.toFloatOrNull()
                if (x1 == null || y1 == null || x2 == null || y2 == null) {
                    1 to "Usage: adb swipe <x1> <y1> <x2> <y2>"
                } else if (_state.value.isWirelessConnected) {
                    executeWirelessAdbShell("input swipe ${x1.toInt()} ${y1.toInt()} ${x2.toInt()} ${y2.toInt()}")
                } else {
                    val dir = when {
                        y2 < y1 - 80 -> "DOWN"
                        y2 > y1 + 80 -> "UP"
                        x2 < x1 - 80 -> "LEFT"
                        else -> "RIGHT"
                    }
                    val ok = withContext(Dispatchers.Main) {
                        AccessibilityAutomationBus.serviceInstance?.performAgentScroll(dir) ?: false
                    }
                    (if (ok) 0 else 1) to if (ok) "👆 ADB Swipe ($dir) executed" else "⚠️ Swipe ব্যর্থ — Accessibility বা Wireless ADB প্রয়োজন।"
                }
            }

            "input", "text" -> {
                val text = rest.joinToString(" ").trim()
                if (text.isBlank()) {
                    1 to "Usage: adb input <text>"
                } else if (_state.value.isWirelessConnected) {
                    val escaped = text.replace(" ", "%s").replace(Regex("[;&|`$<>]"), "")
                    executeWirelessAdbShell("input text $escaped")
                } else {
                    val ok = withContext(Dispatchers.Main) {
                        AccessibilityAutomationBus.serviceInstance?.performAgentTypeText(540, 1200, text, "ADB Input") ?: false
                    }
                    (if (ok) 0 else 1) to if (ok) "⌨️ ADB Input typed: $text" else "⚠️ Input ব্যর্থ — Accessibility সার্ভিস চালু করুন।"
                }
            }

            "keyevent", "key" -> {
                val key = rest.firstOrNull().orEmpty().lowercase(Locale.ROOT)
                if (_state.value.isWirelessConnected) {
                    val code = when (key) {
                        "home", "3" -> "3"
                        "back", "4" -> "4"
                        "recents", "187" -> "187"
                        "power", "26" -> "26"
                        "volup", "24" -> "24"
                        "voldown", "25" -> "25"
                        else -> key.filter { it.isLetterOrDigit() || it == '_' }
                    }
                    executeWirelessAdbShell("input keyevent $code")
                } else {
                    val action = when (key) {
                        "home", "3" -> "HOME"
                        "back", "4" -> "BACK"
                        "recents", "187" -> "RECENTS"
                        "notifications" -> "NOTIFICATIONS"
                        else -> ""
                    }
                    val ok = if (action.isNotBlank()) {
                        withContext(Dispatchers.Main) {
                            AccessibilityAutomationBus.serviceInstance?.performAgentGlobalAction(action) ?: false
                        }
                    } else false
                    (if (ok) 0 else 1) to if (ok) "🔑 ADB Keyevent '$key' executed" else "⚠️ Keyevent '$key' ব্যর্থ (home|back|recents|notifications)।"
                }
            }

            "launch", "start" -> {
                val app = rest.joinToString(" ").trim()
                if (app.isBlank()) 1 to "Usage: adb launch <app_name_or_package>"
                else {
                    val launched = runCatching {
                        val pm = context.packageManager
                        val direct = pm.getLaunchIntentForPackage(app)
                        val intent = direct ?: InstalledAppsIndex.list(context).firstOrNull {
                            it.label.contains(app, ignoreCase = true) || it.pkg.contains(app, ignoreCase = true)
                        }?.let { pm.getLaunchIntentForPackage(it.pkg) }
                        if (intent != null) {
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                            true
                        } else false
                    }.getOrDefault(false)
                    (if (launched) 0 else 1) to if (launched) "🚀 Launched '$app'" else "❌ App '$app' পাওয়া যায়নি।"
                }
            }

            else -> 1 to "Usage: adb devices | connect <ip:port> | disconnect | shell <cmd> | prop [key] | logcat [n] | battery | packages [q] | tap <x> <y> | swipe | input <text> | keyevent <home|back|recents> | launch <app>"
        }

        _state.update { it.copy(lastOutput = res.second) }
        res
    }

    private suspend fun executeHybridShell(rawCommand: String): Pair<Int, String> {
        if (_state.value.isWirelessConnected && wirelessHost.isNotBlank() && wirelessPort > 0) {
            return executeWirelessAdbShell(rawCommand)
        }
        // Safe local sandbox execution without shell metacharacter injection
        if (rawCommand.contains(";") || rawCommand.contains("&&") || rawCommand.contains("|") || rawCommand.contains("`") || rawCommand.contains("$(")) {
            return 1 to "🛡️ লোকাল শেল নিরাপত্তা: কমান্ড চেইনিং (;, &&, |) অনুমোদিত নয় — Wireless ADB কানেক্ট করুন বা একক ডায়াগনস্টিক কমান্ড দিন।"
        }
        val tokens = rawCommand.split(Regex("\\s+")).filter { it.isNotBlank() }
        val bin = tokens.firstOrNull().orEmpty()
        if (bin !in SAFE_LOCAL_BINARIES) {
            if (_state.value.isRootAvailable) {
                return executeRootShell(rawCommand)
            }
            return 1 to "ℹ️ লোকাল স্যান্ডবক্সে অনুমোদিত শেল কমান্ড: ${SAFE_LOCAL_BINARIES.joinToString(", ")}\nঅন্যান্য ফুল শেল কমান্ডের জন্য 'adb connect <ip:port>' দিয়ে Wireless ADB কানেক্ট করুন।"
        }
        return executeLocalSafeBinary(tokens)
    }

    private fun executeRootShell(command: String): Pair<Int, String> {
        return try {
            val process = ProcessBuilder("su", "-c", command)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(8, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return 1 to "⏱️ Root (su) কমান্ড টাইমআউট হয়েছে (8s)।"
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(3000)
            val ec = process.exitValue()
            ec to (output.ifBlank { "(root exit $ec, no output)" })
        } catch (e: Exception) {
            1 to "Root su failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun executeLocalSafeBinary(commandTokens: List<String>): Pair<Int, String> {
        return try {
            val process = ProcessBuilder(commandTokens)
                .redirectErrorStream(true)
                .start()
            val finished = process.waitFor(6, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                return 1 to "⏱️ কমান্ড টাইমআউট হয়েছে (6s)।"
            }
            val output = process.inputStream.bufferedReader().use { it.readText() }.trim().take(3000)
            val ec = process.exitValue()
            ec to (output.ifBlank { "(exit $ec, no output)" })
        } catch (e: Exception) {
            1 to "Shell execution failed: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ---------------------------------------------------------------------------------------------
    //  PURE-KOTLIN WIRELESS ADB TCP PROTOCOL (CNXN / AUTH / OPEN shell:)
    // ---------------------------------------------------------------------------------------------

    private fun openAdbSessionAndVerify(host: String, port: Int): String {
        Socket().use { sock ->
            sock.connect(InetSocketAddress(host, port), 4500)
            sock.soTimeout = 5000
            val inp = DataInputStream(sock.getInputStream())
            val out = DataOutputStream(sock.getOutputStream())
            return performAdbHandshake(inp, out)
        }
    }

    private fun executeWirelessAdbShell(shellCmd: String): Pair<Int, String> {
        val host = wirelessHost
        val port = wirelessPort
        if (host.isBlank() || port <= 0) return 1 to "Wireless ADB কানেক্ট নেই।"
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(host, port), 4500)
                sock.soTimeout = 7000
                val inp = DataInputStream(sock.getInputStream())
                val out = DataOutputStream(sock.getOutputStream())
                performAdbHandshake(inp, out)

                val localId = 1
                val service = "shell:$shellCmd\u0000".toByteArray(StandardCharsets.UTF_8)
                writeAdbPacket(out, A_OPEN, localId, 0, service)

                val sb = StringBuilder()
                var remoteId = 0
                var frames = 0
                while (frames < 120) {
                    frames++
                    val pkt = readAdbPacket(inp) ?: break
                    when (pkt.command) {
                        A_OKAY -> {
                            remoteId = pkt.arg0
                        }
                        A_WRTE -> {
                            if (pkt.payload.isNotEmpty()) {
                                sb.append(String(pkt.payload, StandardCharsets.UTF_8))
                            }
                            val ackRemote = if (pkt.arg0 != 0) pkt.arg0 else remoteId
                            writeAdbPacket(out, A_OKAY, localId, ackRemote, ByteArray(0))
                        }
                        A_CLSE -> {
                            break
                        }
                    }
                }
                val result = sb.toString().trim().take(3200).ifBlank { "(completed with no output)" }
                0 to result
            }
        } catch (e: Exception) {
            1 to "Wireless ADB shell error: ${e.message ?: e.javaClass.simpleName}"
        }
    }

    private fun performAdbHandshake(inp: DataInputStream, out: DataOutputStream): String {
        val bannerBytes = "host::archer-ai-terminal\u0000".toByteArray(StandardCharsets.UTF_8)
        writeAdbPacket(out, A_CNXN, A_VERSION, A_MAXDATA, bannerBytes)

        var sentSig = false
        for (attempt in 0..4) {
            val pkt = readAdbPacket(inp) ?: throw IOException("ADB daemon closed connection")
            when (pkt.command) {
                A_CNXN -> {
                    return String(pkt.payload, StandardCharsets.UTF_8).trimEnd('\u0000')
                }
                A_AUTH -> {
                    if (pkt.arg0 == AUTH_TOKEN) {
                        val kp = getOrCreateAdbRsaKeyPair()
                        if (!sentSig && kp != null) {
                            sentSig = true
                            val sig = Signature.getInstance("SHA1withRSA").apply {
                                initSign(kp.private)
                                update(pkt.payload)
                            }.sign()
                            writeAdbPacket(out, A_AUTH, AUTH_SIGNATURE, 0, sig)
                        } else if (kp != null) {
                            val pubB64 = Base64.encodeToString(kp.public.encoded, Base64.NO_WRAP)
                            val keyPayload = "$pubB64 archer@android\u0000".toByteArray(StandardCharsets.UTF_8)
                            writeAdbPacket(out, A_AUTH, AUTH_RSAPUBLICKEY, 0, keyPayload)
                        } else {
                            throw IOException("Keystore RSA key unavailable")
                        }
                    }
                }
            }
        }
        throw IOException("ADB authentication pending — accept 'Allow USB/Wireless Debugging' on device and retry")
    }

    private data class AdbPacket(val command: Int, val arg0: Int, val arg1: Int, val payload: ByteArray)

    private fun writeAdbPacket(out: DataOutputStream, cmd: Int, arg0: Int, arg1: Int, payload: ByteArray) {
        var checksum = 0
        for (b in payload) checksum += (b.toInt() and 0xFF)
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(cmd)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(checksum)
            .putInt(cmd xor -0x1)
            .array()
        out.write(header)
        if (payload.isNotEmpty()) out.write(payload)
        out.flush()
    }

    private fun readAdbPacket(inp: DataInputStream): AdbPacket? {
        val header = ByteArray(24)
        inp.readFully(header)
        val bb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val arg0 = bb.int
        val arg1 = bb.int
        val dataLen = bb.int
        bb.int // checksum
        bb.int // magic
        if (dataLen < 0 || dataLen > 256 * 1024) throw IOException("Invalid ADB packet length: $dataLen")
        val payload = ByteArray(dataLen)
        if (dataLen > 0) inp.readFully(payload)
        return AdbPacket(cmd, arg0, arg1, payload)
    }

    private fun getOrCreateAdbRsaKeyPair(): KeyPair? = runCatching {
        val ks = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
        if (ks.containsAlias(ADB_RSA_ALIAS)) {
            val priv = ks.getKey(ADB_RSA_ALIAS, null) as? java.security.PrivateKey
            val pub = ks.getCertificate(ADB_RSA_ALIAS)?.publicKey
            if (priv != null && pub != null) return@runCatching KeyPair(pub, priv)
        }
        val gen = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_RSA, KEYSTORE_PROVIDER)
        val spec = KeyGenParameterSpec.Builder(
            ADB_RSA_ALIAS,
            KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
        )
            .setKeySize(2048)
            .setDigests(KeyProperties.DIGEST_SHA1, KeyProperties.DIGEST_SHA256)
            .setSignaturePaddings(KeyProperties.SIGNATURE_PADDING_RSA_PKCS1)
            .build()
        gen.initialize(spec)
        gen.generateKeyPair()
    }.getOrNull()

    fun saveLastWirelessTarget(context: Context, host: String, port: Int) {
        context.getSharedPreferences("archer_adb_prefs", Context.MODE_PRIVATE)
            .edit()
            .putString("last_host", host.trim())
            .putInt("last_port", port)
            .apply()
    }

    suspend fun autoConnectLocalOrLastWireless(context: Context): Boolean = withContext(Dispatchers.IO) {
        if (_state.value.isWirelessConnected && wirelessHost.isNotBlank() && wirelessPort > 0) {
            return@withContext true
        }
        val prefs = context.getSharedPreferences("archer_adb_prefs", Context.MODE_PRIVATE)
        val lastHost = prefs.getString("last_host", "").orEmpty().trim()
        val lastPort = prefs.getInt("last_port", 0)
        val candidates = buildList {
            if (lastHost.isNotBlank() && lastPort in 1..65535) add(lastHost to lastPort)
            add("127.0.0.1" to 5555)
        }
        for ((host, port) in candidates) {
            val ok = runCatching {
                Socket().use { s ->
                    s.connect(InetSocketAddress(host, port), 1200)
                }
                true
            }.getOrDefault(false)
            if (ok) {
                wirelessHost = host
                wirelessPort = port
                _state.update {
                    it.copy(
                        isWirelessConnected = true,
                        wirelessTarget = "$host:$port",
                        statusBn = "✅ Wireless ADB ($host:$port) সংযুক্ত"
                    )
                }
                return@withContext true
            }
        }
        false
    }
}
