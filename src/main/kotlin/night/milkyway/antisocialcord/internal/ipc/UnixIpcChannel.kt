package night.milkyway.antisocialcord.internal.ipc

import java.io.EOFException
import java.nio.ByteBuffer
import java.nio.channels.SocketChannel

internal class UnixIpcChannel(private val socket: SocketChannel) : IpcChannel() {
    private val writeLock = Any()

    override fun readFully(buffer: ByteArray, length: Int) {
        val target = ByteBuffer.wrap(buffer, 0, length)
        while (target.hasRemaining()) {
            if (socket.read(target) < 0) {
                throw EOFException("IPC socket closed")
            }
        }
    }

    override fun write(data: ByteArray) {
        synchronized(writeLock) {
            val source = ByteBuffer.wrap(data)
            while (source.hasRemaining()) {
                socket.write(source)
            }
        }
    }

    override fun close() {
        socket.close()
    }
}
