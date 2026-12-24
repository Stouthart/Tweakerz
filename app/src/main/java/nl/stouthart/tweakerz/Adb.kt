package nl.stouthart.tweakerz

import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.OutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketTimeoutException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket

internal const val LOCALHOST = "127.0.0.1"

/**
 * A TLS failure that is an alert against the key's certificate, as BoringSSL names one it received: adbd's refusal.
 * adbd sends certificate_unknown (seen on Android 16 and 17); bad, unsupported, required, revoked and expired say the
 * same, so a refusal named otherwise still has Pair come back. Any other alert, as unexpected_message, isn't one.
 */
private val CERTIFICATE_ALERT = Regex("""_ALERT_\w*CERTIFICATE""")

internal fun refusal(e: SSLException) = e.message?.let { CERTIFICATE_ALERT.containsMatchIn(it) } == true

/**
 * A connection to this device's adbd over Wireless debugging, made as adb's host side makes one (adb.cpp,
 * protocol.txt): CNXN, which adbd answers with STLS; STLS back, then TLS 1.3 on the same socket with the app's key as
 * the client's certificate; then adbd's CNXN, if it knows the key. Each command is a stream of its own, one at a time.
 */
internal class Adb private constructor(private val socket: SSLSocket) : Closeable {
    private val input = DataInputStream(BufferedInputStream(socket.inputStream))
    private val output = socket.outputStream
    private var nextId = 1

    /** What a command printed, and its exit code; [cut]: its output was more than was kept. */
    class Result(val out: String, val err: String, val exit: Int, val cut: Boolean = false)

    /** adbd didn't let the key in: it doesn't know it, or no longer, as after the authorization timeout. */
    class Refused(cause: IOException) : IOException("adbd didn't let the key in: pair again", cause)

    /**
     * The connection went while a command ran: by the command itself, as a reboot does, or otherwise. [out]: what it
     * had printed until then.
     */
    class Dropped(cause: IOException, val out: String = "") :
        IOException(cause.message ?: "The connection to adbd closed", cause)

    /**
     * Runs [command] as the shell (uid 2000), with shell protocol v2, which keeps stdout and stderr apart and brings
     * the exit code. raw: no terminal, as for `adb shell 'command' </dev/null` with its output piped: no input either,
     * so a command that reads some, as cat, ends at once. With [lines], each line of its output goes there as it
     * comes, kept nowhere, for a command that runs on: what [lines] throws ends it, the connection with it.
     */
    fun shell(command: String, showTail: Boolean, lines: ((String) -> Unit)? = null): Result {
        val local = nextId++
        send(output, A_OPEN, local, 0, "shell,v2,raw:$command\u0000".toByteArray())
        val parser = ShellParser(showTail, lines)
        var remote = 0 // adbd's id for the stream, once it has opened it.
        while (true) {
            val packet = try {
                receive(input)
            } catch (e: SocketTimeoutException) {
                throw IOException("No word from the command for ${QUIET_MS / 60_000} minutes", e) // Not a drop
            } catch (e: IOException) {
                throw if (remote != 0) Dropped(e, parser.out()) else e
            }
            if (packet.arg1 != local) continue // Not this stream's: an earlier one's last words.
            when (packet.command) {
                A_OKAY -> if (remote == 0) { // Opened; later ones answer the WRTE here.
                    remote = packet.arg0
                    send(output, A_WRTE, local, remote, byteArrayOf(CLOSE_STDIN, 0, 0, 0, 0))
                }
                A_WRTE -> {
                    send(output, A_OKAY, local, packet.arg0) // Ready for more.
                    parser.feed(packet.data)
                }
                A_CLSE -> {
                    if (remote == 0) throw IOException("adbd didn't open the shell")
                    send(output, A_CLSE, local, remote) // As adb does; adbd ignores it for a stream it has closed.
                    return parser.result()
                }
            }
        }
    }

    override fun close() = socket.close()

    /** A packet: its command, its two arguments and its data. */
    class Packet(val command: Int, val arg0: Int, val arg1: Int, val data: ByteArray)

