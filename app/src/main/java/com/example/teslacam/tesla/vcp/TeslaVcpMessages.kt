package com.example.teslacam.tesla.vcp

/**
 * 테슬라 Vehicle Command Protocol 메시지 정의(필드 번호·열거형 값).
 *
 * `github.com/teslamotors/vehicle-command` (커밋 c5bdbc3)의 `pkg/protocol/protobuf` 원본과 1:1로 맞춘
 * 값이다: `universal_message.proto`, `signatures.proto`, `vcsec.proto`, `errors.proto`.
 */
object VcpDomain {
    const val BROADCAST = 0
    const val VEHICLE_SECURITY = 2
    const val INFOTAINMENT = 3
}

object VcpFlags {
    const val FLAG_USER_COMMAND = 0
    const val FLAG_ENCRYPT_RESPONSE = 1

    /** Go 클라이언트의 기본값: `1 << FLAG_ENCRYPT_RESPONSE`. */
    const val DEFAULT = 1 shl FLAG_ENCRYPT_RESPONSE
}

/** `Signatures.SignatureType`. */
object VcpSignatureTypes {
    const val AES_GCM = 0
    const val AES_GCM_PERSONALIZED = 5
    const val HMAC = 6
    const val HMAC_PERSONALIZED = 8
    const val AES_GCM_RESPONSE = 9
    const val AES_GCM_DETACHED = 10
}

/** `Signatures.Tag` — 메타데이터 TLV 태그. */
object VcpTags {
    const val SIGNATURE_TYPE = 0
    const val DOMAIN = 1
    const val PERSONALIZATION = 2
    const val EPOCH = 3
    const val EXPIRES_AT = 4
    const val COUNTER = 5
    const val CHALLENGE = 6
    const val FLAGS = 7
    const val REQUEST_HASH = 8
    const val FAULT = 9
    const val COMMAND_PREFIX = 10
    const val END = 255
}

/** `UniversalMessage.MessageFault_E`. */
object VcpFault {
    const val NONE = 0
    const val BUSY = 1
    const val TIMEOUT = 2
    const val UNKNOWN_KEY_ID = 3
    const val INACTIVE_KEY = 4
    const val INVALID_SIGNATURE = 5
    const val INVALID_TOKEN_OR_COUNTER = 6
    const val INSUFFICIENT_PRIVILEGES = 7
    const val INVALID_DOMAINS = 8
    const val INVALID_COMMAND = 9
    const val DECODING = 10
    const val INTERNAL = 11
    const val WRONG_PERSONALIZATION = 12
    const val BAD_PARAMETER = 13
    const val KEYCHAIN_IS_FULL = 14
    const val INCORRECT_EPOCH = 15
    const val IV_INCORRECT_LENGTH = 16
    const val TIME_EXPIRED = 17
    const val NOT_PROVISIONED_WITH_IDENTITY = 18
    const val COULD_NOT_HASH_METADATA = 19
    const val TIME_TO_LIVE_TOO_LONG = 20
    const val REMOTE_ACCESS_DISABLED = 21
    const val REMOTE_SERVICE_ACCESS_DISABLED = 22
    const val COMMAND_REQUIRES_ACCOUNT_CREDENTIALS = 23
    const val REQUEST_MTU_EXCEEDED = 24
    const val RESPONSE_MTU_EXCEEDED = 25
    const val REPEATED_COUNTER = 26
    const val INVALID_KEY_HANDLE = 27
    const val REQUIRES_RESPONSE_ENCRYPTION = 28

    /**
     * 세션을 새로 핸드셰이크하면 해결될 수 있는 오류 (`pkg/protocol/error.go`의 retriableErrors 중
     * 세션 동기화 계열). 서명·카운터·에포크·만료가 어긋났을 때 차량이 돌려준다.
     */
    val RESYNC_FAULTS: Set<Int> = setOf(
        INVALID_SIGNATURE,
        INVALID_TOKEN_OR_COUNTER,
        BAD_PARAMETER,
        INCORRECT_EPOCH,
        TIME_EXPIRED,
        TIME_TO_LIVE_TOO_LONG
    )
}

object VcpOperationStatus {
    const val OK = 0
    const val WAIT = 1
    const val ERROR = 2
}

/** VCSEC(`vcsec.proto`, `errors.proto`) 상수. */
object VcpVcsec {
    const val RKE_ACTION_UNLOCK = 0
    const val RKE_ACTION_LOCK = 1
    const val RKE_ACTION_REMOTE_DRIVE = 20
    const val RKE_ACTION_AUTO_SECURE_VEHICLE = 29
    const val RKE_ACTION_WAKE_VEHICLE = 30

