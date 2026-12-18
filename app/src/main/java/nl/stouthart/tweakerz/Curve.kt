package nl.stouthart.tweakerz

import java.math.BigInteger

/**
 * Edwards25519, the curve of RFC 8032, which adb's pairing (SPAKE2, see [Spake2]) runs on. In BigInteger: slow and not
 * constant-time, but pairing takes a handful of multiplications, once, and only with this device's own adbd.
 */
internal object Curve {
    val P: BigInteger = BigInteger.TWO.pow(255) - BigInteger.valueOf(19)

    /** The order of the base point. */
    val L: BigInteger = BigInteger.TWO.pow(252) + BigInteger("27742317777372353535851937790883648493")

    val D: BigInteger = (BigInteger.valueOf(-121665) * BigInteger.valueOf(121666).modInverse(P)).mod(P)
    val D2: BigInteger = (D + D).mod(P)
    private val SQRT_M1: BigInteger = BigInteger.TWO.modPow((P - BigInteger.ONE) / BigInteger.valueOf(4), P)

    val IDENTITY = Point(BigInteger.ZERO, BigInteger.ONE, BigInteger.ONE, BigInteger.ZERO)
    val BASE = decode(hex("5866666666666666666666666666666666666666666666666666666666666666"))!!

    /** A point from its 32 bytes (RFC 8032 5.1.3), or null if they aren't one on the curve. */
    fun decode(bytes: ByteArray): Point? {
        if (bytes.size != 32) return null
        val sign = bytes[31].toInt() shr 7 and 1
        val y = littleEndian(bytes.copyOf().also { it[31] = (it[31].toInt() and 0x7f).toByte() })
        if (y >= P) return null
        val yy = y * y % P
        val xx = (yy - BigInteger.ONE) * (D * yy + BigInteger.ONE).modInverse(P) % P
        if (xx.signum() == 0) return if (sign == 1) null else Point(BigInteger.ZERO, y, BigInteger.ONE, BigInteger.ZERO)
        var x = xx.modPow((P + BigInteger.valueOf(3)) / BigInteger.valueOf(8), P)
        if (x * x % P != xx.mod(P)) x = x * SQRT_M1 % P
        if (x * x % P != xx.mod(P)) return null
        if (x.testBit(0) != (sign == 1)) x = P - x
        return Point(x, y, BigInteger.ONE, x * y % P)
    }
}

/** A point in extended coordinates: x = X/Z, y = Y/Z and x·y = T/Z. */
internal class Point(val x: BigInteger, val y: BigInteger, val z: BigInteger, val t: BigInteger) {
    /** RFC 8032 5.1.4; it doubles a point too. */
    operator fun plus(o: Point): Point {
        val a = (y - x) * (o.y - o.x) % Curve.P
        val b = (y + x) * (o.y + o.x) % Curve.P
        val c = t * Curve.D2 % Curve.P * o.t % Curve.P
        val d = (z + z) * o.z % Curve.P
        val e = b - a
        val f = d - c
        val g = d + c
        val h = b + a
        return Point((e * f).mod(Curve.P), (g * h).mod(Curve.P), (f * g).mod(Curve.P), (e * h).mod(Curve.P))
    }

    operator fun unaryMinus() = Point((-x).mod(Curve.P), y, z, (-t).mod(Curve.P))

    operator fun minus(o: Point) = this + -o

    /** k·this, for any k ≥ 0: BoringSSL's scalars may be larger than [Curve.L]. */
    operator fun times(k: BigInteger): Point {
        var r = Curve.IDENTITY
        for (i in k.bitLength() - 1 downTo 0) {
            r += r
            if (k.testBit(i)) r += this
        }
        return r
    }

    /** The 32 bytes: y little-endian, with x's lowest bit in the top bit. */
    fun encode(): ByteArray {
        val zi = z.modInverse(Curve.P)
        val out = littleEndian(y * zi % Curve.P, 32)
        if ((x * zi % Curve.P).testBit(0)) out[31] = (out[31].toInt() or 0x80).toByte()
        return out
    }
}

internal fun littleEndian(bytes: ByteArray) = BigInteger(1, bytes.reversedArray())

internal fun littleEndian(value: BigInteger, size: Int): ByteArray {
    val big = value.toByteArray() // Big-endian, perhaps with a leading 0 for the sign.
    return ByteArray(size) { big.getOrElse(big.size - 1 - it) { 0 } }
}

internal fun hex(s: String) = ByteArray(s.length / 2) { s.substring(2 * it, 2 * it + 2).toInt(16).toByte() }
