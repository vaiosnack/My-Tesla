package com.example.teslacam.tesla.vcp

import com.example.teslacam.tesla.TeslaApiException
import com.example.teslacam.tesla.TeslaDataParser
import java.security.SecureRandom

/** Fleet API `/api/1/vehicles/{vin}/signed_command`의 HTTP 응답(순수 값). */
data class VcpHttpResponse(
    val code: Int,
    val responseBytes: ByteArray? = null,
    val errorBody: String? = null
)

/** 온디바이스 직접 서명 명령의 결과. */
sealed class VcpCommandOutcome {
    data class Success(val vcsecStatus: VcpVcsecStatus? = null) : VcpCommandOutcome()
    data class Failure(val message: String, val fault: Int? = null) : VcpCommandOutcome()
    /** HTTP 408/503 등 — 차량이 절전 상태라 깨운 뒤 다시 보내야 한다. */
    object Asleep : VcpCommandOutcome()
}

/**
 * 도메인 하나의 핸드셰이크 세션 상태.
 *
 * - [sharedKey]: ECDH P-256 → SHA1(x)[:16] 세션 키 K
 * - [counter]: 마지막으로 사용한(또는 차량이 알려 준) 반증 카운터. 명령마다 1씩 증가한다.
 * - [receivedAtMillis] − [vehicleClockTime]초 = 차량 시계 0초에 해당하는 로컬 시각(timeZero).
 *   `expires_at = (now + lifetime − timeZero) / 1000` (초).
 */
class VcpSession(
    val domain: Int,
    val verifierPublicKey: ByteArray,
    val epoch: ByteArray,
    var counter: Int,
    val vehicleClockTime: Long,
    val receivedAtMillis: Long,
    val flags: Int,
    val sharedKey: ByteArray
) {
    val supportsDetachedEncryption: Boolean
        get() = (flags and FLAG_SUPPORTS_DETACHED_ENCRYPTION) != 0

    val timeZeroMillis: Long
        get() = receivedAtMillis - vehicleClockTime * 1000L

    fun vehicleTimeSeconds(atMillis: Long): Long =
        ((atMillis - timeZeroMillis) / 1000L).coerceAtLeast(0L)

    companion object {
        const val FLAG_SUPPORTS_DETACHED_ENCRYPTION = 1
    }
}

/** 서명·암호화를 마친 요청 한 건. */
data class VcpAuthorizedRequest(
    val bytes: ByteArray,
    /** 응답 복호화 AAD의 TAG_REQUEST_HASH — Go `authentication.RequestID`와 같다. */
    val requestId: ByteArray,
    val counter: Int,
    val expiresAt: Long,
    val signatureType: Int,
    val metadata: ByteArray,
    val tag: ByteArray
)

/**
 * 테슬라 VCP 서명기(순수 함수).
 *
 * `github.com/teslamotors/vehicle-command`의 `authentication.Signer`와 `dispatcher`가 Fleet API
 * (`connector/inet`)에 보내는 형식을 그대로 따른다:
 * - Fleet API는 명령을 들여다보고 OAuth 스코프를 검사하므로 HMAC-SHA256 인증을 쓴다.
 * - 도메인이 detached AES-GCM을 지원하면(detached 플래그) 명령 종류는 평문 prefix로 두고 파라미터만
 *   암호화한다. 이 차량의 VCSEC 세션 정보에는 detached 플래그가 없으므로(flags=0) 실제로는
 *   HMAC_PERSONALIZED 경로를 탄다.
 */
object TeslaVcpSigner {
    const val DEFAULT_LIFETIME_SECONDS = 10

    fun sessionInfoRequest(
        key: VcpEcKey,
        domain: Int,
        uuid: ByteArray,
        routingAddress: ByteArray
    ): ByteArray = VcpMessages.sessionInfoRequest(key.publicKeyUncompressed, uuid, routingAddress, domain)

