package night.milkyway.antisocialcord.internal.ipc

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.UnixDomainSocketAddress
import java.nio.channels.SocketChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.Paths

internal object IpcChannels {
    private const val MAX_ENDPOINTS = 10
    private const val ENDPOINT_NAME = "discord-ipc-"
    private const val WINDOWS_PIPE_PREFIX = "\\\\.\\pipe\\"

    private val isWindows = System.getProperty("os.name", "").lowercase().startsWith("windows")

    fun isAvailable(): Boolean {
        return if (isWindows) {
            (0 until MAX_ENDPOINTS).any { File("$WINDOWS_PIPE_PREFIX$ENDPOINT_NAME$it").exists() }
        } else {
            unixEndpoints().any { Files.exists(it) }
        }
    }

    fun open(): IpcChannel? = if (isWindows) openWindows() else openUnix()

    private fun openWindows(): IpcChannel? {
        for (index in 0 until MAX_ENDPOINTS) {
            try {
                val pipe = RandomAccessFile("$WINDOWS_PIPE_PREFIX$ENDPOINT_NAME$index", "rw")
                return WindowsIpcChannel(pipe)
            } catch (e: IOException) {
                continue
            }
        }
        return null
    }

    private fun openUnix(): IpcChannel? {
        for (path in unixEndpoints()) {
            if (!Files.exists(path)) continue
            try {
                val socket = SocketChannel.open(UnixDomainSocketAddress.of(path))
                return UnixIpcChannel(socket)
            } catch (e: IOException) {
                continue
            }
        }
        return null
    }

    private fun unixEndpoints(): List<Path> {
        val roots = listOf("XDG_RUNTIME_DIR", "TMPDIR", "TMP", "TEMP")
            .mapNotNull { System.getenv(it) }
            .filter { it.isNotBlank() } + "/tmp"

        val directories = roots.flatMap { root ->
            listOf(
                Paths.get(root),
                Paths.get(root, "app", "com.discordapp.Discord"),
                Paths.get(root, "snap.discord")
            )
        }.distinct()

        return directories.flatMap { directory ->
            (0 until MAX_ENDPOINTS).map { directory.resolve("$ENDPOINT_NAME$it") }
        }
    }
}
