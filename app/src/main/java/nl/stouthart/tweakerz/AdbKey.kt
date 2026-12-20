package nl.stouthart.tweakerz

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.util.AtomicFile
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.File
import java.math.BigInteger
import java.net.Socket
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.Principal
import java.security.PrivateKey
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPrivateCrtKey
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.RSAKeyGenParameterSpec
import java.security.spec.RSAPublicKeySpec
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

/**
 * The app's adb key: RSA 2048, as adb's own, made on first use. adbd lets in a key it has paired, so the key is the
 * shell's power, and stays private: in the app's no-backup folder, encrypted with an AES key that never leaves
 * Android's keystore. Over TLS it shows as a self-signed certificate, as adb's does.
 */
internal class AdbKey(keys: KeyPair, name: String) {
    private val private = keys.private
    private val certificate = certificate(keys)

    /** The public key in adb's format: what pairing gives adbd, and what Settings lists under Paired devices. */
    val adbPublic = adbPublic(keys.public as RSAPublicKey, name)

    /** TLS 1.3 with this key as the client's certificate, trusting any server's. */
    fun tls(): SSLContext = SSLContext.getInstance("TLS").apply { init(arrayOf(Keys()), arrayOf(TrustAll), null) }

    /**
     * Always this key. adbd asks for a certificate from a list of names made from the keys it knows, and a stock key
     * manager would offer none for a name that isn't there.
     */
    private inner class Keys : X509ExtendedKeyManager() {
        override fun chooseClientAlias(types: Array<String>?, issuers: Array<Principal>?, socket: Socket?) = ALIAS
        override fun chooseEngineClientAlias(types: Array<String>?, issuers: Array<Principal>?, engine: SSLEngine?) =
            ALIAS

        override fun getClientAliases(type: String?, issuers: Array<Principal>?) = arrayOf(ALIAS)
        override fun getCertificateChain(alias: String?) = arrayOf(certificate)
        override fun getPrivateKey(alias: String?): PrivateKey = private
        override fun chooseServerAlias(type: String?, issuers: Array<Principal>?, socket: Socket?): String? = null
        override fun getServerAliases(type: String?, issuers: Array<Principal>?): Array<String>? = null
    }

