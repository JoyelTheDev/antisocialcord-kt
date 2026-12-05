package night.milkyway.antisocialcord.internal.ipc

internal abstract class IpcChannel : AutoCloseable {
    abstract fun readFully(buffer: ByteArray, length: Int)

    abstract fun write(data: ByteArray)
}