    /**
     * Shell protocol v2 (shell_protocol.h): packets of an id byte, a 32-bit little-endian size and that many bytes,
     * which may arrive split over writes or several to one. Keeps a bounded prefix of each stream for parsing, or the
     * suffix for display. The stdout prefix is also kept while displaying, for a confirm action's start notice. With
     * [lines], stdout goes there line by line instead, and is not kept.
     */
    class ShellParser(showTail: Boolean = false, private val lines: ((String) -> Unit)? = null) {
        private val pending = ByteArrayOutputStream()
        private val partial = ByteArrayOutputStream() // A line of stdout so far, for [lines]
        private val out = ByteArrayOutputStream()
        private val err = ByteArrayOutputStream()
        private val outTail = if (showTail) OutputTail() else null
        private val errTail = if (showTail) OutputTail() else null
        private var exit = -1
        private var outCut = false
        private var errCut = false

        fun feed(data: ByteArray) {
            pending.write(data)
            val bytes = pending.toByteArray()
            var at = 0
            while (bytes.size - at >= 5) {
                val size = ByteBuffer.wrap(bytes, at + 1, 4).order(ByteOrder.LITTLE_ENDIAN).int
                if (size !in 0..MAX_PAYLOAD) throw IOException("Shell packet of $size bytes") // adbd sends no more
                if (bytes.size - at - 5 < size) break
                val start = at + 5
                when (bytes[at].toInt()) {
                    STDOUT -> if (lines != null) split(bytes, start, size) else {
                        outCut = keep(out, bytes, start, size) || outCut
                        outTail?.append(bytes, start, size)
                    }
                    STDERR -> if (errTail != null) errTail.append(bytes, start, size)
                        else errCut = keep(err, bytes, start, size) || errCut
                    EXIT -> if (size > 0) exit = bytes[start].toInt() and 0xff
                }
                at = start + size
            }
            pending.reset()
            pending.write(bytes, at, bytes.size - at)
        }

        /** Each whole line in [size] bytes of stdout from [start] to [lines], the rest kept for the next. */
        private fun split(bytes: ByteArray, start: Int, size: Int) {
            val end = start + size
            var from = start
            for (i in start until end) if (bytes[i] == NEWLINE) {
                partial.write(bytes, from, i - from)
                val line = partial.toString(Charsets.UTF_8)
                partial.reset()
                from = i + 1
                lines!!(line)
            }
            partial.write(bytes, from, end - from)
            if (partial.size() > MAX_LINE) partial.reset() // No line is this long: not one to read
        }

        /** True when there wasn't room for all of it. */
        private fun keep(to: ByteArrayOutputStream, bytes: ByteArray, start: Int, size: Int): Boolean {
            val room = MAX_KEPT - to.size()
            to.write(bytes, start, minOf(size, room))
            return size > room
        }

        fun result(): Result {
            fun text(kept: ByteArrayOutputStream, cut: Boolean) =
                kept.toString(Charsets.UTF_8) + if (cut) "\n… cut off after $MAX_KEPT_MB MB\n" else ""
            return Result(outTail?.text() ?: text(out, outCut), errTail?.text() ?: text(err, errCut), exit,
                outCut || errCut || outTail?.cut == true || errTail?.cut == true)
        }

        private class OutputTail {
            private val bytes = ByteArray(MAX_SHOWN * 4) // Room for the displayed characters even with multibyte UTF-8.
            private var next = 0
            private var size = 0
            var cut = false
                private set

            fun append(data: ByteArray, offset: Int, size: Int) {
                val kept = minOf(size, bytes.size)
                val start = offset + size - kept
                val toEnd = minOf(kept, bytes.size - next)
                data.copyInto(bytes, next, start, start + toEnd)
                data.copyInto(bytes, 0, start + toEnd, start + kept)
                next = (next + kept) % bytes.size
                cut = cut || size > bytes.size - this.size
                this.size = minOf(this.size + kept, bytes.size)
            }

            fun text(): String {
                if (!cut) return String(bytes, 0, size, Charsets.UTF_8)
                val ordered = ByteArray(size)
                bytes.copyInto(ordered, 0, next)
                bytes.copyInto(ordered, size - next, 0, next)
                var start = 0
                while (start < size && (ordered[start].toInt() and 0xc0) == 0x80) start++
                return "… earlier output omitted\n" + String(ordered, start, size - start, Charsets.UTF_8)
            }
        }

        /** What the command has printed so far. */
        fun out(): String = out.toString(Charsets.UTF_8)

