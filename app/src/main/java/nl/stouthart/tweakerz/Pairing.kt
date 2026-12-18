package nl.stouthart.tweakerz

import android.net.ssl.SSLSockets
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec
import javax.net.ssl.SSLSocket

/**
 * Pairing with a code, as Settings' "Pair device with pairing code" expects it (adb's pairing_connection). It runs over
 * TLS 1.3, where neither side checks the other's certificate: the code is the proof. Each side mixes the code with
 * keying material exported from the TLS session and runs [Spake2] on it. Then they swap their details, encrypted with
 * the key that gives ([PairingCipher]): the app sends its adb public key, and adbd answers with its GUID and adds the
 * key to its paired ones. With a wrong code the other side's details don't decrypt.
 */
internal object Pairing {
    private const val SPAKE2_MSG = 0
    private const val PEER_INFO = 1
    private const val RSA_PUB_KEY = 0
    private const val DEVICE_GUID = 1

    /** A PeerInfo: its type, then its data, NUL-padded. */
    private const val INFO_SIZE = 8192

    /** Pairs with the pairing service on [port] of this device, and returns adbd's GUID. */
    fun pair(port: Int, code: String, key: AdbKey): String {
        (key.tls().socketFactory.createSocket(LOCALHOST, port) as SSLSocket).use { socket ->
            socket.enabledProtocols = arrayOf("TLSv1.3")
            socket.soTimeout = 10_000
            socket.startHandshake()
            // The label with C's closing NUL, as adb passes sizeof("adb-label"); no context.
            val exported = SSLSockets.exportKeyingMaterial(socket, "adb-label\u0000", null, 64)
                ?: throw IOException("TLS gave no keying material")
            val mine = info(RSA_PUB_KEY, key.adbPublic.toByteArray(Charsets.US_ASCII))
            val theirs = exchange(socket.inputStream, socket.outputStream, code.toByteArray() + exported, true, mine)
            if (theirs[0].toInt() != DEVICE_GUID) throw IOException("adbd answered with PeerInfo type ${theirs[0]}")
            var end = 1
            while (end < theirs.size && theirs[end] != 0.toByte()) end++
            return String(theirs, 1, end - 1, Charsets.US_ASCII)
        }
    }

    /** The exchange after the TLS handshake, on either side: sends [mine] and returns the other side's PeerInfo. */
    fun exchange(
        input: InputStream, output: OutputStream, password: ByteArray, alice: Boolean, mine: ByteArray,
    ): ByteArray {
        val packets = DataInputStream(input)
        val spake = Spake2(alice, password)
        write(output, SPAKE2_MSG, spake.message)
        val key = spake.key(read(packets, SPAKE2_MSG)) ?: throw IOException("The other side's SPAKE2 message is bad")
        val cipher = PairingCipher(key)
        write(output, PEER_INFO, cipher.seal(mine))
        val theirs = cipher.open(read(packets, PEER_INFO)) ?: throw WrongCode()
        if (theirs.size != INFO_SIZE) throw IOException("PeerInfo of ${theirs.size} bytes")
        return theirs
    }

    fun info(type: Int, data: ByteArray): ByteArray {
        require(data.size < INFO_SIZE - 1) // Room for the type and a closing NUL.
        return ByteArray(INFO_SIZE).also { it[0] = type.toByte(); data.copyInto(it, 1) }
    }

    /** A packet: version 1, its type, the payload's size big-endian, the payload. */
    fun write(output: OutputStream, type: Int, payload: ByteArray) {
        val packet = ByteBuffer.allocate(6 + payload.size).put(1).put(type.toByte()).putInt(payload.size).put(payload)
        output.write(packet.array())
        output.flush()
    }

    fun read(input: DataInputStream, type: Int): ByteArray {
        val version = input.readUnsignedByte()
        val actual = input.readUnsignedByte()
        val size = input.readInt()
        if (version != 1 || actual != type || size !in 1..16384) {
            throw IOException("Pairing packet version $version, type $actual, $size bytes; expected type $type")
        }
        return ByteArray(size).also(input::readFully)
    }
}

/** The code was wrong: what the other side sent doesn't decrypt. */
internal class WrongCode : IOException("Wrong pairing code")

/**
 * adb's pairing cipher (aes_128_gcm.cpp): AES-128-GCM under a key HKDF-SHA256 draws from SPAKE2's. Each side counts
 * the messages it sends and those it receives; the count, little-endian, starts the 12-byte nonce.
 */
internal class PairingCipher(spakeKey: ByteArray) {
    private val key = SecretKeySpec(hkdf(spakeKey, ByteArray(0), INFO, 16), "AES")
    private var sent = 0L
    private var received = 0L

    fun seal(plain: ByteArray): ByteArray = cipher(Cipher.ENCRYPT_MODE, sent++).doFinal(plain)

    /** The plain text, or null if [sealed] doesn't decrypt: another key, so another code. */
    fun open(sealed: ByteArray): ByteArray? = try {
        cipher(Cipher.DECRYPT_MODE, received++).doFinal(sealed)
    } catch (e: AEADBadTagException) {
        null
    }

    private fun cipher(mode: Int, count: Long) = Cipher.getInstance("AES/GCM/NoPadding").apply {
        init(mode, key, GCMParameterSpec(128, nonce(count)))
    }

    companion object {
        private val INFO = "adb pairing_auth aes-128-gcm key".toByteArray(Charsets.US_ASCII)

        fun nonce(count: Long) = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putLong(count).array()

        /** HKDF (RFC 5869) with SHA-256. */
        fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray, size: Int): ByteArray {
            val mac = Mac.getInstance("HmacSHA256")
            // No salt means 32 zero bytes, which HMAC pads to the same key as an empty one; Java refuses an empty key.
            mac.init(SecretKeySpec(salt.takeIf { it.isNotEmpty() } ?: ByteArray(32), "HmacSHA256"))
            val prk = SecretKeySpec(mac.doFinal(secret), "HmacSHA256")
            val out = ByteArray(size)
            var block = ByteArray(0)
            var done = 0
            var n = 1
            while (done < size) {
                mac.init(prk)
                block = mac.doFinal(block + info + n++.toByte())
                block.copyInto(out, done, 0, minOf(block.size, size - done))
                done += block.size
            }
            return out
        }
    }
}