    const val CLOSURE_MOVE_TYPE_NONE = 0
    const val CLOSURE_MOVE_TYPE_MOVE = 1
    const val CLOSURE_MOVE_TYPE_STOP = 2
    const val CLOSURE_MOVE_TYPE_OPEN = 3
    const val CLOSURE_MOVE_TYPE_CLOSE = 4

    const val SESSION_INFO_STATUS_OK = 0
    const val SESSION_INFO_STATUS_KEY_NOT_ON_WHITELIST = 1

    /** `VCSEC.SignedMessage_information_E` — CommandStatus 안의 앱 계층 서명 오류. */
    const val SIGNED_MESSAGE_INFORMATION_NONE = 0
    const val SIGNED_MESSAGE_INFORMATION_FAULT_UNKNOWN = 1
    const val SIGNED_MESSAGE_INFORMATION_FAULT_NOT_ON_WHITELIST = 2
    const val SIGNED_MESSAGE_INFORMATION_FAULT_INVALID_TOKEN = 4
    const val SIGNED_MESSAGE_INFORMATION_FAULT_TOKEN_AND_COUNTER_INVALID = 5
    const val SIGNED_MESSAGE_INFORMATION_FAULT_AES_DECRYPT_AUTH = 6
    const val SIGNED_MESSAGE_INFORMATION_FAULT_ECDSA_INPUT = 7
    const val SIGNED_MESSAGE_INFORMATION_FAULT_ECDSA_SIGNATURE = 8
    const val SIGNED_MESSAGE_INFORMATION_FAULT_INCORRECT_EPOCH = 15
    const val SIGNED_MESSAGE_INFORMATION_FAULT_IV_INCORRECT_LENGTH = 16
    const val SIGNED_MESSAGE_INFORMATION_FAULT_TIME_EXPIRED = 17

    /** 앱 계층 서명 오류 중 세션을 새로 잡으면 해결될 수 있는 값. */
    val RESYNC_INFORMATION: Set<Int> = setOf(
        SIGNED_MESSAGE_INFORMATION_FAULT_INVALID_TOKEN,
        SIGNED_MESSAGE_INFORMATION_FAULT_TOKEN_AND_COUNTER_INVALID,
        SIGNED_MESSAGE_INFORMATION_FAULT_AES_DECRYPT_AUTH,
        SIGNED_MESSAGE_INFORMATION_FAULT_INCORRECT_EPOCH,
        SIGNED_MESSAGE_INFORMATION_FAULT_TIME_EXPIRED
    )

    /** `Errors.GenericError_E` — `FromVCSECMessage.nominalError`. */
    const val GENERICERROR_NONE = 0
    const val GENERICERROR_UNKNOWN = 1
    const val GENERICERROR_CLOSURES_OPEN = 2
    const val GENERICERROR_ALREADY_ON = 3
    const val GENERICERROR_DISABLED_FOR_USER_COMMAND = 4
    const val GENERICERROR_VEHICLE_NOT_IN_PARK = 5
    const val GENERICERROR_UNAUTHORIZED = 6
    const val GENERICERROR_NOT_ALLOWED_OVER_TRANSPORT = 7
}

/** 앱이 직접 서명해 보내는 VCSEC 명령 5종. */
enum class VcpVcsecCommand {
    DOOR_UNLOCK,
    DOOR_LOCK,
    TRUNK_OPEN,
    TRUNK_CLOSE,
    FRUNK_OPEN;

    /**
     * 공식 `tesla-control` 명령과 같은 매핑을 쓴다 (`pkg/vehicle/actions.go`, `security.go`).
     * - `unlock` → UnsignedMessage.RKEAction = RKE_ACTION_UNLOCK(0)
     * - `lock` → UnsignedMessage.RKEAction = RKE_ACTION_LOCK(1)
     * - `trunk-open` → ClosureMoveRequest.rearTrunk = CLOSURE_MOVE_TYPE_MOVE(1)
     * - `trunk-close` → ClosureMoveRequest.rearTrunk = CLOSURE_MOVE_TYPE_CLOSE(4)
     * - `frunk-open` → ClosureMoveRequest.frontTrunk = CLOSURE_MOVE_TYPE_MOVE(1)
     */
    fun payload(): ByteArray = when (this) {
        DOOR_UNLOCK -> VcpMessages.unsignedRkeAction(VcpVcsec.RKE_ACTION_UNLOCK)
        DOOR_LOCK -> VcpMessages.unsignedRkeAction(VcpVcsec.RKE_ACTION_LOCK)
        TRUNK_OPEN -> VcpMessages.unsignedClosureMove(rearTrunk = VcpVcsec.CLOSURE_MOVE_TYPE_MOVE)
        TRUNK_CLOSE -> VcpMessages.unsignedClosureMove(rearTrunk = VcpVcsec.CLOSURE_MOVE_TYPE_CLOSE)
        FRUNK_OPEN -> VcpMessages.unsignedClosureMove(frontTrunk = VcpVcsec.CLOSURE_MOVE_TYPE_MOVE)
    }
}

