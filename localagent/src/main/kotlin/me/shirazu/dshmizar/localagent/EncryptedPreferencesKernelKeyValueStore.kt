package me.shirazu.dshmizar.localagent

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey

/**
 * The production store for kernel identity and provider API keys.
 *
 * The kernel expects a synchronous key-value API, while the app's existing
 * credential stores are Keystore-backed `EncryptedSharedPreferences`. This
 * adapter keeps the same synchronous contract and uses the same Android Keystore
 * master-key mechanism as those stores.
 */
class EncryptedPreferencesKernelKeyValueStore(
    context: Context,
    private val prefix: String = "mizar.kernel.",
) : KernelKeyValueStore {
    private val preferences: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context.applicationContext, MasterKey.DEFAULT_MASTER_KEY_ALIAS)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context.applicationContext,
            "localagent-kernel-secure",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM,
        )
    }

    override fun value(forKey: String): String? = try {
        preferences.getString(prefix + forKey, null)
    } catch (error: Exception) {
        Log.w(LOG_TAG, "encrypted kv.get($forKey) failed: ${error.message}")
        null
    }

    override fun set(value: String?, forKey: String) {
        val editor = preferences.edit()
        if (value == null) editor.remove(prefix + forKey) else editor.putString(prefix + forKey, value)
        check(editor.commit()) { "the encrypted key-value store could not persist $forKey" }
    }
}
