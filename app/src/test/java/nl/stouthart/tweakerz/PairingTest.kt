package nl.stouthart.tweakerz

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.IOException
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingTest {
    @Test
    fun hkdfRfc5869Case1() {
        val okm = PairingCipher.hkdf(
            ByteArray(22) { 0x0b }, hex("000102030405060708090a0b0c"), hex("f0f1f2f3f4f5f6f7f8f9"), 42)
        assertArrayEquals(
            hex("3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5bf34007208d5b887185865"), okm)
    }

    @Test
    fun hkdfRfc5869Case3WithoutSalt() {
        val okm = PairingCipher.hkdf(ByteArray(22) { 0x0b }, ByteArray(0), ByteArray(0), 42)
        assertArrayEquals(
            hex("8da4e775a563c18f715f802a063c5a31b8a11f5c5ee1879ec3454e5f3c738d2d9d201395faa4b61a96c8"), okm)
    }

    @Test
    fun nonceIsTheCountLittleEndian() {
        assertArrayEquals(hex("000000000000000000000000"), PairingCipher.nonce(0))
        assertArrayEquals(hex("010200000000000000000000"), PairingCipher.nonce(0x201))
    }

    @Test
    fun cipherCountsEachWay() {
        val key = ByteArray(64) { it.toByte() }
        val alice = PairingCipher(key)
        val bob = PairingCipher(key)
        val first = alice.seal("one".toByteArray())
        val second = alice.seal("two".toByteArray())
        assertEquals(3 + 16, first.size) // The tag follows.
        assertNull(PairingCipher(key).open(second)) // Out of turn: the count is wrong.
        assertArrayEquals("one".toByteArray(), bob.open(first))
        assertArrayEquals("two".toByteArray(), bob.open(second))
        assertNull(PairingCipher(ByteArray(64)).open(first)) // Another key.
    }

    @Test
    fun packetFraming() {
        val out = ByteArrayOutputStream()
        Pairing.write(out, 1, byteArrayOf(7, 8, 9))
        assertArrayEquals(hex("010100000003070809"), out.toByteArray())
        assertArrayEquals(byteArrayOf(7, 8, 9), Pairing.read(DataInputStream(out.toByteArray().inputStream()), 1))
        assertThrows(IOException::class.java) { Pairing.read(DataInputStream(out.toByteArray().inputStream()), 0) }
    }

    /** Both sides of the exchange, over pipes: what each sent, as the other got it. */
    private fun exchange(aliceCode: String, bobCode: String): Pair<Result<ByteArray>, Result<ByteArray>> {
        val toBob = PipedInputStream(65536)
        val toAlice = PipedInputStream(65536)
        val aliceOut = PipedOutputStream(toBob)
        val bobOut = PipedOutputStream(toAlice)
        val exported = ByteArray(64) { 3 }
        val pool = Executors.newFixedThreadPool(2)
        val alice = pool.submit(Callable {
            runCatching {
                Pairing.exchange(toAlice, aliceOut, aliceCode.toByteArray() + exported, true,
                    Pairing.info(0, "key".toByteArray()))
            }
        })
        val bob = pool.submit(Callable {
            runCatching {
                Pairing.exchange(toBob, bobOut, bobCode.toByteArray() + exported, false,
                    Pairing.info(1, "guid".toByteArray()))
            }
        })
        val results = alice.get(30, TimeUnit.SECONDS) to bob.get(30, TimeUnit.SECONDS)
        pool.shutdown()
        return results
    }

    @Test
    fun exchangeSwapsTheDetails() {
        val (alice, bob) = exchange("123456", "123456")
        assertArrayEquals(Pairing.info(1, "guid".toByteArray()), alice.getOrThrow())
        assertArrayEquals(Pairing.info(0, "key".toByteArray()), bob.getOrThrow())
    }

    @Test
    fun aWrongCodeShowsOnBothSides() {
        val (alice, bob) = exchange("123456", "654321")
        assertTrue(alice.exceptionOrNull() is WrongCode)
        assertTrue(bob.exceptionOrNull() is WrongCode)
    }
}
