package night.milkyway.antisocialcord.internal.ipc

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.EOFException
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class IpcFrameTest {
    private class MemoryChannel(private val input: ByteArray = ByteArray(0)) : IpcChannel() {
        val written = ByteArrayOutputStream()
        private var position = 0

        override fun readFully(buffer: ByteArray, length: Int) {
            if (position + length > input.size) throw EOFException()
            System.arraycopy(input, position, buffer, 0, length)
            position += length
        }

        override fun write(data: ByteArray) {
            written.write(data)
        }

        override fun close() {}
    }

    @Test
    fun roundTripsFrame() {
        val out = MemoryChannel()
        IpcFrame.write(out, IpcFrame.FRAME, """{"a":1}""")

        val frame = IpcFrame.read(MemoryChannel(out.written.toByteArray()))

        assertEquals(IpcFrame.FRAME, frame.opcode)
        assertEquals("""{"a":1}""", frame.payload)
    }

    @Test
    fun writesLittleEndianHeader() {
        val out = MemoryChannel()
        IpcFrame.write(out, IpcFrame.FRAME, """{"a":1}""")
        val bytes = out.written.toByteArray()

        assertEquals(15, bytes.size)
        assertEquals(1, bytes[0].toInt())
        assertEquals(0, bytes[1].toInt())
        assertEquals(7, bytes[4].toInt())
        assertEquals(0, bytes[5].toInt())
    }

    @Test(expected = IOException::class)
    fun rejectsOversizedLength() {
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(IpcFrame.FRAME)
            .putInt(Int.MAX_VALUE)
            .array()

        IpcFrame.read(MemoryChannel(header))
    }
}
