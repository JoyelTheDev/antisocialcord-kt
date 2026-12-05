package night.milkyway.antisocialcord.internal.ipc

import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class IpcFrame(val opcode: Int, val payload: String) {
    companion object {
        const val HANDSHAKE = 0
        const val FRAME = 1
        const val CLOSE = 2
        const val PING = 3
        const val PONG = 4

        private const val HEADER_SIZE = 8
        private const val MAX_PAYLOAD_SIZE = 1 shl 20

        fun write(channel: IpcChannel, opcode: Int, payload: String) {
            val body = payload.toByteArray(Charsets.UTF_8)
            val buffer = ByteBuffer.allocate(HEADER_SIZE + body.size).order(ByteOrder.LITTLE_ENDIAN)
            buffer.putInt(opcode)
            buffer.putInt(body.size)
            buffer.put(body)
            channel.write(buffer.array())
        }

        fun read(channel: IpcChannel): IpcFrame {
            val header = ByteArray(HEADER_SIZE)
            channel.readFully(header, HEADER_SIZE)

            val headerBuffer = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val opcode = headerBuffer.getInt()
            val length = headerBuffer.getInt()
            if (length < 0 || length > MAX_PAYLOAD_SIZE) {
                throw IOException("Invalid IPC frame length: $length")
            }

            val body = ByteArray(length)
            channel.readFully(body, length)
            return IpcFrame(opcode, String(body, Charsets.UTF_8))
        }
    }
}