    /** 핸드셰이크 응답의 `session_info_tag` 검증용 HMAC (Go `SessionInfoHMAC`). */
    fun sessionInfoTag(
        sharedKey: ByteArray,
        vin: String,
        challenge: ByteArray,
        encodedSessionInfo: ByteArray
    ): ByteArray {
        val meta = VcpMetadata()
        meta.add(VcpTags.SIGNATURE_TYPE, byteArrayOf(VcpSignatureTypes.HMAC.toByte()))
        meta.add(VcpTags.PERSONALIZATION, vin.toByteArray(Charsets.UTF_8))
        meta.add(VcpTags.CHALLENGE, challenge)
        return VcpCrypto.hmacSha256(
            VcpCrypto.subkey(sharedKey, VcpCrypto.SESSION_INFO_LABEL),
            meta.serialize(encodedSessionInfo)
        )
    }

    /**
     * 명령을 서명(또는 암호화)해 [VcpAuthorizedRequest]를 만든다. 세션 [VcpSession.counter]를 1 증가시킨다.
     *
     * @param nonce GCM 계열에 쓸 12바이트 난수. HMAC 경로에서는 쓰지 않는다.
     */
    fun buildAuthorizedCommand(
        session: VcpSession,
        key: VcpEcKey,
        vin: String,
        payload: ByteArray,
        toDomain: Int,
        flags: Int,
        nowMillis: Long,
        lifetimeSeconds: Int = DEFAULT_LIFETIME_SECONDS,
        uuid: ByteArray,
        routingAddress: ByteArray,
        nonce: ByteArray? = null
    ): VcpAuthorizedRequest {
        val counterLong = (session.counter.toLong() and 0xFFFFFFFFL) + 1L
        if (counterLong > 0xFFFFFFFFL) throw VcpProtocolException("counter rollover")
        val counter = counterLong.toInt()
        val expiresAt = session.vehicleTimeSeconds(nowMillis + lifetimeSeconds * 1000L)
        if (expiresAt > 0xFFFFFFFFL) throw VcpProtocolException("expiration out of range")
        val expiresAtInt = expiresAt.toInt()

        val detached = if (session.supportsDetachedEncryption) {
            splitForDetached(payload, detachedDepth(toDomain))?.let { split ->
                val usedNonce = nonce ?: throw VcpProtocolException("nonce required for AES-GCM")
                buildDetachedCommand(
                    session, key, vin, split, toDomain, flags, expiresAtInt, counter, usedNonce,
                    uuid, routingAddress, expiresAt
                )
            }
        } else {
            null
        }
        if (detached != null) {
            session.counter = counter
            return detached
        }

        return buildHmacCommand(
            session, key, vin, payload, toDomain, flags, expiresAt, expiresAtInt, counter,
            uuid, routingAddress
        ).also { session.counter = counter }
    }

    /** 응답 복호화용 메타데이터(Go `responseMetadata`). FLAGS는 0이어도 항상 포함한다. */
    fun responseMetadata(
        vin: String,
        fromDomain: Int,
        counter: Int,
        responseFlags: Int,
        requestId: ByteArray,
        fault: Int
    ): ByteArray {
        val meta = VcpMetadata()
        meta.add(VcpTags.SIGNATURE_TYPE, byteArrayOf(VcpSignatureTypes.AES_GCM_RESPONSE.toByte()))
        meta.add(VcpTags.DOMAIN, byteArrayOf(fromDomain.toByte()))
        meta.add(VcpTags.PERSONALIZATION, vin.toByteArray(Charsets.UTF_8))
        meta.addUint32(VcpTags.COUNTER, counter)
        meta.addUint32(VcpTags.FLAGS, responseFlags)
        meta.add(VcpTags.REQUEST_HASH, requestId)
        meta.addUint32(VcpTags.FAULT, fault)
        return meta.serialize()
    }

    /**
     * 차량 응답의 본문을 돌려준다. `AES_GCM_Response_data`가 있으면 복호화하고(실패 시 null),
     * 없으면 평문 [VcpRoutableMessage.payload]를 그대로 돌려준다(구형 펌웨어).
     */
    fun decryptResponse(
        session: VcpSession,
        vin: String,
        response: VcpRoutableMessage,
        requestId: ByteArray
    ): ByteArray? {
        val gcm = response.signatureData?.aesGcmResponse ?: return response.payload
        val ciphertext = response.payload ?: return null
        val fromDomain = response.fromDomain ?: session.domain
        val aad = VcpCrypto.sha256(
            responseMetadata(
                vin = vin,
                fromDomain = fromDomain,
                counter = gcm.counter,
                responseFlags = response.flags,
                requestId = requestId,
                fault = response.signedMessageStatus.fault
            )
        )
        return VcpCrypto.aesGcmOpen(session.sharedKey, gcm.nonce, ciphertext, aad, gcm.tag)
    }

