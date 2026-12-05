package night.milkyway.antisocialcord.internal

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.ClassDiscriminatorMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import night.milkyway.antisocialcord.api.AbstractRpcEventHandler
import night.milkyway.antisocialcord.internal.ipc.IpcChannel
import night.milkyway.antisocialcord.internal.ipc.IpcChannels
import night.milkyway.antisocialcord.internal.ipc.IpcFrame
import night.milkyway.antisocialcord.internal.utils.FrameQueue
import night.milkyway.antisocialcord.internal.utils.SocialSdkConsts
import night.milkyway.antisocialcord.model.ActivityArguments
import night.milkyway.antisocialcord.model.RpcCommand
import night.milkyway.antisocialcord.model.RpcError
import night.milkyway.antisocialcord.model.RpcEvent
import night.milkyway.antisocialcord.model.RpcPayload
import night.milkyway.antisocialcord.model.exception.GenericSdkException
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.TimeUnit
import java.util.logging.Level
import java.util.logging.Logger

internal open class RpcInternalClient(
    private val listeners: List<AbstractRpcEventHandler>,
    channelCapacity: Int = 50,
) : AbstractRpcEventHandler() {
    private enum class RpcStateConnection {
        Connected,
        Disconnected
    }

    companion object {
        private val logger: Logger = Logger.getLogger("antisocialcord")
        private const val PROTOCOL_VERSION = 1

        @OptIn(ExperimentalSerializationApi::class)
        private val json = Json {
            encodeDefaults = true
            ignoreUnknownKeys = true
            classDiscriminatorMode = ClassDiscriminatorMode.NONE
        }
    }

    @Volatile
    private var connectionState: RpcStateConnection = RpcStateConnection.Disconnected

    @Volatile
    private var readyFlag: Boolean = false

    @Volatile
    private var channel: IpcChannel? = null

    @Volatile
    private var readyTimeout: ScheduledFuture<*>? = null

    private val frameQueue = FrameQueue(channelCapacity)

    private val executor = Executors.newSingleThreadScheduledExecutor { runnable ->
        Thread(runnable, "antisocialcord-worker").apply { isDaemon = true }
    }

    val isConnectionReady: Boolean
        get() = channel != null && connectionState == RpcStateConnection.Connected && readyFlag

    fun isDiscordAvailable(): Boolean = IpcChannels.isAvailable()

    @Synchronized
    fun connect(applicationId: Long) {
        if (channel != null) return

        val opened = IpcChannels.open() ?: throw GenericSdkException(
            "Could not find a running Discord client (no discord-ipc endpoint was found)",
            SocialSdkConsts.CLOSE_ABNORMAL
        )

        val handshake = buildJsonObject {
            put("v", PROTOCOL_VERSION)
            put("client_id", applicationId.toString())
        }

        try {
            IpcFrame.write(opened, IpcFrame.HANDSHAKE, handshake.toString())
        } catch (e: IOException) {
            runCatching { opened.close() }
            throw GenericSdkException(
                "Failed to send the handshake: ${e.message}",
                SocialSdkConsts.CLOSE_ABNORMAL
            )
        }

        readyFlag = false
        channel = opened
        onConnected()
        startReader(opened)
        startReadyTimeout()
    }

    private fun startReader(active: IpcChannel) {
        val thread = Thread({ readLoop(active) }, "antisocialcord-reader")
        thread.isDaemon = true
        thread.start()
    }

    private fun readLoop(active: IpcChannel) {
        try {
            while (true) {
                val frame = IpcFrame.read(active)
                if (!handleFrame(frame, active)) return
            }
        } catch (e: IOException) {
            if (channel === active) {
                logger.log(Level.WARNING, "IPC connection lost: $e")
                disconnect(SocialSdkConsts.CLOSE_ABNORMAL)
            }
        }
    }

    private fun handleFrame(frame: IpcFrame, active: IpcChannel): Boolean {
        when (frame.opcode) {
            IpcFrame.PING -> IpcFrame.write(active, IpcFrame.PONG, frame.payload)
            IpcFrame.CLOSE -> {
                handleClose(frame.payload)
                return false
            }
            IpcFrame.FRAME -> handlePayload(frame.payload)
        }
        return true
    }

    private fun handleClose(payload: String) {
        var code = SocialSdkConsts.CLOSE_ABNORMAL
        var reason: String? = null
        runCatching {
            val parsed = json.parseToJsonElement(payload).jsonObject
            code = parsed["code"]?.jsonPrimitive?.intOrNull ?: code
            reason = parsed["message"]?.jsonPrimitive?.contentOrNull
        }

        logger.log(Level.WARNING, "Connection closed ($code): $reason")
        listeners.forEach { it.onClose(code, reason) }
        disconnect(code)
    }

    private fun handlePayload(payload: String) {
        try {
            val frame = json.decodeFromString(RpcPayload.serializer(), payload)

            when (frame.command) {
                RpcCommand.DISPATCH -> onDispatch(frame)
                RpcCommand.SET_ACTIVITY -> if (frame.event == RpcEvent.ERROR) {
                    onSetActivityError(frame.data, frame.nonce)
                } else {
                    onSetActivity(frame.args, frame.event, frame.nonce)
                }
            }
        } catch (e: Exception) {
            logger.log(Level.WARNING, "Failed to handle frame: $e")
        }
    }

    private fun startReadyTimeout() {
        readyTimeout?.cancel(false)
        readyTimeout = try {
            executor.schedule(
                Runnable {
                    if (!readyFlag) {
                        logger.log(Level.WARNING, "Timed out waiting for the RPC connection to become ready")
                        disconnect(SocialSdkConsts.CLOSE_ABNORMAL)
                    }
                },
                SocialSdkConsts.RPC_READY_TIMEOUT_MS,
                TimeUnit.MILLISECONDS
            )
        } catch (e: RejectedExecutionException) {
            null
        }
    }

    private fun cancelReadyTimeout() {
        readyTimeout?.cancel(false)
        readyTimeout = null
    }

    fun disconnect() = disconnect(null)

    private fun disconnect(code: Int?) {
        val active = synchronized(this) {
            val current = channel
            channel = null
            current
        } ?: return

        cancelReadyTimeout()

        if (code == null) {
            runCatching { IpcFrame.write(active, IpcFrame.CLOSE, "{}") }
        }
        runCatching { active.close() }

        val droppedFrames = frameQueue.clear()
        onDisconnected(code)
        droppedFrames.forEach { it.onDropped?.invoke() }
    }

    fun close() {
        disconnect()
        executor.shutdownNow()
    }

    private fun sendFrame(frame: String): Boolean {
        val active = channel ?: return false
        if (!isConnectionReady) return false
        return try {
            IpcFrame.write(active, IpcFrame.FRAME, frame)
            true
        } catch (e: IOException) {
            logger.log(Level.WARNING, "Failed to send frame: $e")
            false
        }
    }

    fun sendSerializedFrame(framePayload: RpcPayload, onDropped: (() -> Unit)? = null) {
        val frame = try {
            json.encodeToString(RpcPayload.serializer(), framePayload)
        } catch (e: Exception) {
            logger.log(Level.WARNING, "Failed to serialize frame: $e")
            onDropped?.invoke()
            return
        }

        val dropped = frameQueue.add(FrameQueue.Entry(frame, onDropped))
        if (dropped != null) {
            logger.log(Level.WARNING, "Frame queue is full, dropped the oldest frame")
            dropped.onDropped?.invoke()
        }
        scheduleDrain()
    }

    private fun scheduleDrain() {
        try {
            executor.execute { frameQueue.drain(::sendFrame) }
        } catch (e: RejectedExecutionException) {
            logger.log(Level.FINE, "Worker is shut down, frames stay queued")
        }
    }

    override fun onReady(payload: RpcPayload) {
        readyFlag = true
        cancelReadyTimeout()
        listeners.forEach { it.onReady(payload) }
        scheduleDrain()
    }

    override fun onDispatch(payload: RpcPayload) {
        listeners.forEach { it.onDispatch(payload) }

        if (payload.event == RpcEvent.READY) {
            onReady(payload)
        }
    }

    override fun onSetActivity(arguments: ActivityArguments?, event: RpcEvent?, nonce: String?) {
        listeners.forEach { it.onSetActivity(arguments, event, nonce) }
    }

    override fun onSetActivityError(error: RpcError?, nonce: String?) {
        listeners.forEach { it.onSetActivityError(error, nonce) }
    }

    override fun onConnected() {
        connectionState = RpcStateConnection.Connected
        listeners.forEach { it.onConnected() }
    }

    override fun onDisconnected(code: Int?) {
        cancelReadyTimeout()
        readyFlag = false
        connectionState = RpcStateConnection.Disconnected
        listeners.forEach { it.onDisconnected(code) }
    }
}