    /**
     * Any certificate: as adb's own, which checks none either. The other side is this device's adbd, on 127.0.0.1;
     * pairing proves itself by the code, and adbd's side of a connection by letting the app's key in.
     */
    @SuppressLint("CustomX509TrustManager", "TrustAllX509TrustManager")
    private object TrustAll : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
        override fun checkServerTrusted(chain: Array<X509Certificate>?, authType: String?) = Unit
        override fun getAcceptedIssuers() = arrayOf<X509Certificate>()
    }

    companion object {
        private const val ALIAS = "adbkey"
        private const val KEY_FILE = "adbkey"
        private const val PAIRED_FILE = "paired"
        private const val IV = 12 // AES-GCM's, in bytes, before the encrypted key
        private const val TAG = 16 // And its tag, after it

        @Volatile
        private var loaded: AdbKey? = null

        /** The key, made the first time. Not on the main thread: making one takes a while. */
        @Synchronized
        fun load(context: Context): AdbKey = loaded ?: run {
            val file = AtomicFile(File(context.noBackupFilesDir, KEY_FILE))
            val keys = (if (file.baseFile.exists()) read(file) else null) ?: make(context, file)
            AdbKey(keys, "Tweakerz@${Build.MODEL}").also { loaded = it }
        }

        /** adbd's GUID, once pairing has added the key to its paired ones; null before. */
        fun paired(context: Context): String? =
            File(context.noBackupFilesDir, PAIRED_FILE).takeIf { it.exists() }?.readText()

        fun setPaired(context: Context, guid: String) = File(context.noBackupFilesDir, PAIRED_FILE).writeText(guid)

        /** Forgets the pairing, after adbd refused the key: Settings then offers Pair again. */
        fun unpair(context: Context) = File(context.noBackupFilesDir, PAIRED_FILE).delete()

        /** A new key, which no adbd knows yet: written whole or not at all. */
        private fun make(context: Context, file: AtomicFile): KeyPair {
            File(context.noBackupFilesDir, PAIRED_FILE).delete()
            val keys = KeyPairGenerator.getInstance("RSA").apply {
                initialize(RSAKeyGenParameterSpec(2048, RSAKeyGenParameterSpec.F4))
            }.generateKeyPair()
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, wrapping()) }
            val bytes = cipher.iv + cipher.doFinal(keys.private.encoded)
            val out = file.startWrite()
            try {
                out.write(bytes)
                file.finishWrite(out)
            } catch (e: Exception) {
                file.failWrite(out)
                throw e
            }
            return keys
        }

        /**
         * The stored key; null when there's none to read: a file too short to hold one, as one cut off mid-write, or
         * one the keystore's AES key doesn't open, as when that key is gone and made anew. Any other failure, as a
         * keystore that doesn't answer for a moment, throws: a new key would replace the only copy, which adbd knows.
         */
        private fun read(file: AtomicFile): KeyPair? {
            val bytes = file.readFully()
            if (bytes.size < IV + TAG) return null
            val cipher = Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, wrapping(), GCMParameterSpec(TAG * 8, bytes, 0, IV))
            }
            val encoded = try {
                cipher.doFinal(bytes, IV, bytes.size - IV)
            } catch (e: AEADBadTagException) {
                return null
            }
            val factory = KeyFactory.getInstance("RSA")
            val private = factory.generatePrivate(PKCS8EncodedKeySpec(encoded)) as RSAPrivateCrtKey
            return KeyPair(factory.generatePublic(RSAPublicKeySpec(private.modulus, private.publicExponent)), private)
        }

        /** The keystore's AES key that encrypts the adb key on disk. */
        private fun wrapping(): SecretKey {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            (store.getKey(ALIAS, null) as SecretKey?)?.let { return it }
            val purposes = KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore").apply {
                init(KeyGenParameterSpec.Builder(ALIAS, purposes)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build())
            }.generateKey()
        }

        /**
         * adb's public key format (android_pubkey_encode): base64 of 524 bytes, little-endian, then a space and the
         * key's name. The bytes: the modulus's size in 32-bit words, -1/n mod 2^32, the modulus, (2^2048)^2 mod n
         * and the exponent.
         */
        fun adbPublic(key: RSAPublicKey, name: String): String {
            val n = key.modulus
            val r32 = BigInteger.ONE.shiftLeft(32)
            val bytes = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(64)
                .putInt((r32 - n.mod(r32).modInverse(r32)).toInt())
                .put(littleEndian(n, 256))
                .put(littleEndian(BigInteger.ONE.shiftLeft(4096).mod(n), 256))
                .putInt(key.publicExponent.toInt())
            return Base64.getEncoder().encodeToString(bytes.array()) + " " + name
        }

        /**
         * A self-signed X.509 v3 certificate, CN=Tweakerz, valid 2025 to 2049, in DER written out by hand: Android
         * has no public API that makes one for a key outside the keystore. adbd reads only its public key.
         */
        fun certificate(keys: KeyPair): X509Certificate {
            val algorithm = der(0x30, der(0x06, hex("2a864886f70d01010b")), byteArrayOf(5, 0)) // SHA-256 with RSA.
            val name = der(0x30, der(0x31, der(0x30, der(0x06, hex("550403")), der(0x0c, "Tweakerz".toByteArray()))))
            val from = der(0x17, "250101000000Z".toByteArray())
            val validity = der(0x30, from, der(0x17, "491231235959Z".toByteArray()))
            val version = der(0xa0, der(0x02, byteArrayOf(2)))
            val serial = der(0x02, byteArrayOf(1))
            val tbs = der(0x30, version, serial, algorithm, name, validity, name, keys.public.encoded)
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(keys.private)
                update(tbs)
                sign()
            }
            val bytes = der(0x30, tbs, algorithm, der(0x03, byteArrayOf(0) + signature))
            return CertificateFactory.getInstance("X.509").generateCertificate(bytes.inputStream()) as X509Certificate
        }

        /** A DER element: its tag, its length (short or long form, up to 64 KB) and its contents. */
        private fun der(tag: Int, vararg parts: ByteArray): ByteArray {
            val body = parts.fold(ByteArray(0)) { all, part -> all + part }
            val size = body.size
            val length = when {
                size < 0x80 -> byteArrayOf(size.toByte())
                size < 0x100 -> byteArrayOf(0x81.toByte(), size.toByte())
                else -> byteArrayOf(0x82.toByte(), (size shr 8).toByte(), size.toByte())
            }
            return byteArrayOf(tag.toByte()) + length + body
        }
    }
}