    private fun baseMetadata(
        signatureType: Int,
        toDomain: Int,
        vin: String,
        epoch: ByteArray,
        expiresAt: Int,
        counter: Int,
        flags: Int
    ): VcpMetadata {
        val meta = VcpMetadata()
        meta.add(VcpTags.SIGNATURE_TYPE, byteArrayOf(signatureType.toByte()))
        meta.add(VcpTags.DOMAIN, byteArrayOf(toDomain.toByte()))
        meta.add(VcpTags.PERSONALIZATION, vin.toByteArray(Charsets.UTF_8))
        meta.add(VcpTags.EPOCH, epoch)
        meta.addUint32(VcpTags.EXPIRES_AT, expiresAt)
        meta.addUint32(VcpTags.COUNTER, counter)
        if (flags != 0) meta.addUint32(VcpTags.FLAGS, flags)
        return meta
    }

    private fun buildHmacCommand(
        session: VcpSession,
        key: VcpEcKey,
        vin: String,
        payload: ByteArray,
        toDomain: Int,
        flags: Int,
        expiresAt: Long,
        expiresAtInt: Int,
        counter: Int,
        uuid: ByteArray,
        routingAddress: ByteArray
    ): VcpAuthorizedRequest {
        val meta = baseMetadata(VcpSignatureTypes.HMAC_PERSONALIZED, toDomain, vin, session.epoch, expiresAtInt, counter, flags)
        val signedData = meta.serialize(payload)
        val tag = VcpCrypto.hmacSha256(VcpCrypto.subkey(session.sharedKey, VcpCrypto.COMMAND_AUTH_LABEL), signedData)

        val hmacData = ProtoWriter().apply {
            bytes(1, session.epoch)
            uint32(2, counter)
            fixed32(3, expiresAtInt)
            bytes(4, tag)
        }.toByteArray()
        val identity = ProtoWriter().apply { bytes(1, key.publicKeyUncompressed) }.toByteArray()
        val signatureData = ProtoWriter().apply {
            message(1, identity)
            message(8, hmacData)
        }.toByteArray()
        val bytes = VcpMessages.routableCommand(toDomain, payload, routingAddress, signatureData, uuid, flags)
        val requestId = byteArrayOf(VcpSignatureTypes.HMAC_PERSONALIZED.toByte()) + if (toDomain == VcpDomain.VEHICLE_SECURITY) {
            tag.copyOfRange(0, 16)
        } else {
            tag
        }
        return VcpAuthorizedRequest(
            bytes = bytes,
            requestId = requestId,
            counter = counter,
            expiresAt = expiresAt,
            signatureType = VcpSignatureTypes.HMAC_PERSONALIZED,
            metadata = meta.serialize(),
            tag = tag
        )
    }

