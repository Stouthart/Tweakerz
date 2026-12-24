package nl.stouthart.tweakerz

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class AdbTest {
    @Test
    fun packetHeader() {
        val out = ByteArrayOutputStream()
        Adb.send(out, Adb.A_OPEN, 1, 0, "shell:x\u0000".toByteArray())
        val bytes = out.toByteArray()
        assertArrayEquals("OPEN".toByteArray(), bytes.copyOf(4)) // The command reads as its name.
        val fields = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals(Adb.A_OPEN, fields.int)
        assertEquals(1, fields.int)
        assertEquals(0, fields.int)
        assertEquals(8, fields.int)
        assertEquals("shell:x".sumOf { it.code }, fields.int)
        assertEquals(Adb.A_OPEN xor -1, fields.int)
        val packet = Adb.receive(DataInputStream(bytes.inputStream()))
        assertEquals(Adb.A_OPEN, packet.command)
        assertArrayEquals("shell:x\u0000".toByteArray(), packet.data)
    }

    @Test
    fun aBadMagicIsNoPacket() {
        val out = ByteArrayOutputStream()
        Adb.send(out, Adb.A_OKAY, 1, 2)
        val bytes = out.toByteArray().also { it[20]++ }
        assertThrows(IOException::class.java) { Adb.receive(DataInputStream(bytes.inputStream())) }
    }

    private fun shellPacket(id: Int, data: ByteArray) =
        ByteBuffer.allocate(5 + data.size).order(ByteOrder.LITTLE_ENDIAN).put(id.toByte()).putInt(data.size).put(data)
            .array()

    @Test
    fun shellOutputSplitAnyhow() {
        val stream = shellPacket(1, "out\n".toByteArray()) + shellPacket(2, "err\n".toByteArray()) +
            shellPacket(1, "more\n".toByteArray()) + shellPacket(3, byteArrayOf(42))
        for (cut in listOf(1, 3, 5, 7, stream.size)) { // Bytes per write.
            val parser = Adb.ShellParser()
            stream.toList().chunked(cut).forEach { parser.feed(it.toByteArray()) }
            val result = parser.result()
            assertEquals("out\nmore\n", result.out)
            assertEquals("err\n", result.err)
            assertEquals(42, result.exit)
        }
    }

    @Test
    fun noExitPacketIsMinusOne() {
        val parser = Adb.ShellParser()
        parser.feed(shellPacket(1, "x".toByteArray()))
        assertEquals(-1, parser.result().exit)
    }

    @Test
    fun outputKeptUpTo4MB() {
        val parser = Adb.ShellParser()
        val chunk = ByteArray(1024 * 1024) { 'x'.code.toByte() }
        repeat(5) { parser.feed(shellPacket(1, chunk)) }
        parser.feed(shellPacket(2, "err".toByteArray()) + shellPacket(3, byteArrayOf(0)))
        val result = parser.result()
        assertEquals(4 * 1024 * 1024, result.out.count { it == 'x' })
        assertTrue(result.out.endsWith("\n… cut off after 4 MB\n"))
        assertEquals("err", result.err)
        assertEquals(0, result.exit)
        assertTrue(result.cut)
    }

    @Test
    fun eachStreamSaysItsOwnCut() {
        val parser = Adb.ShellParser()
        val chunk = ByteArray(1024 * 1024) { 'x'.code.toByte() }
        repeat(5) { parser.feed(shellPacket(2, chunk)) }
        parser.feed(shellPacket(1, "ok".toByteArray()) + shellPacket(3, byteArrayOf(0)))
        val result = parser.result()
        assertEquals("ok", result.out)
        assertTrue(result.err.endsWith("\n… cut off after 4 MB\n"))
        assertTrue(result.cut)
    }

    @Test
    fun displayedOutputKeepsTheEndOfBothStreamsPast4MB() {
        val parser = Adb.ShellParser(showTail = true)
        parser.feed(shellPacket(1, "begun\n".toByteArray()))
        val chunk = ByteArray(1024 * 1024) { 'x'.code.toByte() }
        repeat(5) {
            parser.feed(shellPacket(1, chunk))
            parser.feed(shellPacket(2, chunk))
        }
        parser.feed(shellPacket(1, "\nlast output\n".toByteArray()) +
            shellPacket(2, "\nlast error\n".toByteArray()) + shellPacket(3, byteArrayOf(42)))
        val result = parser.result()
        assertTrue(tail(printed(result.out)).endsWith("last output"))
        assertTrue(tail(printed(result.err)).endsWith("last error"))
        assertTrue(parser.out().startsWith("begun\n"))
        assertTrue(result.cut)
        assertEquals(42, result.exit)
    }

    @Test
    fun displayedTailStartsAtAWholeUtf8Character() {
        val parser = Adb.ShellParser(showTail = true)
        val text = "\u20AC".repeat(90_000) + " end\n"
        parser.feed(shellPacket(1, text.toByteArray()))
        val result = parser.result()
        assertTrue(result.cut)
        assertTrue(text.endsWith(result.out.substringAfter('\n')))
    }

    @Test
    fun aNegativeShellSizeIsAnError() {
        val bad = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(1.toByte()).putInt(-1).array()
        assertThrows(IOException::class.java) { Adb.ShellParser().feed(bad) }
    }

    @Test
    fun aShellPacketOverAdbsLargestIsAnError() { // Else one said to be of 2 GB would be waited for, kept in memory
        val big = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(1.toByte()).putInt(Int.MAX_VALUE).array()
        assertThrows(IOException::class.java) { Adb.ShellParser().feed(big) }
        Adb.ShellParser().feed(shellPacket(1, ByteArray(1024 * 1024))) // adbd's largest, as it may send
    }

    @Test
    fun linesAsTheyComeAnyhowSplit() {
        // A line over two packets, two in one, and a character of two bytes cut at a packet's edge
        val stream = shellPacket(1, "C 0 36".toByteArray()) + shellPacket(1, "00\nE\nP io ".toByteArray()) +
            shellPacket(1, byteArrayOf(0xC3.toByte())) +
            shellPacket(1, byteArrayOf(0xBC.toByte(), '\n'.code.toByte())) +
            shellPacket(1, "no end".toByteArray())
        for (cut in listOf(1, 2, 5, 9, stream.size)) {
            val lines = ArrayList<String>()
            val parser = Adb.ShellParser(lines = { lines += it })
            stream.toList().chunked(cut).forEach { parser.feed(it.toByteArray()) }
            assertEquals(listOf("C 0 3600", "E", "P io ü"), lines) // The last, unended, not yet
        }
    }

    @Test
    fun aDropSaysSomething() { // EOF has no message of its own: the app would show a class name.
        assertEquals("The connection to adbd closed", Adb.Dropped(EOFException()).message)
    }

    @Test
    fun aDropKeepsWhatWasPrinted() { // What a confirm action said before the connection went
        val parser = Adb.ShellParser()
        parser.feed(shellPacket(1, "begun\n".toByteArray()) + shellPacket(1, "par".toByteArray()).copyOf(7))
        assertEquals("begun\n", parser.out())
        assertEquals("begun\n", Adb.Dropped(EOFException(), parser.out()).out)
    }

    @Test
    fun onlyACertificateAlertIsARefusal() {
        // As Android 16 and 17 gave it, for a key adbd doesn't know.
        assertTrue(refusal(javax.net.ssl.SSLProtocolException("Read error: ssl=0xb4000073a6408918: Failure in SSL " +
            "library, usually a protocol error\nerror:10000416:SSL routines:OPENSSL_internal:" +
            "SSLV3_ALERT_CERTIFICATE_UNKNOWN (external/boringssl/src/ssl/tls_record.cc:491 0xb4000072f641d720:0x00000003)")))
        assertTrue(refusal(javax.net.ssl.SSLProtocolException("error:10000412:SSL routines:OPENSSL_internal:" +
            "SSLV3_ALERT_BAD_CERTIFICATE")))
        // Another alert isn't about the key: the pairing stays.
        assertFalse(refusal(javax.net.ssl.SSLProtocolException("error:1000040a:SSL routines:OPENSSL_internal:" +
            "SSLV3_ALERT_UNEXPECTED_MESSAGE")))
        assertFalse(refusal(javax.net.ssl.SSLProtocolException("error:10000410:SSL routines:OPENSSL_internal:" +
            "SSLV3_ALERT_HANDSHAKE_FAILURE")))
        assertFalse(refusal(javax.net.ssl.SSLException("Read error: ssl=0x1: I/O error during system call, Broken pipe")))
        assertFalse(refusal(javax.net.ssl.SSLException(null as String?)))
    }
}
