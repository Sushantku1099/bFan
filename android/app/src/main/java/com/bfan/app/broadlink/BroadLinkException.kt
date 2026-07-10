package com.bfan.app.broadlink

/**
 * bFan MVP error type.
 *
 * Carries a stable [code] so the React/JS layer and any telemetry can present a
 * human-readable message. Negative 4-digit codes (-1, -3, -7, -4000, ...) are
 * the ones BroadLink's own firmware/cloud reports; the -1000 range are
 * bFan-local transport/flow errors raised by the local-protocol adapter.
 */
class BroadLinkException(val code: Int, message: String) : Exception(message) {
    companion object {
        const val ERR_NOT_INITIALIZED = -1001
        const val ERR_NO_DEVICE = -1002
        const val ERR_DISCOVERY = -1003
        const val ERR_AUTH = -1004
        const val ERR_LEARN_TIMEOUT = -1005
        const val ERR_LEARN_FAILED = -1006
        const val ERR_SEND = -1007
        const val ERR_TRANSPORT = -1008
        const val ERR_NOT_SUPPORTED = -1009
        const val ERR_PROVISION = -1010
        const val ERR_PROVISION_AP_NOT_FOUND = -1011
        const val ERR_PROVISION_SEND = -1012
        const val ERR_NO_COMMAND = -1013

        /** BroadLink firmware/cloud error code -> short human message (best effort). */
        fun messageFor(code: Int): String = when (code) {
            -1 -> "Auth/control-key rejected by device."
            -3 -> "Device is offline (powered off or wrong network)."
            -7 -> "Control key expired; re-pair the device."
            -4000 -> "Network timeout (phone + RM on same 2.4 GHz Wi-Fi?)."
            -4012 -> "Device control-ID error; re-pair the device."
            -4020 -> "Script/session resolution error."
            -4023 -> "Device or account blocked."
            -4024 -> "Too-frequent operation; wait a moment and retry."
            -4025 -> "Local-only mode limitation."
            else -> ""
        }
    }
}