data class VcpHmacPersonalized(
    val epoch: ByteArray,
    val counter: Int,
    val expiresAt: Long,
    val tag: ByteArray
)

data class VcpAesGcmPersonalized(
    val epoch: ByteArray,
    val nonce: ByteArray,
    val counter: Int,
    val expiresAt: Long,
    val tag: ByteArray
)

data class VcpAesGcmDetached(
    val nonce: ByteArray,
    val counter: Int,
    val expiresAt: Long,
    val tag: ByteArray,
    val prefix: ByteArray
)

data class VcpAesGcmResponse(
    val nonce: ByteArray,
    val counter: Int,
    val tag: ByteArray
)

/** `Signatures.SignatureData`. */
data class VcpSignatureData(
    val signerPublicKey: ByteArray? = null,
    val sessionInfoTag: ByteArray? = null,
    val hmacPersonalized: VcpHmacPersonalized? = null,
    val aesGcmPersonalized: VcpAesGcmPersonalized? = null,
    val aesGcmDetached: VcpAesGcmDetached? = null,
    val aesGcmResponse: VcpAesGcmResponse? = null
)

/** `Signatures.SessionInfo`. */
data class VcpSessionInfo(
    val counter: Int,
    val publicKey: ByteArray,
    val epoch: ByteArray,
    val clockTime: Long,
    val status: Int,
    val handle: Int,
    val flags: Int,
    val rawBytes: ByteArray
)

data class VcpMessageStatus(
    val operationStatus: Int = VcpOperationStatus.OK,
    val fault: Int = VcpFault.NONE
)

data class VcpDestination(val domain: Int? = null, val routingAddress: ByteArray? = null)

/** `UniversalMessage.RoutableMessage`. */
data class VcpRoutableMessage(
    val toDestination: VcpDestination? = null,
    val fromDestination: VcpDestination? = null,
    val payload: ByteArray? = null,
    val sessionInfoRequestPublicKey: ByteArray? = null,
    val sessionInfoRequestChallenge: ByteArray? = null,
    val sessionInfo: ByteArray? = null,
    val signatureData: VcpSignatureData? = null,
    val signedMessageStatus: VcpMessageStatus = VcpMessageStatus(),
    val requestUuid: ByteArray? = null,
    val uuid: ByteArray? = null,
    val flags: Int = 0
) {
    val toDomain: Int? get() = toDestination?.domain
    val fromDomain: Int? get() = fromDestination?.domain
}

/** `VCSEC.FromVCSECMessage` 중 앱이 보는 필드. */
data class VcpVcsecStatus(
    val commandOperationStatus: Int? = null,
    val signedMessageInformation: Int? = null,
    val nominalErrorCode: Int? = null
)

object VcpMessages {

    // ---------------------------------------------------------------------
    // 인코딩
    // ---------------------------------------------------------------------

    /** 인증 없는 핸드셰이크 요청 `RoutableMessage`(session_info_request). */
    fun sessionInfoRequest(
        publicKey: ByteArray,
        uuid: ByteArray,
        routingAddress: ByteArray,
        domain: Int = VcpDomain.VEHICLE_SECURITY
    ): ByteArray {
        val to = destination(domain = domain)
        val from = ProtoWriter().apply { bytes(2, routingAddress) }.toByteArray()
        val request = ProtoWriter().apply { bytes(1, publicKey) }.toByteArray()
        val out = ProtoWriter()
        out.message(6, to)
        out.message(7, from)
        out.message(14, request)
        out.bytes(51, uuid)
        return out.toByteArray()
    }

