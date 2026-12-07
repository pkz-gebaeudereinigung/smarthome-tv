package community.smarthometv

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.security.KeyStore
import javax.crypto.*
import javax.crypto.spec.GCMParameterSpec

interface Credentials {
    val origin: String?
    fun save(origin: String,token: String)
    fun read(origin: String): String
    fun clear()
}

class Vault(context: Context) : Credentials {
    private val prefs = context.getSharedPreferences("session",0)
    private val alias = "smarthometv.refresh"
    private fun key(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(alias,null) as? SecretKey ?: KeyGenerator.getInstance("AES","AndroidKeyStore").run {
            init(KeyGenParameterSpec.Builder(alias,KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build())
            generateKey()
        }
    }
    override fun save(origin: String, token: String) {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE,key())
        cipher.updateAAD(origin.toByteArray())
        val data = cipher.iv + cipher.doFinal(token.toByteArray())
        check(prefs.edit().putString("refresh",Base64.encodeToString(data,Base64.NO_WRAP)).putString("origin",origin).commit())
    }
    override val origin get() = prefs.getString("origin",null)
    override fun read(origin: String): String {
        val data = Base64.decode(requireNotNull(prefs.getString("refresh",null)),Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE,key(),GCMParameterSpec(128,data.copyOfRange(0,12)))
        cipher.updateAAD(origin.toByteArray())
        return String(cipher.doFinal(data.copyOfRange(12,data.size)),Charsets.UTF_8)
    }
    override fun clear() {
        check(prefs.edit().clear().commit())
        KeyStore.getInstance("AndroidKeyStore").apply { load(null); deleteEntry(alias) }
    }
}