    private fun buildDetachedCommand(
        session: VcpSession,
        key: VcpEcKey,
        vin: String,
        split: DetachedSplit,
        toDomain: Int,
        flags: Int,
        expiresAtInt: Int,
        counter: Int,
        nonce: ByteArray,
        uuid: ByteArray,
        routingAddress: ByteArray,
        expiresAt: Long
    ): VcpAuthorizedRequest {
        val meta = baseMetadata(VcpSignatureTypes.AES_GCM_DETACHED, toDomain, vin, session.epoch, expiresAtInt, counter, flags)
        meta.add(VcpTags.COMMAND_PREFIX, split.prefix)
        val aad = VcpCrypto.sha256(meta.serialize())
        val sealed = VcpCrypto.aesGcmSeal(session.sharedKey, nonce, split.inner, aad)

        val detachedData = ProtoWriter().apply {
            bytes(1, nonce)
            uint32(2, counter)
            fixed32(3, expiresAtInt)
            bytes(4, sealed.tag)
            bytes(5, split.prefix)
        }.toByteArray()
        val identity = ProtoWriter().apply { bytes(1, key.publicKeyUncompressed) }.toByteArray()
        val signatureData = ProtoWriter().apply {
            message(1, identity)
            message(10, detachedData)
        }.toByteArray()
        val bytes = VcpMessages.routableCommand(toDomain, sealed.ciphertext, routingAddress, signatureData, uuid, flags)
        val requestId = byteArrayOf(VcpSignatureTypes.AES_GCM_DETACHED.toByte()) + sealed.tag
        return VcpAuthorizedRequest(
            bytes = bytes,
            requestId = requestId,
            counter = counter,
            expiresAt = expiresAt,
            signatureType = VcpSignatureTypes.AES_GCM_DETACHED,
            metadata = meta.serialize(),
            tag = sealed.tag
        )
    }

    private data class DetachedSplit(val prefix: ByteArray, val inner: ByteArray)

    private fun detachedDepth(domain: Int): Int? = when (domain) {
        VcpDomain.VEHICLE_SECURITY -> 1
        VcpDomain.INFOTAINMENT -> 2
        else -> null
    }

    /**
     * Go `Signer.EncryptDetach`와 같은 규칙으로 명령 protobuf를 평문 prefix와 암호화할 안쪽 payload로 나눈다.
     * 각 단계에서 메시지는 length-delimited 필드 하나여야 한다(아니면 null → HMAC 경로로 폴백).
     */
    private fun splitForDetached(payload: ByteArray, depth: Int?): DetachedSplit? {
        if (depth == null) return null
        var current = payload
        val fieldNumbers = ArrayList<Int>(depth)
        repeat(depth) {
            val fields = try {
                ProtoReader.parse(current)
            } catch (e: Exception) {
                return null
            }
            if (fields.size != 1) return null
            val field = fields[0]
            val child = field.bytes
            if (field.wireType != ProtoWriter.WIRE_LEN || child == null) return null
            fieldNumbers += field.number
            current = child
        }
        var prefix = ByteArray(0)
        for (i in fieldNumbers.indices.reversed()) {
            prefix = ProtoWriter().apply { bytes(fieldNumbers[i], prefix) }.toByteArray()
        }
        return DetachedSplit(prefix, current)
    }
}

/** 사용자에게 보여 주는 한국어 오류 문구 모음. */
object VcpErrors {
    const val KEY_NOT_PAIRED = "이 개인키의 가상 키가 차량에 등록되어 있지 않아요. 테슬라 앱에서 가상 키를 등록해 주세요."
    const val BUSY = "차량이 명령을 처리할 준비가 안 됐어요. 잠시 후 다시 시도해 주세요."
    const val REJECTED = "차량이 명령을 거부했어요."
    const val INVALID_RESPONSE = "차량 응답을 해석하지 못했어요."
    const val EMPTY_RESPONSE = "차량 응답이 비어 있어요."
    const val SESSION_INFO_MISSING = "차량이 세션 정보를 보내지 않았어요."
    const val SESSION_INFO_INVALID = "세션 정보 인증에 실패했어요. 다시 시도해 주세요."
    const val PUBLIC_KEY_INVALID = "차량 공개키가 올바르지 않아요."
    const val SESSION_REJECTED = "차량이 세션을 거부했어요."
    const val SESSION_TAG_MISSING = "차량 세션 인증 태그가 없어요."
    const val SESSION_RETRY_FAILED = "세션을 새로 맺은 뒤에도 명령이 거부됐어요. 잠시 후 다시 시도해 주세요."
    const val HTTP_NOT_SUPPORTED = "차량이 서명 명령 형식을 지원하지 않아요 (HTTP 422)."
    const val NO_KEY_OR_PROXY = "가상 키 개인키(PEM) 또는 프록시 URL 설정이 필요해요"
    const val INVALID_STORED_PEM = "저장된 가상 키 개인키(PEM)를 읽지 못했어요. 테슬라 API 설정에서 다시 넣어 주세요."
    const val SEND_FAILED = "명령을 보내지 못했어요."

