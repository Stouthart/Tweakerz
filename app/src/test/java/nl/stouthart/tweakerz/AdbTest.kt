package nl.stouthart.tweakerz

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
    fun aNegativeShellSizeIsAnError() {
        val bad = ByteBuffer.allocate(5).order(ByteOrder.LITTLE_ENDIAN).put(1.toByte()).putInt(-1).array()
        assertThrows(IOException::class.java) { Adb.ShellParser().feed(bad) }
    }

    @Test
    fun aDropSaysSomething() { // EOF has no message of its own: the app would show a class name.
        assertEquals("The connection to adbd closed", Adb.Dropped(EOFException()).message)
    }
}
