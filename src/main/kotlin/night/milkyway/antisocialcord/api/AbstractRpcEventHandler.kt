package night.milkyway.antisocialcord.api

import night.milkyway.antisocialcord.model.ActivityArguments
import night.milkyway.antisocialcord.model.RpcError
import night.milkyway.antisocialcord.model.RpcEvent
import night.milkyway.antisocialcord.model.RpcPayload

abstract class AbstractRpcEventHandler {
    open fun onReady(payload: RpcPayload) {}
    open fun onDispatch(payload: RpcPayload) {}

    open fun onSetActivity(arguments: ActivityArguments?, event: RpcEvent?, nonce: String?) {}

    open fun onSetActivityError(error: RpcError?, nonce: String?) {}

    open fun onConnected() {}

    open fun onClose(code: Int, reason: String?) {}

    open fun onDisconnected(code: Int? = null) {}
}