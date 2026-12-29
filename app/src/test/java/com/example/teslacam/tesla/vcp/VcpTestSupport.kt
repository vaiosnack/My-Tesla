package com.example.teslacam.tesla.vcp

internal fun hex(text: String): ByteArray {
    val clean = text.filterNot { it.isWhitespace() }
    require(clean.length % 2 == 0) { "hex length must be even" }
    return ByteArray(clean.length / 2) { i -> clean.substring(i * 2, i * 2 + 2).toInt(16).toByte() }
}

internal fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

/** 백터와 같은 시각(차량 시계 2650초)으로 세션을 만든다. */
internal const val VECTOR_NOW_MS = 1_700_000_000_000L

internal fun vectorSession(flags: Int = 0, counter: Int = 6): VcpSession = VcpSession(
    domain = VcpDomain.VEHICLE_SECURITY,
    verifierPublicKey = hex(VcpTestVectors.VEHICLE_PUBLIC_HEX),
    epoch = hex(VcpTestVectors.EPOCH_HEX),
    counter = counter,
    vehicleClockTime = 2650,
    receivedAtMillis = VECTOR_NOW_MS,
    flags = flags,
    sharedKey = hex(VcpTestVectors.SESSION_KEY_HEX)
)
