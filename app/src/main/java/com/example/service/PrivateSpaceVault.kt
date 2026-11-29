package com.example.service

import android.content.Context
import android.util.Base64
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.charset.StandardCharsets
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

enum class VaultCategory(val label: String) {
    API_KEY("API Key"),
    PASSWORD("Password"),
    TWO_FA("2FA / Recovery"),
    NOTE("Private Note")
}

data class VaultSecretEntry(
    val id: String,
    val title: String,
    val category: VaultCategory,
    val value: String,
    val notes: String,
    val updatedAtMs: Long
)

/**
 * Real AES-256-GCM Encrypted Private Space Vault (PBKDF2-HMAC-SHA256 120k iterations + random salt + random IV).
 *
 * Isolation guarantee:
 * Stored strictly at `context.filesDir/private_space_vault.enc` — completely OUTSIDE
 * `filesDir/linux_root/workspace`, so neither AI agents, terminal commands, nor MCP tools can ever read it.
 */
object PrivateSpaceVault {

    private const val VAULT_FILE_NAME = "private_space_vault.enc"
    private const val PBKDF2_ITERATIONS = 120_000
    private const val KEY_LENGTH_BITS = 256
    private const val SALT_BYTES = 16
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    private val secureRandom = SecureRandom()

    @Volatile
    private var activeKey: SecretKeySpec? = null

    @Volatile
    private var activeSalt: ByteArray? = null

    private val _isInitialized = MutableStateFlow(false)
    val isInitialized: StateFlow<Boolean> = _isInitialized.asStateFlow()

    private val _isUnlocked = MutableStateFlow(false)
    val isUnlocked: StateFlow<Boolean> = _isUnlocked.asStateFlow()

    private val _entries = MutableStateFlow<List<VaultSecretEntry>>(emptyList())
    val entries: StateFlow<List<VaultSecretEntry>> = _entries.asStateFlow()

    private fun vaultFile(context: Context): File = File(context.applicationContext.filesDir, VAULT_FILE_NAME)

    fun refreshState(context: Context) {
        _isInitialized.value = vaultFile(context).isFile
    }

    /**
     * Initializes a brand-new encrypted vault locked by [masterPin] (minimum 4 chars).
     */
    fun setupVault(context: Context, masterPin: String): Pair<Boolean, String> {
        val pin = masterPin.trim()
        if (pin.length < 4) return false to "Master PIN/Passphrase must be at least 4 characters."
        val salt = ByteArray(SALT_BYTES).also { secureRandom.nextBytes(it) }
        val key = deriveAesKey(pin, salt)
        activeSalt = salt
        activeKey = key
        val initialEntries = emptyList<VaultSecretEntry>()
        val saved = persistEncrypted(context, initialEntries, key, salt)
        if (!saved) {
            lock()
            return false to "Failed to write encrypted vault."
        }
        _isInitialized.value = true
        _isUnlocked.value = true
        _entries.value = initialEntries
        return true to "Private Space encrypted vault created."
    }

    /**
     * Unlocks the existing vault using [masterPin]. Verifies authenticity via AES-GCM tag.
     */
    fun unlock(context: Context, masterPin: String): Pair<Boolean, String> {
        val file = vaultFile(context)
        if (!file.isFile) {
            _isInitialized.value = false
            return false to "Vault not initialized yet."
        }
        val pin = masterPin.trim()
        if (pin.isBlank()) return false to "Enter your Master PIN."

        return runCatching {
            val envelope = JSONObject(file.readText(StandardCharsets.UTF_8))
            val salt = Base64.decode(envelope.getString("salt"), Base64.NO_WRAP)
            val iv = Base64.decode(envelope.getString("iv"), Base64.NO_WRAP)
            val ciphertext = Base64.decode(envelope.getString("ciphertext"), Base64.NO_WRAP)
            val key = deriveAesKey(pin, salt)

            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
            val plaintextBytes = cipher.doFinal(ciphertext)
            val payload = JSONObject(String(plaintextBytes, StandardCharsets.UTF_8))
            val parsed = parseEntries(payload.optJSONArray("entries"))

            activeSalt = salt
            activeKey = key
            _entries.value = parsed
            _isInitialized.value = true
            _isUnlocked.value = true
            true to "Vault unlocked (${parsed.size} secrets)."
        }.getOrElse {
            lock()
            false to "Invalid Master PIN or corrupted vault."
        }
    }

    /**
     * Immediately wipes decrypted secrets and key references from memory.
     */
    fun lock() {
        activeKey = null
        activeSalt = null
        _entries.value = emptyList()
        _isUnlocked.value = false
    }

