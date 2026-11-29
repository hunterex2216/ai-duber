package com.example.service

import android.content.Context
import android.content.Intent
import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.OutputStream
import java.math.BigInteger
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.charset.StandardCharsets
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.interfaces.RSAPrivateKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger
import javax.crypto.Cipher

enum class AdbConnectionStatus {
    DISCONNECTED,
    CONNECTING,
    AWAITING_AUTHORIZATION,
    CONNECTED,
    ERROR
}

data class AdbBridgeState(
    val status: AdbConnectionStatus = AdbConnectionStatus.DISCONNECTED,
    val host: String = "127.0.0.1",
    val port: Int = 5555,
    val deviceBanner: String = "",
    val keyFingerprint: String = "",
    val statusMessage: String = "ADB Disconnected • Accessibility Ready",
    val logs: List<String> = emptyList()
)

/**
 * Pure-Kotlin Wireless ADB over TCP/IP client + Dual Accessibility Fallback Bridge.
 *
 * Implements the standard Android ADB socket protocol (`CNXN`, `AUTH`, `OPEN`, `WRTE`, `OKAY`, `CLSE`)
 * using standard `java.net.Socket` and persistent RSA-2048 ADB keys — zero external binaries or DCL.
 * Strictly restricts TCP targets to loopback (`127.0.0.1`/`localhost`) and private LAN IPv4 subnets.
 */
object AntigravityAdbBridge {

    private const val PREFS_NAME = "archer_antigravity_adb_prefs"
    private const val KEY_LAST_HOST = "adb_last_host"
    private const val KEY_LAST_PORT = "adb_last_port"

    // ADB Protocol Constants (little-endian 4-byte command tags)
    private const val A_CNXN = 0x4e584e43 // "CNXN"
    private const val A_AUTH = 0x48545541 // "AUTH"
    private const val A_OPEN = 0x4e45504f // "OPEN"
    private const val A_OKAY = 0x59414b4f // "OKAY"
    private const val A_CLSE = 0x45534c43 // "CLSE"
    private const val A_WRTE = 0x45545257 // "WRTE"

    private const val A_VERSION = 0x01000000
    private const val MAX_ADB_PAYLOAD = 256 * 1024
    private const val AUTH_TOKEN = 1
    private const val AUTH_SIGNATURE = 2
    private const val AUTH_RSAPUBLICKEY = 3

    private const val RSA_KEY_BITS = 2048
    private const val ANDROID_PUBKEY_MODULUS_SIZE_WORDS = 64 // 2048 / 32
    private const val MAX_LOG_LINES = 80

    private val ioMutex = Mutex()
    private val localStreamIdSeq = AtomicInteger(1)

    @Volatile
    private var socket: Socket? = null

    @Volatile
    private var input: DataInputStream? = null

    @Volatile
    private var output: OutputStream? = null

    private val _state = MutableStateFlow(AdbBridgeState())
    val state: StateFlow<AdbBridgeState> = _state.asStateFlow()

    fun initialize(context: Context) {
        val appCtx = context.applicationContext
        val prefs = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val savedHost = prefs.getString(KEY_LAST_HOST, "127.0.0.1").orEmpty().ifBlank { "127.0.0.1" }
        val savedPort = prefs.getInt(KEY_LAST_PORT, 5555).coerceIn(1, 65535)
        val keyPair = runCatching { getOrCreateRsaKeyPair(appCtx) }.getOrNull()
        val fp = keyPair?.let { computeKeyFingerprint(it.public as RSAPublicKey) }.orEmpty()
        _state.update {
            it.copy(
                host = savedHost,
                port = savedPort,
                keyFingerprint = fp
            )
        }
    }

    fun isConnected(): Boolean = _state.value.status == AdbConnectionStatus.CONNECTED && socket?.isConnected == true && socket?.isClosed == false

    /**
     * Validates that the Wireless ADB target is strictly loopback or a private RFC1918 LAN IPv4 address.
     */
    fun isAllowedAdbTarget(host: String, port: Int): Pair<Boolean, String> {
        val cleanHost = host.trim()
        if (cleanHost.isBlank()) return false to "Host cannot be empty."
        if (port !in 1..65535) return false to "Port must be between 1 and 65535."

        if (cleanHost.equals("localhost", ignoreCase = true) || cleanHost == "127.0.0.1") {
            return true to "loopback"
        }

        val addr = runCatching { InetAddress.getByName(cleanHost) }.getOrNull()
            ?: return false to "Invalid host address: $cleanHost"

        if (addr.isLoopbackAddress) return true to "loopback"
        if (addr is Inet4Address && addr.isSiteLocalAddress) {
            return true to "lan"
        }
        return false to "Blocked non-local ADB host '$cleanHost'. Only 127.0.0.1, localhost, or private LAN IPs are allowed."
    }

