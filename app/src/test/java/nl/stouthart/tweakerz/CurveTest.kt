package nl.stouthart.tweakerz

import java.math.BigInteger
import java.security.MessageDigest
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CurveTest {
    /** Ed25519's public key from its secret one (RFC 8032 5.1.5): the hash's first half, clamped, times the base. */
    private fun publicKey(secret: String): ByteArray {
        val h = MessageDigest.getInstance("SHA-512").digest(hex(secret)).copyOf(32)
        h[0] = (h[0].toInt() and 248).toByte()
        h[31] = (h[31].toInt() and 127 or 64).toByte()
        return (Curve.BASE * littleEndian(h)).encode()
    }

    @Test
    fun rfc8032Vectors() { // 7.1, tests 1 and 2.
        assertArrayEquals(
            hex("d75a980182b10ab7d54bfed3c964073a0ee172f3daa62325af021a68f707511a"),
            publicKey("9d61b19deffd5a60ba844af492ec2cc44449c5697b326919703bac031cae7f60"))
        assertArrayEquals(
            hex("3d4017c3e843895a92b70aa74d1b7ebc9c982ccf2ec4968cc0cd55f12af4660c"),
            publicKey("4ccd089b28ff96da9db6c346ec114e0f5b8a319f35aba624da8cf6ed4fb8a6fb"))
    }

    @Test
    fun baseIsYFourFifths() {
        val y = BigInteger.valueOf(4) * BigInteger.valueOf(5).modInverse(Curve.P) % Curve.P
        assertEquals(y, Curve.BASE.y)
        assertEquals(BigInteger.ZERO, Curve.BASE.x.mod(BigInteger.TWO)) // The even root.
    }

    @Test
    fun orderTimesBaseIsIdentity() {
        assertArrayEquals(Curve.IDENTITY.encode(), (Curve.BASE * Curve.L).encode())
    }

    @Test
    fun decodeEncodeRoundTrip() {
        val point = Curve.BASE * BigInteger("123456789")
        val bytes = point.encode()
        assertArrayEquals(bytes, Curve.decode(bytes)!!.encode())
        assertArrayEquals((-point).encode(), Curve.decode(bytes.copyOf().also { it[31] = (it[31] + 0x80).toByte() })!!
            .encode())
    }

    @Test
    fun additionAgreesWithMultiplication() {
        val a = Curve.BASE * BigInteger.valueOf(5)
        val b = Curve.BASE * BigInteger.valueOf(7)
        assertArrayEquals((Curve.BASE * BigInteger.valueOf(12)).encode(), (a + b).encode())
        assertArrayEquals((Curve.BASE * BigInteger.valueOf(2)).encode(), (b - a).encode())
    }

    @Test
    fun decodeRefusesNonPoints() {
        assertNull(Curve.decode(ByteArray(31)))
        assertNull(Curve.decode(ByteArray(32) { -1 }.also { it[31] = 0x7f })) // y = 2^255 - 1, past p.
        // y = 2: x² = 3 / (4d + 1), which has no root mod p.
        assertNull(Curve.decode(ByteArray(32).also { it[0] = 2 }))
    }

    @Test
    fun littleEndianBothWays() {
        val n = BigInteger("1234567890abcdef", 16)
        assertArrayEquals(hex("efcdab9078563412000000"), littleEndian(n, 11))
        assertEquals(n, littleEndian(hex("efcdab9078563412000000")))
        assertArrayEquals(hex("80"), littleEndian(BigInteger.valueOf(128), 1)) // No room needed for the sign.
    }
}
