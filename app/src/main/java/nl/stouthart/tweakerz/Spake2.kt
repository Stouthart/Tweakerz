package nl.stouthart.tweakerz

import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * SPAKE2 the way BoringSSL does it (spake25519.cc), as adb's pairing uses it: the client is Alice, adbd is Bob. Both
 * turn the password into a scalar w. Each sends its own point masked with w times a fixed point (M for Alice, N for
 * Bob), and only a side that knows w can take the mask off the other's. The key hashes both names and messages, the
 * shared point and the password's hash, so a wrong password gives each side a different key. BoringSSL's quirks are
 * kept, as adbd has them too: see [scalar]. Bob is here for the tests.
 */
internal class Spake2(private val alice: Boolean, password: ByteArray, random: SecureRandom = SecureRandom()) {
    private val hash = MessageDigest.getInstance("SHA-512").digest(password)
    private val w = scalar(hash)

    /** A random scalar mod L, times 8, the cofactor, which clears any small-order part of the other's point. */
    private val x = littleEndian(ByteArray(64).also(random::nextBytes)).mod(Curve.L).shiftLeft(3)

    /** The 32 bytes to send. */
    val message: ByteArray = (Curve.BASE * x + (if (alice) M else N) * w).encode()

    /** The 64-byte key from the other side's message, or null if that isn't a point on the curve. */
    fun key(theirs: ByteArray): ByteArray? {
        val q = Curve.decode(theirs) ?: return null
        val shared = ((q - (if (alice) N else M) * w) * x).encode()
        val sha = MessageDigest.getInstance("SHA-512")
        val (fromAlice, fromBob) = if (alice) message to theirs else theirs to message
        for (item in listOf(ALICE, BOB, fromAlice, fromBob, shared, hash)) {
            sha.update(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(item.size.toLong()).array())
            sha.update(item)
        }
        return sha.digest()
    }

    companion object {
        // The names, with C's closing NUL: adb passes sizeof("adb pair client").
        private val ALICE = "adb pair client\u0000".toByteArray(Charsets.US_ASCII)
        private val BOB = "adb pair server\u0000".toByteArray(Charsets.US_ASCII)

        // BoringSSL's fixed points: SHA-256 of a seed string, the first that decoded to a point.
        val M = Curve.decode(hex("5ada7e4bf6ddd9adb6626d32131c6b5c51a1e347a3478f53cfcf441b88eed12e"))!!
        val N = Curve.decode(hex("10e3df0ae37d8e7a99b5fe74b44672103dbddcbd06af680d71329a11693bc778"))!!

        /**
         * The password's scalar: its hash mod L, then BoringSSL's "password scalar hack", which adds multiples of L
         * until the scalar is a multiple of 8. That way w·M and w·N lose any small-order part the fixed points have;
         * without it they would be other points, and the keys wouldn't match adbd's.
         */
        fun scalar(hash: ByteArray): BigInteger {
            var w = littleEndian(hash).mod(Curve.L)
            if (w.testBit(0)) w += Curve.L
            if (w.testBit(1)) w += Curve.L.shiftLeft(1)
            if (w.testBit(2)) w += Curve.L.shiftLeft(2)
            return w
        }
    }
}