    fun addEntry(
        context: Context,
        title: String,
        category: VaultCategory,
        secretValue: String,
        notes: String = ""
    ): Boolean {
        val key = activeKey ?: return false
        val salt = activeSalt ?: return false
        val cleanTitle = title.trim()
        val cleanValue = secretValue.trim()
        if (cleanTitle.isBlank() || cleanValue.isBlank()) return false

        val newEntry = VaultSecretEntry(
            id = "sec_${System.currentTimeMillis()}_${secureRandom.nextInt(9999)}",
            title = cleanTitle,
            category = category,
            value = cleanValue,
            notes = notes.trim(),
            updatedAtMs = System.currentTimeMillis()
        )
        val updated = listOf(newEntry) + _entries.value
        if (!persistEncrypted(context, updated, key, salt)) return false
        _entries.value = updated
        return true
    }

    fun deleteEntry(context: Context, id: String): Boolean {
        val key = activeKey ?: return false
        val salt = activeSalt ?: return false
        val updated = _entries.value.filterNot { it.id == id }
        if (!persistEncrypted(context, updated, key, salt)) return false
        _entries.value = updated
        return true
    }

    /**
     * Exports the raw AES-256-GCM ciphertext envelope (never plaintext) for safe backup.
     */
    fun exportEncryptedBackup(context: Context): String? {
        val file = vaultFile(context)
        if (!file.isFile) return null
        return runCatching { file.readText(StandardCharsets.UTF_8) }.getOrNull()
    }

    /**
     * Imports a previously exported encrypted vault envelope and locks so the user verifies PIN.
     */
    fun importEncryptedBackup(context: Context, encryptedJson: String): Pair<Boolean, String> {
        val trimmed = encryptedJson.trim()
        val valid = runCatching {
            val j = JSONObject(trimmed)
            j.getInt("v") == 1 &&
                j.getString("salt").isNotBlank() &&
                j.getString("iv").isNotBlank() &&
                j.getString("ciphertext").isNotBlank()
        }.getOrDefault(false)
        if (!valid) return false to "Invalid encrypted backup payload."

        return runCatching {
            lock()
            vaultFile(context).writeText(trimmed, StandardCharsets.UTF_8)
            _isInitialized.value = true
            true to "Encrypted backup restored. Unlock with your Master PIN."
        }.getOrElse { e ->
            false to "Restore failed: ${e.message}"
        }
    }

    private fun deriveAesKey(pin: String, salt: ByteArray): SecretKeySpec {
        val spec = PBEKeySpec(pin.toCharArray(), salt, PBKDF2_ITERATIONS, KEY_LENGTH_BITS)
        val skf = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256")
        val rawBytes = skf.generateSecret(spec).encoded
        return SecretKeySpec(rawBytes, "AES")
    }

    private fun persistEncrypted(
        context: Context,
        entries: List<VaultSecretEntry>,
        key: SecretKeySpec,
        salt: ByteArray
    ): Boolean = runCatching {
        val arr = JSONArray()
        entries.forEach { e ->
            arr.put(
                JSONObject()
                    .put("id", e.id)
                    .put("title", e.title)
                    .put("category", e.category.name)
                    .put("value", e.value)
                    .put("notes", e.notes)
                    .put("updatedAtMs", e.updatedAtMs)
            )
        }
        val plaintext = JSONObject().put("entries", arr).toString().toByteArray(StandardCharsets.UTF_8)
        val iv = ByteArray(IV_BYTES).also { secureRandom.nextBytes(it) }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val ciphertext = cipher.doFinal(plaintext)

        val envelope = JSONObject()
            .put("v", 1)
            .put("alg", "AES-256-GCM-PBKDF2-SHA256")
            .put("salt", Base64.encodeToString(salt, Base64.NO_WRAP))
            .put("iv", Base64.encodeToString(iv, Base64.NO_WRAP))
            .put("ciphertext", Base64.encodeToString(ciphertext, Base64.NO_WRAP))

        vaultFile(context).writeText(envelope.toString(), StandardCharsets.UTF_8)
        true
    }.getOrDefault(false)

    private fun parseEntries(arr: JSONArray?): List<VaultSecretEntry> {
        if (arr == null) return emptyList()
        val list = ArrayList<VaultSecretEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val cat = runCatching { VaultCategory.valueOf(o.optString("category", "NOTE")) }
                .getOrDefault(VaultCategory.NOTE)
            list.add(
                VaultSecretEntry(
                    id = o.optString("id", "sec_$i"),
                    title = o.optString("title", "Untitled"),
                    category = cat,
                    value = o.optString("value", ""),
                    notes = o.optString("notes", ""),
                    updatedAtMs = o.optLong("updatedAtMs", 0L)
                )
            )
        }
        return list
    }
}