    fun faultMessage(fault: Int): String = when (fault) {
        VcpFault.BUSY, VcpFault.TIMEOUT -> BUSY
        VcpFault.UNKNOWN_KEY_ID -> KEY_NOT_PAIRED
        VcpFault.INACTIVE_KEY -> "이 가상 키가 차량에서 비활성화되어 있어요."
        VcpFault.INVALID_SIGNATURE -> "서명 인증에 실패했어요. 개인키가 차량에 등록된 가상 키와 같은지 확인해 주세요."
        VcpFault.INVALID_TOKEN_OR_COUNTER -> "명령 카운터가 차량과 맞지 않아요. 잠시 후 다시 시도해 주세요."
        VcpFault.INSUFFICIENT_PRIVILEGES -> "이 가상 키에는 이 명령을 실행할 권한이 없어요."
        VcpFault.INVALID_DOMAINS, VcpFault.INVALID_COMMAND -> "차량이 이 명령을 지원하지 않아요."
        VcpFault.DECODING -> "차량이 명령 형식을 해석하지 못했어요."
        VcpFault.INTERNAL -> "차량 내부 오류로 실패했어요. 잠시 후 다시 시도해 주세요."
        VcpFault.WRONG_PERSONALIZATION -> "차량 VIN이 이 명령과 맞지 않아요. 설정의 차량 VIN을 확인해 주세요."
        VcpFault.BAD_PARAMETER -> "명령 매개변수가 올바르지 않아요."
        VcpFault.KEYCHAIN_IS_FULL -> "차량 키 저장 공간이 가득 찼어요."
        VcpFault.INCORRECT_EPOCH -> "차량과 세션 시점이 맞지 않아요. 잠시 후 다시 시도해 주세요."
        VcpFault.IV_INCORRECT_LENGTH -> "명령 암호화 형식이 올바르지 않아요."
        VcpFault.TIME_EXPIRED -> "명령 유효시간이 지났어요. 휴대폰 시각을 확인해 주세요."
        VcpFault.NOT_PROVISIONED_WITH_IDENTITY -> "차량이 아직 서비스 준비가 안 됐어요."
        VcpFault.TIME_TO_LIVE_TOO_LONG -> "명령 유효시간이 너무 길어 차량이 거절했어요."
        VcpFault.REMOTE_ACCESS_DISABLED -> "차량에서 모바일 액세스가 꺼져 있어요."
        VcpFault.REMOTE_SERVICE_ACCESS_DISABLED -> "차량이 서비스 키 원격 명령을 허용하지 않아요."
        VcpFault.COMMAND_REQUIRES_ACCOUNT_CREDENTIALS -> "이 명령은 테슬라 계정 인증이 필요해요."
        VcpFault.REQUEST_MTU_EXCEEDED, VcpFault.RESPONSE_MTU_EXCEEDED -> "명령 데이터가 너무 커요."
        VcpFault.REPEATED_COUNTER -> "같은 명령이 이미 처리됐어요. 잠시 후 다시 시도해 주세요."
        VcpFault.INVALID_KEY_HANDLE -> "차량이 가상 키를 찾지 못했어요."
        VcpFault.REQUIRES_RESPONSE_ENCRYPTION -> "차량이 응답 암호화를 요구해요."
        else -> "차량이 명령을 거부했어요. (오류 $fault)"
    }

    fun signedMessageInformationMessage(code: Int): String? = when (code) {
        VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_NOT_ON_WHITELIST -> KEY_NOT_PAIRED
        VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_INVALID_TOKEN,
        VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_TOKEN_AND_COUNTER_INVALID ->
            "명령 카운터가 차량과 맞지 않아요. 잠시 후 다시 시도해 주세요."
        VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_AES_DECRYPT_AUTH ->
            "서명 인증에 실패했어요. 개인키가 차량에 등록된 가상 키와 같은지 확인해 주세요."
        VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_INCORRECT_EPOCH ->
            "차량과 세션 시점이 맞지 않아요. 잠시 후 다시 시도해 주세요."
        VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_IV_INCORRECT_LENGTH -> "명령 암호화 형식이 올바르지 않아요."
        VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_TIME_EXPIRED -> "명령 유효시간이 지났어요. 휴대폰 시각을 확인해 주세요."
        else -> REJECTED
    }