    fun destination(domain: Int? = null, routingAddress: ByteArray? = null): ByteArray {
        val w = ProtoWriter()
        if (domain != null) w.enumValue(1, domain)
        if (routingAddress != null) w.bytes(2, routingAddress)
        return w.toByteArray()
    }

    /** 서명 데이터를 포함한 명령 `RoutableMessage`(필드 번호 오름차순: 6, 7, 10, 13, 51, 52). */
    fun routableCommand(
        toDomain: Int,
        payload: ByteArray,
        routingAddress: ByteArray,
        signatureData: ByteArray,
        uuid: ByteArray,
        flags: Int
    ): ByteArray {
        val out = ProtoWriter()
        out.message(6, destination(domain = toDomain))
        out.message(7, ProtoWriter().apply { bytes(2, routingAddress) }.toByteArray())
        out.bytes(10, payload)
        out.message(13, signatureData)
        out.bytes(51, uuid)
        if (flags != 0) out.uint32(52, flags)
        return out.toByteArray()
    }

    /** `VCSEC.UnsignedMessage { RKEAction = action }`. RKEAction=0(UNLOCK)도 oneof라 반드시 기록한다. */
    fun unsignedRkeAction(action: Int): ByteArray =
        ProtoWriter().apply { enumValue(2, action) }.toByteArray()

    /** `VCSEC.UnsignedMessage { closureMoveRequest { rearTrunk / frontTrunk } }`. */
    fun unsignedClosureMove(rearTrunk: Int? = null, frontTrunk: Int? = null): ByteArray {
        val closure = ProtoWriter()
        if (rearTrunk != null) closure.enumValue(5, rearTrunk)
        if (frontTrunk != null) closure.enumValue(6, frontTrunk)
        return ProtoWriter().apply { message(4, closure.toByteArray()) }.toByteArray()
    }

    // ---------------------------------------------------------------------
    // 디코딩
    // ---------------------------------------------------------------------

    fun parseDestination(bytes: ByteArray): VcpDestination {
        val fields = ProtoReader.parse(bytes)
        return VcpDestination(
            domain = ProtoReader.firstUint32(fields, 1),
            routingAddress = ProtoReader.firstBytes(fields, 2)
        )
    }

    fun parseMessageStatus(bytes: ByteArray): VcpMessageStatus {
        val fields = ProtoReader.parse(bytes)
        return VcpMessageStatus(
            operationStatus = ProtoReader.firstUint32(fields, 1) ?: VcpOperationStatus.OK,
            fault = ProtoReader.firstUint32(fields, 2) ?: VcpFault.NONE
        )
    }

    fun parseSessionInfo(bytes: ByteArray): VcpSessionInfo {
        val fields = ProtoReader.parse(bytes)
        return VcpSessionInfo(
            counter = ProtoReader.firstUint32(fields, 1) ?: 0,
            publicKey = ProtoReader.firstBytes(fields, 2) ?: ByteArray(0),
            epoch = ProtoReader.firstBytes(fields, 3) ?: ByteArray(0),
            clockTime = ProtoReader.firstFixed32(fields, 4) ?: 0L,
            status = ProtoReader.firstUint32(fields, 5) ?: VcpVcsec.SESSION_INFO_STATUS_OK,
            handle = ProtoReader.firstUint32(fields, 6) ?: 0,
            flags = ProtoReader.firstUint32(fields, 7) ?: 0,
            rawBytes = bytes
        )
    }

