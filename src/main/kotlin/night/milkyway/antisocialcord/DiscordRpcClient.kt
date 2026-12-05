package night.milkyway.antisocialcord

import night.milkyway.antisocialcord.api.AbstractRpcEventHandler
import night.milkyway.antisocialcord.internal.RpcInternalClient
import night.milkyway.antisocialcord.internal.utils.LRUCache
import night.milkyway.antisocialcord.internal.utils.SocialSdkConsts
import night.milkyway.antisocialcord.model.Activity
import night.milkyway.antisocialcord.model.ActivityArguments
import night.milkyway.antisocialcord.model.RpcCommand
import night.milkyway.antisocialcord.model.RpcError
import night.milkyway.antisocialcord.model.RpcEvent
import night.milkyway.antisocialcord.model.RpcPayload
import night.milkyway.antisocialcord.model.exception.GenericSdkException
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

typealias Callback = (Result<Unit>) -> Unit

class DiscordRpcClient(
    lruNonceSize: Int = 100,
    channelCapacity: Int = 50
) : AutoCloseable {
    private val lruNonce = LRUCache<Callback>(lruNonceSize)

    private class NonceCallbackListener(val lruNonce: LRUCache<Callback>) : AbstractRpcEventHandler() {
        override fun onSetActivity(
            arguments: ActivityArguments?,
            event: RpcEvent?,
            nonce: String?
        ) {
            complete(nonce, Result.success(Unit))
        }

        override fun onSetActivityError(error: RpcError?, nonce: String?) {
            complete(
                nonce,
                Result.failure(
                    GenericSdkException(error?.message ?: "Failed to set activity", error?.code)
                )
            )
        }

        private fun complete(nonce: String?, result: Result<Unit>) {
            nonce ?: return
            val callback = lruNonce.get(nonce) ?: return
            lruNonce.delete(nonce)
            callback(result)
        }
    }

    private val listeners = CopyOnWriteArrayList<AbstractRpcEventHandler>()

    private val client = RpcInternalClient(listeners, channelCapacity)

    init {
        addListener(NonceCallbackListener(lruNonce))
    }

    val isConnectionReady: Boolean
        get() = client.isConnectionReady

    fun isDiscordAvailable(): Boolean = client.isDiscordAvailable()

    fun addListener(listener: AbstractRpcEventHandler) {
        listeners.add(listener)
    }

    fun removeListener(listener: AbstractRpcEventHandler) {
        listeners.remove(listener)
    }

    @Throws(GenericSdkException::class)
    fun connect(applicationId: Long) {
        client.connect(applicationId)
    }

    @Throws(GenericSdkException::class)
    fun connect(applicationId: String) {
        connect(applicationId.toLong())
    }

    fun disconnect() {
        client.disconnect()
    }

    override fun close() {
        client.close()
    }

    fun setActivity(activity: Activity?, callback: Callback? = null) {
        val nonce = UUID.randomUUID().toString()

        if (callback != null) {
            lruNonce.put(nonce, callback)
        }

        val onDropped: (() -> Unit)? = if (callback != null) {
            {
                lruNonce.delete(nonce)
                callback(
                    Result.failure(
                        GenericSdkException(
                            "Activity frame was dropped",
                            SocialSdkConsts.CLOSE_ABNORMAL
                        )
                    )
                )
            }
        } else {
            null
        }

        client.sendSerializedFrame(
            RpcPayload(
                command = RpcCommand.SET_ACTIVITY,
                nonce = nonce,
                event = null,
                args = ActivityArguments(
                    pid = ProcessHandle.current().pid().toInt(),
                    activity = activity
                )
            ),
            onDropped = onDropped
        )
    }

    fun clearActivity() = setActivity(null)
}