    fun nominalError(code: Int): String = when (code) {
        VcpVcsec.GENERICERROR_CLOSURES_OPEN -> "열린 문이나 창이 있어 명령을 실행할 수 없어요."
        VcpVcsec.GENERICERROR_ALREADY_ON -> "이미 켜져 있어요."
        VcpVcsec.GENERICERROR_DISABLED_FOR_USER_COMMAND -> "차량이 이 명령을 허용하지 않아요."
        VcpVcsec.GENERICERROR_VEHICLE_NOT_IN_PARK -> "차량이 주차(P) 상태일 때만 할 수 있어요."
        VcpVcsec.GENERICERROR_UNAUTHORIZED -> "이 가상 키에는 명령 권한이 없어요."
        VcpVcsec.GENERICERROR_NOT_ALLOWED_OVER_TRANSPORT -> "이 연결 방식으로는 허용되지 않는 명령이에요."
        else -> "차량이 명령을 실행하지 못했어요."
    }
}

/**
 * 앱 안에서 직접 VCP 핸드셰이크·서명 명령을 처리하는 클라이언트.
 *
 * 흐름(공식 Go `dispatcher`/`vehicle`의 Fleet API 경로와 같다):
 * 1. 세션이 없으면 `SessionInfoRequest`를 `/signed_command`로 보내 세션 정보 + HMAC 태그를 받고 검증한다.
 * 2. 세션 키·에포크·카운터로 명령을 서명하고 `/signed_command`로 보낸다.
 * 3. 응답의 `signed_message_fault`가 세션 동기화 오류(카운터·에포크·서명 등)면 세션을 버리고
 *    **새 핸드셰이크를 한 뒤 한 번만** 다시 보낸다.
 *
 * 세션은 프로세스 메모리에 도메인별로 캐시한다. 호출자는 스레드 안전을 위해 이 클래스를 공유해도 되며,
 * `sendVcsecCommand`는 동기화돼 있다.
 */
