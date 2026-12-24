package app.cut.data

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.security.GeneralSecurityException
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/** Remembers the last picker, and keeps the user's Claude API key encrypted with a key that never leaves the Android Keystore. */
object Settings {
    private const val ALIAS = "claude-key"
    private const val PREF = "claudeKey"
    private lateinit var prefs: SharedPreferences
    private val _claudeKey = MutableStateFlow<String?>(null)
    val claudeKey: StateFlow<String?> = _claudeKey

    fun init(context: Context) {
        prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
        _claudeKey.value = prefs.getString(PREF, null)?.let(::decrypt)
    }

    fun setClaudeKey(key: String?) {
        val value = key?.trim()?.ifEmpty { null }
        prefs.edit { if (value == null) remove(PREF) else putString(PREF, encrypt(value)) }
        _claudeKey.value = value
    }

    /** The last choice, or null if none was made yet. */
    var picker: Picker?
        get() = prefs.getString("picker", null)?.let { name -> Picker.entries.find { it.name == name } }
        set(value) = prefs.edit { putString("picker", value?.name) }

    private fun secret(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
            init(
                KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build(),
            )
        }.generateKey()
    }

    private fun encrypt(text: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, secret()) }
        return Base64.encodeToString(cipher.iv + cipher.doFinal(text.toByteArray()), Base64.NO_WRAP)
    }

    private fun decrypt(stored: String): String? = try {
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, secret(), GCMParameterSpec(128, bytes, 0, 12))
        cipher.doFinal(bytes, 12, bytes.size - 12).decodeToString()
    } catch (e: GeneralSecurityException) {
        Log.w("Settings", "Stored key is unreadable; it has to be entered again", e)
        null
    }
}
