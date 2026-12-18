package nl.stouthart.tweakerz

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbKeyTest {
    private companion object {
        val keys: KeyPair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
    }

    @Test
    fun adbPublicKeyFormat() {
        val public = keys.public as RSAPublicKey
        val text = AdbKey.adbPublic(public, "Tweakerz@Legion")
        assertTrue(text.endsWith(" Tweakerz@Legion"))
        val bytes = Base64.getDecoder().decode(text.substringBefore(' '))
        assertEquals(524, bytes.size)
        val fields = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(64, fields.int) // 2048 bits in 32-bit words.
        val n0inv = BigInteger.valueOf(fields.int.toLong() and 0xffffffffL)
        val n = public.modulus
        val r32 = BigInteger.ONE.shiftLeft(32)
        assertEquals(r32 - BigInteger.ONE, (n0inv * n).mod(r32)) // n0inv·n ≡ -1.
        assertEquals(n, littleEndian(ByteArray(256).also(fields::get)))
        assertEquals(BigInteger.ONE.shiftLeft(4096).mod(n), littleEndian(ByteArray(256).also(fields::get)))
        assertEquals(65537, fields.int)
    }

    @Test
    fun certificateParsesAndVerifies() {
        val cert = AdbKey.certificate(keys)
        assertEquals(keys.public, cert.publicKey)
        assertEquals(3, cert.version)
        assertEquals("CN=Tweakerz", cert.subjectX500Principal.name)
        assertEquals(cert.subjectX500Principal, cert.issuerX500Principal)
        assertEquals("SHA256withRSA", cert.sigAlgName)
        cert.verify(keys.public) // Throws if the signature doesn't hold.
    }
}
