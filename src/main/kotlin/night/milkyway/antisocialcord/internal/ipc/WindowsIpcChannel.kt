package night.milkyway.antisocialcord.internal.ipc

import java.io.EOFException
import java.io.InterruptedIOException
import java.io.RandomAccessFile

internal class WindowsIpcChannel(private val pipe: RandomAccessFile) : IpcChannel() {
    private val writeLock = Any()

    @Volatile
    private var closed = false

    override fun readFully(buffer: ByteArray, length: Int) {
        var offset = 0
        while (offset < length) {
            if (closed) {
                throw EOFException("IPC pipe closed")
            }
            if (pipe.length() <= 0L) {
                sleepBriefly()
                continue
            }
            val read = pipe.read(buffer, offset, length - offset)
            if (read < 0) {
                throw EOFException("IPC pipe closed")
            }
            offset += read
        }
    }

    override fun write(data: ByteArray) {
        synchronized(writeLock) {
            pipe.write(data)
        }
    }

    override fun close() {
        closed = true
        pipe.close()
    }

    private fun sleepBriefly() {
        try {
            Thread.sleep(POLL_INTERVAL_MS)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw InterruptedIOException("Interrupted while waiting for IPC data")
        }
    }

    private companion object {
        const val POLL_INTERVAL_MS = 25L
    }
}