class TeslaVcpSessionClient(
    private val key: VcpEcKey,
    private val vin: String,
    private val nowMillis: () -> Long = { System.currentTimeMillis() },
    private val randomBytes: (Int) -> ByteArray = { size -> ByteArray(size).also { SECURE_RANDOM.nextBytes(it) } }
) {
    private var session: VcpSession? = null

    fun resetSession() {
        session = null
    }

    /**
     * VCSEC 명령을 직접 서명해 보낸다.
     *
     * @param post `/signed_command` 호출. 401은 [TeslaApiException]으로 던져 토큰 갱신 재시도를 타게 한다.
     */
    @Synchronized
    fun sendVcsecCommand(
        command: VcpVcsecCommand,
        post: (ByteArray) -> VcpHttpResponse
    ): VcpCommandOutcome {
        var retried = false
        while (true) {
            val active = session ?: when (val hs = handshake(post)) {
                is HandshakeOutcome.Ok -> hs.session.also { session = it }
                HandshakeOutcome.Asleep -> return VcpCommandOutcome.Asleep
                is HandshakeOutcome.Failed -> return VcpCommandOutcome.Failure(hs.message)
            }

            val request = try {
                TeslaVcpSigner.buildAuthorizedCommand(
                    session = active,
                    key = key,
                    vin = vin,
                    payload = command.payload(),
                    toDomain = VcpDomain.VEHICLE_SECURITY,
                    flags = VcpFlags.DEFAULT,
                    nowMillis = nowMillis(),
                    lifetimeSeconds = TeslaVcpSigner.DEFAULT_LIFETIME_SECONDS,
                    uuid = randomBytes(16),
                    routingAddress = randomBytes(16),
                    nonce = randomBytes(VcpCrypto.NONCE_SIZE)
                )
            } catch (e: Exception) {
                session = null
                return VcpCommandOutcome.Failure(VcpErrors.SESSION_INFO_INVALID)
            }

            val http = try {
                post(request.bytes)
            } catch (e: TeslaApiException) {
                throw e
            } catch (e: Exception) {
                return VcpCommandOutcome.Failure(e.message ?: VcpErrors.SEND_FAILED)
            }
            when (val httpFailure = classifyHttpFailure(http)) {
                null -> Unit
                VcpCommandOutcome.Asleep -> return VcpCommandOutcome.Asleep
                is VcpCommandOutcome.Failure -> return httpFailure
                else -> Unit
            }

            val responseBytes = http.responseBytes
                ?: return VcpCommandOutcome.Failure(VcpErrors.EMPTY_RESPONSE)
            val response = try {
                VcpMessages.parseRoutableMessage(responseBytes)
            } catch (e: Exception) {
                return VcpCommandOutcome.Failure(VcpErrors.INVALID_RESPONSE)
            }

            val status = response.signedMessageStatus
            if (status.fault != VcpFault.NONE) {
                if (status.fault in VcpFault.RESYNC_FAULTS) {
                    session = null
                    if (!retried) {
                        retried = true
                        continue
                    }
                    return VcpCommandOutcome.Failure(VcpErrors.SESSION_RETRY_FAILED, status.fault)
                }
                return VcpCommandOutcome.Failure(VcpErrors.faultMessage(status.fault), status.fault)
            }
            if (status.operationStatus == VcpOperationStatus.WAIT) {
                return VcpCommandOutcome.Failure(VcpErrors.BUSY)
            }
            if (status.operationStatus == VcpOperationStatus.ERROR) {
                // fault 없이 ERROR인 응답 — 세션 불일치일 수 있으므로 새 핸드셰이크로 한 번만 재시도한다.
                session = null
                if (!retried) {
                    retried = true
                    continue
                }
                return VcpCommandOutcome.Failure(VcpErrors.REJECTED)
            }

            val plaintext = TeslaVcpSigner.decryptResponse(active, vin, response, request.requestId)
                // 프로토콜은 OK인데 암호문을 열지 못한 경우: 명령은 차량이 받아들인 것으로 본다.
                ?: return VcpCommandOutcome.Success(null)
            val vcsec = try {
                VcpMessages.parseVcsecResponse(plaintext)
            } catch (e: Exception) {
                null
            } ?: return VcpCommandOutcome.Success(null)

            val nominal = vcsec.nominalErrorCode
            if (nominal != null && nominal != VcpVcsec.GENERICERROR_NONE) {
                return VcpCommandOutcome.Failure(VcpErrors.nominalError(nominal))
            }
            when (vcsec.commandOperationStatus) {
                VcpOperationStatus.WAIT -> return VcpCommandOutcome.Failure(VcpErrors.BUSY)
                VcpOperationStatus.ERROR -> {
                    val info = vcsec.signedMessageInformation ?: 0
                    val message = VcpErrors.signedMessageInformationMessage(info) ?: VcpErrors.REJECTED
                    if (info in VcpVcsec.RESYNC_INFORMATION) {
                        session = null
                        if (!retried) {
                            retried = true
                            continue
                        }
                        return VcpCommandOutcome.Failure(VcpErrors.SESSION_RETRY_FAILED)
                    }
                    return VcpCommandOutcome.Failure(message)
                }
                else -> Unit
            }
            return VcpCommandOutcome.Success(vcsec)
        }
    }

    private sealed class HandshakeOutcome {
        data class Ok(val session: VcpSession) : HandshakeOutcome()
        data class Failed(val message: String) : HandshakeOutcome()
        object Asleep : HandshakeOutcome()
    }

    private fun handshake(post: (ByteArray) -> VcpHttpResponse): HandshakeOutcome {
        val domain = VcpDomain.VEHICLE_SECURITY
        val requestUuid = randomBytes(16)
        val routing = randomBytes(16)
        val requestBytes = TeslaVcpSigner.sessionInfoRequest(key, domain, requestUuid, routing)

        val http = try {
            post(requestBytes)
        } catch (e: TeslaApiException) {
            throw e
        } catch (e: Exception) {
            return HandshakeOutcome.Failed(e.message ?: VcpErrors.SEND_FAILED)
        }
        when (val httpFailure = classifyHttpFailure(http)) {
            VcpCommandOutcome.Asleep -> return HandshakeOutcome.Asleep
            is VcpCommandOutcome.Failure -> return HandshakeOutcome.Failed(httpFailure.message)
            else -> Unit
        }

        val responseBytes = http.responseBytes ?: return HandshakeOutcome.Failed(VcpErrors.EMPTY_RESPONSE)
        val response = try {
            VcpMessages.parseRoutableMessage(responseBytes)
        } catch (e: Exception) {
            return HandshakeOutcome.Failed(VcpErrors.INVALID_RESPONSE)
        }
        val fault = response.signedMessageStatus.fault
        if (fault != VcpFault.NONE) return HandshakeOutcome.Failed(VcpErrors.faultMessage(fault))

        val encodedInfo = response.sessionInfo ?: return HandshakeOutcome.Failed(VcpErrors.SESSION_INFO_MISSING)
        val info = try {
            VcpMessages.parseSessionInfo(encodedInfo)
        } catch (e: Exception) {
            return HandshakeOutcome.Failed(VcpErrors.INVALID_RESPONSE)
        }
        if (info.status == VcpVcsec.SESSION_INFO_STATUS_KEY_NOT_ON_WHITELIST) {
            return HandshakeOutcome.Failed(VcpErrors.KEY_NOT_PAIRED)
        }
        if (info.status != VcpVcsec.SESSION_INFO_STATUS_OK) {
            return HandshakeOutcome.Failed(VcpErrors.SESSION_REJECTED)
        }
        if (info.publicKey.size != 65 || info.epoch.size != 16) {
            return HandshakeOutcome.Failed(VcpErrors.PUBLIC_KEY_INVALID)
        }
        val tag = response.signatureData?.sessionInfoTag ?: return HandshakeOutcome.Failed(VcpErrors.SESSION_TAG_MISSING)
        val sharedKey = VcpCrypto.sessionKey(key, info.publicKey)
            ?: return HandshakeOutcome.Failed(VcpErrors.PUBLIC_KEY_INVALID)

        // 차량은 보통 요청 uuid를 request_uuid로 되돌려 준다. 비어 있으면 우리가 보낸 요청 uuid를 챌린지로 본다.
        val responseChallenge = response.requestUuid?.takeIf { it.isNotEmpty() }
        val challenges = if (responseChallenge != null && !responseChallenge.contentEquals(requestUuid)) {
            listOf(responseChallenge, requestUuid)
        } else {
            listOf(requestUuid)
        }
        val verified = challenges.any { challenge ->
            VcpCrypto.constantTimeEquals(
                TeslaVcpSigner.sessionInfoTag(sharedKey, vin, challenge, encodedInfo),
                tag
            )
        }
        if (!verified) return HandshakeOutcome.Failed(VcpErrors.SESSION_INFO_INVALID)

        return HandshakeOutcome.Ok(
            VcpSession(
                domain = domain,
                verifierPublicKey = info.publicKey,
                epoch = info.epoch,
                counter = info.counter,
                vehicleClockTime = info.clockTime,
                receivedAtMillis = nowMillis(),
                flags = info.flags,
                sharedKey = sharedKey
            )
        )
    }

    private fun classifyHttpFailure(http: VcpHttpResponse): VcpCommandOutcome? {
        val code = http.code
        if (code in 200..299) return null
        if (code == 408 || code == 503) return VcpCommandOutcome.Asleep
        val body = http.errorBody.orEmpty()
        if (TeslaDataParser.isAsleepResponse(code, body)) return VcpCommandOutcome.Asleep
        if (code == 422) return VcpCommandOutcome.Failure(VcpErrors.HTTP_NOT_SUPPORTED)
        val detail = TeslaDataParser.extractErrorMessage(body)
        return VcpCommandOutcome.Failure("서명 명령 실패(HTTP $code)" + (detail?.let { ": $it" } ?: ""))
    }

    companion object {
        private val SECURE_RANDOM = SecureRandom()
    }
}