        private companion object {
            const val STDOUT = 1
            const val STDERR = 2
            const val EXIT = 3
            const val NEWLINE = '\n'.code.toByte()
            const val MAX_LINE = 64 * 1024
            const val MAX_KEPT_MB = 4 // The settings' list and the properties' are each under 1 MB
            const val MAX_KEPT = MAX_KEPT_MB * 1024 * 1024
        }
    }

    companion object {
        const val A_CNXN = 0x4e584e43
        const val A_OPEN = 0x4e45504f
        const val A_OKAY = 0x59414b4f
        const val A_CLSE = 0x45534c43
        const val A_WRTE = 0x45545257
        const val A_STLS = 0x534c5453
        private const val A_VERSION = 0x01000001
        private const val A_STLS_VERSION = 0x01000000
        private const val MAX_PAYLOAD = 1024 * 1024
        private const val CLOSE_STDIN: Byte = 4 // Shell protocol v2's kIdCloseStdin

        // A command may run long with nothing to say, as Compile apps after a system update: past 10 minutes.
        private const val QUIET_MS = 30 * 60_000

        /**
         * Connects to adbd's port of Wireless debugging; throws if adbd doesn't let the key in. [opened] has the socket
         * first, to close from elsewhere, which ends the connection however far it got.
         */
        fun connect(port: Int, key: AdbKey, opened: ((Closeable) -> Unit)? = null): Adb {
            val plain = Socket()
            try {
                opened?.invoke(plain)
                plain.connect(InetSocketAddress(LOCALHOST, port), 5_000)
                plain.soTimeout = 10_000
                val plainIn = DataInputStream(plain.inputStream) // Unbuffered: TLS takes over right after STLS.
                send(plain.outputStream, A_CNXN, A_VERSION, MAX_PAYLOAD, "host::features=shell_v2".toByteArray())
                val stls = receive(plainIn)
                if (stls.command != A_STLS) throw IOException("adbd answered ${name(stls.command)}, not STLS")
                send(plain.outputStream, A_STLS, A_STLS_VERSION, 0, ByteArray(0))
                val socket = key.tls().socketFactory.createSocket(plain, LOCALHOST, port, true) as SSLSocket
                socket.enabledProtocols = arrayOf("TLSv1.3")
                socket.startHandshake()
                val adb = Adb(socket)
                // adbd checks the key after the handshake, TLS 1.3's side of it done: to a key it doesn't know it sends
                // the alert certificate_unknown, which arrives here as an SSLException that names it (BoringSSL's
                // SSLV3_ALERT_CERTIFICATE_UNKNOWN; seen on Android 16 and 17). A connection that drops comes as a
                // SocketException (reset) or EOFException (closed), and a TLS failure other than a certificate alert
                // isn't the key's ([refusal]): neither is a refusal, and the pairing stays.
                val cnxn = try {
                    receive(adb.input)
                } catch (e: SSLException) {
                    throw if (refusal(e)) Refused(e) else e
                }
                if (cnxn.command != A_CNXN) throw IOException("adbd answered ${name(cnxn.command)}, not CNXN")
                socket.soTimeout = QUIET_MS
                return adb
            } catch (e: Exception) {
                plain.close()
                throw e
            }
        }

        /** A packet's 24-byte header, little-endian: command, the arguments, size, byte sum and command xor ~0. */
        fun send(output: OutputStream, command: Int, arg0: Int, arg1: Int, data: ByteArray = ByteArray(0)) {
            val packet = ByteBuffer.allocate(24 + data.size).order(ByteOrder.LITTLE_ENDIAN)
                .putInt(command).putInt(arg0).putInt(arg1).putInt(data.size).putInt(data.sumOf { it.toInt() and 0xff })
                .putInt(command.inv()).put(data)
            output.write(packet.array())
            output.flush()
        }

        fun receive(input: DataInputStream): Packet {
            val header = ByteArray(24).also(input::readFully)
            val fields = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val command = fields.int
            val arg0 = fields.int
            val arg1 = fields.int
            val size = fields.int
            fields.int // The byte sum, which adbd leaves 0 since A_VERSION 0x01000001.
            if (fields.int != command.inv()) throw IOException("Not an adb packet")
            if (size !in 0..MAX_PAYLOAD) throw IOException("adb packet of $size bytes")
            return Packet(command, arg0, arg1, ByteArray(size).also(input::readFully))
        }

        private fun name(command: Int) =
            String(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(command).array(), Charsets.US_ASCII)
    }
}