    fun parseSignatureData(bytes: ByteArray): VcpSignatureData {
        val fields = ProtoReader.parse(bytes)
        val identity = ProtoReader.firstBytes(fields, 1)?.let { ProtoReader.parse(it) }
        val signerPublicKey = identity?.let { ProtoReader.firstBytes(it, 1) }
        val sessionInfoTag = ProtoReader.firstBytes(fields, 6)
            ?.let { ProtoReader.parse(it) }
            ?.let { ProtoReader.firstBytes(it, 1) }
        val hmacPersonalized = ProtoReader.firstBytes(fields, 8)?.let { raw ->
            val f = ProtoReader.parse(raw)
            VcpHmacPersonalized(
                epoch = ProtoReader.firstBytes(f, 1) ?: ByteArray(0),
                counter = ProtoReader.firstUint32(f, 2) ?: 0,
                expiresAt = ProtoReader.firstFixed32(f, 3) ?: 0L,
                tag = ProtoReader.firstBytes(f, 4) ?: ByteArray(0)
            )
        }
        val aesGcmPersonalized = ProtoReader.firstBytes(fields, 5)?.let { raw ->
            val f = ProtoReader.parse(raw)
            VcpAesGcmPersonalized(
                epoch = ProtoReader.firstBytes(f, 1) ?: ByteArray(0),
                nonce = ProtoReader.firstBytes(f, 2) ?: ByteArray(0),
                counter = ProtoReader.firstUint32(f, 3) ?: 0,
                expiresAt = ProtoReader.firstFixed32(f, 4) ?: 0L,
                tag = ProtoReader.firstBytes(f, 5) ?: ByteArray(0)
            )
        }
        val aesGcmDetached = ProtoReader.firstBytes(fields, 10)?.let { raw ->
            val f = ProtoReader.parse(raw)
            VcpAesGcmDetached(
                nonce = ProtoReader.firstBytes(f, 1) ?: ByteArray(0),
                counter = ProtoReader.firstUint32(f, 2) ?: 0,
                expiresAt = ProtoReader.firstFixed32(f, 3) ?: 0L,
                tag = ProtoReader.firstBytes(f, 4) ?: ByteArray(0),
                prefix = ProtoReader.firstBytes(f, 5) ?: ByteArray(0)
            )
        }
        val aesGcmResponse = ProtoReader.firstBytes(fields, 9)?.let { raw ->
            val f = ProtoReader.parse(raw)
            VcpAesGcmResponse(
                nonce = ProtoReader.firstBytes(f, 1) ?: ByteArray(0),
                counter = ProtoReader.firstUint32(f, 2) ?: 0,
                tag = ProtoReader.firstBytes(f, 3) ?: ByteArray(0)
            )
        }
        return VcpSignatureData(
            signerPublicKey = signerPublicKey,
            sessionInfoTag = sessionInfoTag,
            hmacPersonalized = hmacPersonalized,
            aesGcmPersonalized = aesGcmPersonalized,
            aesGcmDetached = aesGcmDetached,
            aesGcmResponse = aesGcmResponse
        )
    }

    fun parseRoutableMessage(bytes: ByteArray): VcpRoutableMessage {
        val fields = ProtoReader.parse(bytes)
        val sessionInfoRequest = ProtoReader.firstBytes(fields, 14)?.let { ProtoReader.parse(it) }
        return VcpRoutableMessage(
            toDestination = ProtoReader.firstBytes(fields, 6)?.let { parseDestination(it) },
            fromDestination = ProtoReader.firstBytes(fields, 7)?.let { parseDestination(it) },
            payload = ProtoReader.firstBytes(fields, 10),
            sessionInfoRequestPublicKey = sessionInfoRequest?.let { ProtoReader.firstBytes(it, 1) },
            sessionInfoRequestChallenge = sessionInfoRequest?.let { ProtoReader.firstBytes(it, 2) },
            sessionInfo = ProtoReader.firstBytes(fields, 15),
            signatureData = ProtoReader.firstBytes(fields, 13)?.let { parseSignatureData(it) },
            signedMessageStatus = ProtoReader.firstBytes(fields, 12)?.let { parseMessageStatus(it) } ?: VcpMessageStatus(),
            requestUuid = ProtoReader.firstBytes(fields, 50),
            uuid = ProtoReader.firstBytes(fields, 51),
            flags = ProtoReader.firstUint32(fields, 52) ?: 0
        )
    }

    /**
     * `VCSEC.FromVCSECMessage`:
     * - field 4 commandStatus { field 1 operationStatus, field 2 signedMessageStatus { field 2 signedMessageInformation } }
     * - field 46 nominalError { field 1 genericError }
     * 모르는 필드(vehicleStatus 등)는 그냥 지나간다.
     */
    fun parseVcsecResponse(payload: ByteArray): VcpVcsecStatus {
        val fields = ProtoReader.parse(payload)
        val commandStatus = ProtoReader.firstBytes(fields, 4)?.let { ProtoReader.parse(it) }
        val signedStatus = commandStatus?.let { ProtoReader.firstBytes(it, 2) }?.let { ProtoReader.parse(it) }
        val nominalError = ProtoReader.firstBytes(fields, 46)
            ?.let { ProtoReader.parse(it) }
            ?.let { ProtoReader.firstUint32(it, 1) }
        return VcpVcsecStatus(
            commandOperationStatus = commandStatus?.let { ProtoReader.firstUint32(it, 1) },
            signedMessageInformation = signedStatus?.let { ProtoReader.firstUint32(it, 2) },
            nominalErrorCode = nominalError
        )
    }
}