    suspend fun connect(
        context: Context,
        host: String,
        port: Int
    ): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val appCtx = context.applicationContext
        val cleanHost = host.trim()
        val (allowed, reason) = isAllowedAdbTarget(cleanHost, port)
        if (!allowed) {
            appendLog("[ERR] $reason")
            _state.update { it.copy(status = AdbConnectionStatus.ERROR, statusMessage = reason) }
            return@withContext false to reason
        }

        appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LAST_HOST, cleanHost)
            .putInt(KEY_LAST_PORT, port)
            .apply()

        ioMutex.withLock {
            closeSocketLocked()
            val keyPair = getOrCreateRsaKeyPair(appCtx)
            val pubKey = keyPair.public as RSAPublicKey
            val privKey = keyPair.private as RSAPrivateKey
            val fingerprint = computeKeyFingerprint(pubKey)

            _state.update {
                it.copy(
                    status = AdbConnectionStatus.CONNECTING,
                    host = cleanHost,
                    port = port,
                    keyFingerprint = fingerprint,
                    statusMessage = "Connecting Wireless ADB ($cleanHost:$port)..."
                )
            }
            appendLog("[ADB] Connecting to $cleanHost:$port (RSA $fingerprint)...")

            try {
                val sock = Socket()
                sock.connect(InetSocketAddress(cleanHost, port), 5000)
                sock.soTimeout = 15_000
                val din = DataInputStream(BufferedInputStream(sock.getInputStream()))
                val dout = sock.getOutputStream()

                socket = sock
                input = din
                output = dout

                // Send CNXN handshake
                writePacketLocked(
                    dout,
                    A_CNXN,
                    A_VERSION,
                    MAX_ADB_PAYLOAD,
                    "host::archer-antigravity\u0000".toByteArray(StandardCharsets.UTF_8)
                )

                var triedSignature = false
                var sentPublicKey = false
                var connectedBanner: String? = null

                for (attempt in 0 until 6) {
                    val pkt = readPacketLocked(din)
                    when (pkt.command) {
                        A_CNXN -> {
                            connectedBanner = String(pkt.payload, StandardCharsets.UTF_8)
                                .trimEnd('\u0000')
                                .trim()
                            break
                        }
                        A_AUTH -> {
                            if (pkt.arg0 != AUTH_TOKEN) {
                                throw IllegalStateException("Unexpected ADB AUTH arg0=${pkt.arg0}")
                            }
                            if (!triedSignature) {
                                triedSignature = true
                                val sig = signAdbToken(privKey, pkt.payload)
                                writePacketLocked(dout, A_AUTH, AUTH_SIGNATURE, 0, sig)
                            } else if (!sentPublicKey) {
                                sentPublicKey = true
                                _state.update {
                                    it.copy(
                                        status = AdbConnectionStatus.AWAITING_AUTHORIZATION,
                                        statusMessage = "Tap 'Allow' on Android's USB/Wireless Debugging prompt..."
                                    )
                                }
                                appendLog("[ADB] Public key sent — tap 'Allow' on device prompt if shown.")
                                val adbPubBytes = encodeAndroidAdbPublicKey(pubKey, "archer@antigravity")
                                writePacketLocked(dout, A_AUTH, AUTH_RSAPUBLICKEY, 0, adbPubBytes)
                                // Give user extra time to tap Allow
                                sock.soTimeout = 35_000
                            } else {
                                throw IllegalStateException("ADB authorization rejected by target device.")
                            }
                        }
                        else -> {
                            throw IllegalStateException("Unexpected ADB command: 0x${pkt.command.toString(16)}")
                        }
                    }
                }

                val banner = connectedBanner ?: throw IllegalStateException("ADB handshake timed out without CNXN.")
                sock.soTimeout = 15_000
                _state.update {
                    it.copy(
                        status = AdbConnectionStatus.CONNECTED,
                        deviceBanner = banner,
                        statusMessage = "ADB Connected ($cleanHost:$port) • $banner"
                    )
                }
                appendLog("[ADB] ✓ Connected: $banner")
                true to "Wireless ADB connected ($cleanHost:$port): $banner"
            } catch (e: Exception) {
                closeSocketLocked()
                val errMsg = "ADB connect failed ($cleanHost:$port): ${e.message ?: e.javaClass.simpleName}"
                appendLog("[ERR] $errMsg")
                _state.update {
                    it.copy(
                        status = AdbConnectionStatus.ERROR,
                        deviceBanner = "",
                        statusMessage = errMsg
                    )
                }
                false to errMsg
            }
        }
    }

    suspend fun disconnect(): Unit = withContext(Dispatchers.IO) {
        ioMutex.withLock {
            closeSocketLocked()
        }
        appendLog("[ADB] Disconnected cleanly.")
        _state.update {
            it.copy(
                status = AdbConnectionStatus.DISCONNECTED,
                deviceBanner = "",
                statusMessage = "ADB Disconnected • Accessibility Ready"
            )
        }
    }

    /**
     * Runs a shell command over the active Wireless ADB TCP connection (`shell:<command>`).
     */
    suspend fun execShell(command: String, timeoutMs: Long = 12_000L): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val cleanCmd = command.trim()
        if (cleanCmd.isBlank()) return@withContext false to "Command cannot be empty."
        if (!isConnected()) {
            return@withContext false to "Wireless ADB is not connected. Connect in Shell -> ADB panel first."
        }

        ioMutex.withLock {
            val sock = socket
            val din = input
            val dout = output
            if (sock == null || sock.isClosed || din == null || dout == null) {
                return@withContext false to "Wireless ADB socket is closed."
            }

            val localId = localStreamIdSeq.getAndIncrement()
            val prevTimeout = sock.soTimeout
            try {
                sock.soTimeout = timeoutMs.coerceIn(2000L, 25_000L).toInt()
                val dest = "shell:$cleanCmd\u0000".toByteArray(StandardCharsets.UTF_8)
                writePacketLocked(dout, A_OPEN, localId, 0, dest)

                var remoteId = 0
                val outBuf = ByteArrayOutputStream()
                val deadline = System.currentTimeMillis() + timeoutMs.coerceIn(2000L, 25_000L)

                while (System.currentTimeMillis() < deadline) {
                    val pkt = readPacketLocked(din)
                    when (pkt.command) {
                        A_OKAY -> {
                            if (pkt.arg1 == localId && remoteId == 0) {
                                remoteId = pkt.arg0
                            }
                        }
                        A_WRTE -> {
                            if (pkt.arg1 == localId) {
                                if (remoteId == 0) remoteId = pkt.arg0
                                if (outBuf.size() < 64_000) {
                                    outBuf.write(pkt.payload)
                                }
                                writePacketLocked(dout, A_OKAY, localId, remoteId, ByteArray(0))
                            }
                        }
                        A_CLSE -> {
                            if (pkt.arg1 == localId || pkt.arg0 == remoteId) {
                                if (remoteId != 0) {
                                    runCatching { writePacketLocked(dout, A_CLSE, localId, remoteId, ByteArray(0)) }
                                }
                                break
                            }
                        }
                    }
                }

                val text = outBuf.toString(StandardCharsets.UTF_8.name()).trim()
                appendLog("[ADB$] $cleanCmd -> ${text.replace('\n', ' ').take(140).ifBlank { "(ok)" }}")
                true to text.ifBlank { "(ok, empty output)" }
            } catch (e: Exception) {
                val msg = "ADB shell error: ${e.message ?: e.javaClass.simpleName}"
                appendLog("[ERR] $msg")
                if (e is java.io.EOFException || e is java.net.SocketException) {
                    closeSocketLocked()
                    _state.update {
                        it.copy(
                            status = AdbConnectionStatus.DISCONNECTED,
                            deviceBanner = "",
                            statusMessage = "ADB connection lost — tap Connect to reconnect"
                        )
                    }
                }
                false to msg
            } finally {
                runCatching { sock.soTimeout = prevTimeout }
            }
        }
    }

    /**
     * Executes an Android UI/device action via Wireless ADB if connected, or falls back cleanly
     * to `CubeAccessibilityService` / `PackageManager` when ADB is disconnected.
     */
    suspend fun performUnifiedDeviceAction(
        context: Context,
        action: String,
        x: Int = -1,
        y: Int = -1,
        endX: Int = -1,
        endY: Int = -1,
        text: String = "",
        packageName: String = ""
    ): Triple<Boolean, String, String> {
        val act = action.trim().lowercase(Locale.ROOT)
        // Prefer Wireless ADB when actively connected
        if (isConnected()) {
            val adbCmd = when (act) {
                "tap" -> if (x >= 0 && y >= 0) "input tap $x $y" else null
                "swipe" -> if (x >= 0 && y >= 0 && endX >= 0 && endY >= 0) "input swipe $x $y $endX $endY 300" else null
                "back" -> "input keyevent 4"
                "home" -> "input keyevent 3"
                "recents" -> "input keyevent 187"
                "text" -> {
                    val sanitized = text.trim()
                        .replace(" ", "%s")
                        .replace(Regex("[^a-zA-Z0-9._:@/%+-]"), "")
                    if (sanitized.isNotBlank()) "input text $sanitized" else null
                }
                "launch_app" -> {
                    val pkg = packageName.trim()
                    if (pkg.isNotBlank() && Regex("^[a-zA-Z0-9._-]+$").matches(pkg)) {
                        "monkey -p $pkg -c android.intent.category.LAUNCHER 1"
                    } else null
                }
                "ui_dump" -> "uiautomator dump /data/local/tmp/archer_ui.xml && head -c 4000 /data/local/tmp/archer_ui.xml"
                else -> null
            }
            if (adbCmd != null) {
                val (ok, output) = execShell(adbCmd, 12_000L)
                if (ok) return Triple(true, "wireless_adb", output)
            }
        }

        // Seamless Accessibility Service + PackageManager fallback
        return when (act) {
            "tap" -> {
                if (x < 0 || y < 0) return Triple(false, "accessibility", "Valid non-negative x and y required")
                val svc = AccessibilityAutomationBus.serviceInstance
                    ?: return Triple(false, "accessibility", "Neither Wireless ADB nor CubeAccessibilityService is active")
                val ok = withContext(Dispatchers.Main) { svc.performAgentTap(x, y, "Unified Tap") }
                Triple(ok, "accessibility", if (ok) "Tapped ($x,$y)" else "Tap failed")
            }
            "swipe" -> {
                if (x < 0 || y < 0 || endX < 0 || endY < 0) return Triple(false, "accessibility", "Valid swipe coordinates required")
                val svc = AccessibilityAutomationBus.serviceInstance
                    ?: return Triple(false, "accessibility", "Neither Wireless ADB nor CubeAccessibilityService is active")
                val ok = withContext(Dispatchers.Main) { svc.performAgentSwipe(x, y, endX, endY) }
                Triple(ok, "accessibility", if (ok) "Swiped ($x,$y)->($endX,$endY)" else "Swipe failed")
            }
            "back", "home", "recents" -> {
                val svc = AccessibilityAutomationBus.serviceInstance
                    ?: return Triple(false, "accessibility", "Neither Wireless ADB nor CubeAccessibilityService is active")
                val ok = withContext(Dispatchers.Main) { svc.performAgentGlobalAction(act.uppercase(Locale.ROOT)) }
                Triple(ok, "accessibility", if (ok) "Performed $act" else "Global action $act failed")
            }
            "launch_app" -> {
                val pkg = packageName.trim()
                if (pkg.isBlank() || !Regex("^[a-zA-Z0-9._-]+$").matches(pkg)) {
                    return Triple(false, "intent", "Invalid package_name")
                }
                val launchIntent = context.packageManager.getLaunchIntentForPackage(pkg)
                    ?: return Triple(false, "intent", "App not installed or not launchable: $pkg")
                launchIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                val ok = runCatching { context.startActivity(launchIntent); true }.getOrDefault(false)
                Triple(ok, "intent", if (ok) "Launched $pkg" else "Failed to launch $pkg")
            }
            "ui_dump" -> {
                val ui = FastVisionRouter.captureScreen(
                    modeRaw = "fast_ui_tree",
                    includeVisualContextDescription = true
                )
                Triple(ui.uiTreeAvailable, "accessibility", ui.toJson(includeBase64Field = false).toString().take(3500))
            }
            else -> Triple(false, "none", "Unsupported action '$act'")
        }
    }

    // ---------------------------------------------------------------------------------------------
    // ADB WIRE PROTOCOL + ANDROID RSA-2048 KEY FORMAT
    // ---------------------------------------------------------------------------------------------

    private data class AdbPacket(
        val command: Int,
        val arg0: Int,
        val arg1: Int,
        val payload: ByteArray
    )

    private fun writePacketLocked(
        dout: OutputStream,
        command: Int,
        arg0: Int,
        arg1: Int,
        payload: ByteArray
    ) {
        var crc = 0
        for (b in payload) {
            crc += (b.toInt() and 0xFF)
        }
        val header = ByteBuffer.allocate(24).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(command)
            .putInt(arg0)
            .putInt(arg1)
            .putInt(payload.size)
            .putInt(crc)
            .putInt(command xor -1)
            .array()
        dout.write(header)
        if (payload.isNotEmpty()) {
            dout.write(payload)
        }
        dout.flush()
    }

    private fun readPacketLocked(din: DataInputStream): AdbPacket {
        val headerBytes = ByteArray(24)
        din.readFully(headerBytes)
        val bb = ByteBuffer.wrap(headerBytes).order(ByteOrder.LITTLE_ENDIAN)
        val cmd = bb.int
        val arg0 = bb.int
        val arg1 = bb.int
        val len = bb.int
        bb.int // crc
        val magic = bb.int
        if (magic != (cmd xor -1)) {
            throw IllegalStateException("Corrupt ADB packet header magic")
        }
        if (len < 0 || len > MAX_ADB_PAYLOAD * 2) {
            throw IllegalStateException("Invalid ADB payload length: $len")
        }
        val payload = ByteArray(len)
        if (len > 0) {
            din.readFully(payload)
        }
        return AdbPacket(cmd, arg0, arg1, payload)
    }

    private fun closeSocketLocked() {
        runCatching { input?.close() }
        runCatching { output?.close() }
        runCatching { socket?.close() }
        input = null
        output = null
        socket = null
    }

    private fun getOrCreateRsaKeyPair(context: Context): KeyPair {
        val dir = File(context.filesDir, "adb_keys").apply { mkdirs() }
        val privFile = File(dir, "adbkey.pkcs8")
        val pubFile = File(dir, "adbkey.x509")
        if (privFile.exists() && pubFile.exists()) {
            val loaded = runCatching {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                KeyPair(pub, priv)
            }.getOrNull()
            if (loaded != null) return loaded
        }
        val kpg = KeyPairGenerator.getInstance("RSA")
        kpg.initialize(RSA_KEY_BITS)
        val kp = kpg.generateKeyPair()
        privFile.writeBytes(kp.private.encoded)
        privFile.setReadable(false, false)
        privFile.setReadable(true, true)
        privFile.setWritable(false, false)
        privFile.setWritable(true, true)
        pubFile.writeBytes(kp.public.encoded)
        return kp
    }

    /**
     * Signs Android's 20-byte ADB AUTH token using PKCS#1 v1.5 padding over the raw SHA-1 digest
     * (matching adbd's `RSA_verify(NID_sha1, token, 20, sig, ...)`).
     */
    private fun signAdbToken(privateKey: RSAPrivateKey, token: ByteArray): ByteArray {
        // DER DigestInfo prefix for SHA-1 (15 bytes) + 20-byte token
        val sha1Prefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
        val payload = ByteArray(sha1Prefix.size + token.size)
        System.arraycopy(sha1Prefix, 0, payload, 0, sha1Prefix.size)
        System.arraycopy(token, 0, payload, sha1Prefix.size, token.size)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, privateKey)
        return cipher.doFinal(payload)
    }

    /**
     * Encodes an RSA-2048 public key into Android's `RSAPublicKey` binary struct + Base64 + label
     * expected by `adbd` during `A_AUTH(AUTH_RSAPUBLICKEY)`.
     */
    private fun encodeAndroidAdbPublicKey(publicKey: RSAPublicKey, label: String): ByteArray {
        val r32 = BigInteger.ZERO.setBit(32)
        val n = publicKey.modulus
        val r = BigInteger.ZERO.setBit(RSA_KEY_BITS)
        val rr = r.modPow(BigInteger.valueOf(2), n)
        val n0inv = n.remainder(r32).modInverse(r32).negate()

        val nWords = IntArray(ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
        val rrWords = IntArray(ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
        var tmpN = n
        var tmpRR = rr
        for (i in 0 until ANDROID_PUBKEY_MODULUS_SIZE_WORDS) {
            nWords[i] = tmpN.remainder(r32).toInt()
            tmpN = tmpN.shiftRight(32)
            rrWords[i] = tmpRR.remainder(r32).toInt()
            tmpRR = tmpRR.shiftRight(32)
        }

        // Struct size: 4 (len) + 4 (n0inv) + 256 (n) + 256 (rr) + 4 (exponent) = 524 bytes
        val struct = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        struct.putInt(ANDROID_PUBKEY_MODULUS_SIZE_WORDS)
        struct.putInt(n0inv.toInt())
        nWords.forEach { struct.putInt(it) }
        rrWords.forEach { struct.putInt(it) }
        struct.putInt(publicKey.publicExponent.toInt())

        val b64 = Base64.encodeToString(struct.array(), Base64.NO_WRAP)
        return "$b64 $label\u0000".toByteArray(StandardCharsets.UTF_8)
    }

    private fun computeKeyFingerprint(publicKey: RSAPublicKey): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey.encoded)
        return digest.take(6).joinToString(":") { "%02X".format(it) }
    }

    private fun appendLog(line: String) {
        val ts = SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())
        _state.update { current ->
            current.copy(logs = (current.logs + "[$ts] $line").takeLast(MAX_LOG_LINES))
        }
    }
}
