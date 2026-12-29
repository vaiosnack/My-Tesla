package com.example.teslacam.tesla.vcp

import com.example.teslacam.tesla.TeslaApiException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 온디바이스 서명 클라이언트의 핸드셰이크·명령·재동기화 흐름을 가짜 `/signed_command` 전송으로 검증한다.
 */
class TeslaVcpSessionClientTest {

    // ---------------------------------------------------------------------
    // 가짜 차량(Fleet API) 응답 도우미
    // ---------------------------------------------------------------------

    private fun sessionInfoResponse(encodedInfo: ByteArray, tag: ByteArray, requestUuid: ByteArray): ByteArray {
        val signature = ProtoWriter().apply {
            message(6, ProtoWriter().apply { bytes(1, tag) }.toByteArray())
        }.toByteArray()
        return ProtoWriter().apply {
            message(7, VcpMessages.destination(domain = VcpDomain.VEHICLE_SECURITY))
            bytes(15, encodedInfo)
            message(13, signature)
            bytes(50, requestUuid)
        }.toByteArray()
    }

    private fun validHandshakeResponse(
        request: VcpRoutableMessage,
        encodedInfo: ByteArray = hex(VcpTestVectors.SESSION_INFO_HEX)
    ): VcpHttpResponse {
        val challenge = request.uuid!!
        val tag = TeslaVcpSigner.sessionInfoTag(
            sharedKey = hex(VcpTestVectors.SESSION_KEY_HEX),
            vin = VcpTestVectors.VIN,
            challenge = challenge,
            encodedSessionInfo = encodedInfo
        )
        return VcpHttpResponse(200, sessionInfoResponse(encodedInfo, tag, challenge))
    }

    private fun statusResponse(operationStatus: Int, fault: Int): ByteArray =
        ProtoWriter().apply {
            message(7, VcpMessages.destination(domain = VcpDomain.VEHICLE_SECURITY))
            message(
                12,
                ProtoWriter().apply {
                    uint32(1, operationStatus)
                    uint32(2, fault)
                }.toByteArray()
            )
        }.toByteArray()

    private fun plaintextCommandResponse(vcsecPayload: ByteArray): ByteArray =
        ProtoWriter().apply {
            message(7, VcpMessages.destination(domain = VcpDomain.VEHICLE_SECURITY))
            bytes(10, vcsecPayload)
        }.toByteArray()

    private fun vcsecCommandStatus(operationStatus: Int, info: Int? = null): ByteArray {
        val command = ProtoWriter()
        command.uint32(1, operationStatus)
        if (info != null) {
            command.message(2, ProtoWriter().apply { uint32(2, info) }.toByteArray())
        }
        return ProtoWriter().apply { message(4, command.toByteArray()) }.toByteArray()
    }

    private fun vcsecNominal(code: Int): ByteArray =
        ProtoWriter().apply {
            message(46, ProtoWriter().apply { uint32(1, code) }.toByteArray())
        }.toByteArray()

    private inner class Harness(randomQueue: List<ByteArray> = emptyList()) {
        val key: VcpEcKey = (VcpKeyParser.parsePem(VcpTestVectors.SEC1_PEM) as VcpKeyParseResult.Success).key
        val requests = mutableListOf<ByteArray>()
        val parsed = mutableListOf<VcpRoutableMessage>()
        private val randoms = ArrayDeque(randomQueue)
        var respond: (request: VcpRoutableMessage, index: Int) -> VcpHttpResponse = { _, _ ->
            VcpHttpResponse(200, null, null)
        }
        val client = TeslaVcpSessionClient(
            key = key,
            vin = VcpTestVectors.VIN,
            nowMillis = { VECTOR_NOW_MS },
            randomBytes = { size ->
                val next = if (randoms.isNotEmpty()) randoms.removeFirst() else null
                if (next != null && next.size == size) next else ByteArray(size)
            }
        )

        fun post(bytes: ByteArray): VcpHttpResponse {
            requests += bytes
            val message = VcpMessages.parseRoutableMessage(bytes)
            parsed += message
            return respond(message, parsed.size - 1)
        }

        /** 기본: 핸드셰이크 응답은 정상 세션 정보, 명령 응답은 [commandResponse]가 정한다. */
        fun defaultResponder(
            commandResponse: (VcpRoutableMessage, Int) -> VcpHttpResponse = { _, _ ->
                VcpHttpResponse(200, plaintextCommandResponse(ByteArray(0)))
            }
        ) {
            respond = { request, index ->
                if (request.sessionInfoRequestPublicKey != null) validHandshakeResponse(request)
                else commandResponse(request, index)
            }
        }
    }

    // ---------------------------------------------------------------------
    // 핸드셰이크 → 서명 명령
    // ---------------------------------------------------------------------

    @Test
    fun `handshake then unlock sends session request and HMAC signed command`() {
        val h = Harness()
        h.defaultResponder()

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Success)
        assertEquals(2, h.requests.size)

        val handshake = h.parsed[0]
        assertEquals(VcpTestVectors.CLIENT_PUBLIC_HEX, handshake.sessionInfoRequestPublicKey!!.toHex())
        assertEquals(VcpDomain.VEHICLE_SECURITY, handshake.toDomain)
        assertEquals(0, handshake.flags)
        assertEquals(16, handshake.uuid!!.size)
        assertEquals(16, handshake.fromDestination?.routingAddress!!.size)
        assertNull(handshake.signatureData)

        val command = h.parsed[1]
        assertEquals(VcpDomain.VEHICLE_SECURITY, command.toDomain)
        assertEquals(VcpFlags.DEFAULT, command.flags)
        assertEquals(VcpTestVectors.PAYLOAD_UNLOCK_HEX, command.payload!!.toHex())
        assertEquals(VcpTestVectors.CLIENT_PUBLIC_HEX, command.signatureData!!.signerPublicKey!!.toHex())
        val hmac = command.signatureData!!.hmacPersonalized!!
        assertEquals(VcpTestVectors.EPOCH_HEX, hmac.epoch.toHex())
        assertEquals(7, hmac.counter)
        assertEquals(2660L, hmac.expiresAt)
        assertEquals(16, command.uuid!!.size)
        assertEquals(16, command.fromDestination?.routingAddress!!.size)
    }

    @Test
    fun `encrypted OK response is decrypted with the request hash and matches the python vector`() {
        val h = Harness(
            randomQueue = listOf(
                hex(VcpTestVectors.CHALLENGE_HEX),
                ByteArray(16),
                hex(VcpTestVectors.COMMAND_UUID_HEX),
                hex(VcpTestVectors.ROUTING_HEX),
                ByteArray(VcpCrypto.NONCE_SIZE)
            )
        )
        h.respond = { request, index ->
            if (index == 0) validHandshakeResponse(request)
            else VcpHttpResponse(200, hex(VcpTestVectors.RESPONSE_MESSAGE_HEX))
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Success)
        val success = result as VcpCommandOutcome.Success
        assertNotNull(success.vcsecStatus)
        assertEquals(VcpOperationStatus.OK, success.vcsecStatus!!.commandOperationStatus)
        // 두 번째 요청은 독립 벡터의 HMAC 잠금해제 명령과 바이트까지 같아야 한다.
        assertEquals(VcpTestVectors.UNLOCK_REQUEST_HEX, h.requests[1].toHex())
    }

    @Test
    fun `session is reused and counter increments across commands`() {
        val h = Harness()
        h.defaultResponder()

        assertTrue(h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post) is VcpCommandOutcome.Success)
        assertTrue(h.client.sendVcsecCommand(VcpVcsecCommand.TRUNK_OPEN, h::post) is VcpCommandOutcome.Success)
        assertTrue(h.client.sendVcsecCommand(VcpVcsecCommand.TRUNK_CLOSE, h::post) is VcpCommandOutcome.Success)

        assertEquals(4, h.requests.size)
        assertEquals(1, h.parsed.count { it.sessionInfoRequestPublicKey != null })
        assertEquals(7, h.parsed[1].signatureData!!.hmacPersonalized!!.counter)
        assertEquals(8, h.parsed[2].signatureData!!.hmacPersonalized!!.counter)
        assertEquals(9, h.parsed[3].signatureData!!.hmacPersonalized!!.counter)
        assertEquals(VcpTestVectors.PAYLOAD_TRUNK_OPEN_HEX, h.parsed[2].payload!!.toHex())
        assertEquals(VcpTestVectors.PAYLOAD_TRUNK_CLOSE_HEX, h.parsed[3].payload!!.toHex())
    }

    @Test
    fun `frunk open uses front trunk move payload`() {
        val h = Harness()
        h.defaultResponder()

        assertTrue(h.client.sendVcsecCommand(VcpVcsecCommand.FRUNK_OPEN, h::post) is VcpCommandOutcome.Success)
        assertEquals(VcpTestVectors.PAYLOAD_FRUNK_OPEN_HEX, h.parsed[1].payload!!.toHex())
    }

    // ---------------------------------------------------------------------
    // 세션 오류 → 새 핸드셰이크 + 1회 재시도
    // ---------------------------------------------------------------------

    @Test
    fun `INCORRECT_EPOCH fault triggers a fresh handshake and a single retry`() {
        val h = Harness()
        h.defaultResponder { _, index ->
            when (index) {
                1 -> VcpHttpResponse(200, statusResponse(VcpOperationStatus.ERROR, VcpFault.INCORRECT_EPOCH))
                else -> VcpHttpResponse(200, plaintextCommandResponse(ByteArray(0)))
            }
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Success)
        assertEquals(4, h.requests.size)
        assertNotNull("두 번째 핸드셰이크", h.parsed[2].sessionInfoRequestPublicKey)
        assertEquals(7, h.parsed[3].signatureData!!.hmacPersonalized!!.counter)
        // 재시도 명령은 새 핸드셰이크 세션(카운터 6)에서 다시 7이 된다.
        assertEquals(7, h.parsed[1].signatureData!!.hmacPersonalized!!.counter)
    }

    @Test
    fun `INVALID_TOKEN_OR_COUNTER fault also re-handshakes once and succeeds`() {
        val h = Harness()
        h.defaultResponder { _, index ->
            when (index) {
                1 -> VcpHttpResponse(200, statusResponse(VcpOperationStatus.ERROR, VcpFault.INVALID_TOKEN_OR_COUNTER))
                else -> VcpHttpResponse(200, plaintextCommandResponse(ByteArray(0)))
            }
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.TRUNK_OPEN, h::post)

        assertTrue(result is VcpCommandOutcome.Success)
        assertEquals(4, h.requests.size)
        assertNotNull(h.parsed[2].sessionInfoRequestPublicKey)
    }

    @Test
    fun `session fault is retried only once and then reported`() {
        val h = Harness()
        h.defaultResponder { _, index ->
            when (index) {
                1, 3 -> VcpHttpResponse(200, statusResponse(VcpOperationStatus.ERROR, VcpFault.INCORRECT_EPOCH))
                else -> VcpHttpResponse(200, plaintextCommandResponse(ByteArray(0)))
            }
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        val failure = result as VcpCommandOutcome.Failure
        assertEquals(VcpErrors.SESSION_RETRY_FAILED, failure.message)
        assertEquals(VcpFault.INCORRECT_EPOCH, failure.fault)
        assertEquals(4, h.requests.size)
    }

    @Test
    fun `non-resync fault is reported directly without a retry`() {
        val h = Harness()
        h.defaultResponder { _, index ->
            when (index) {
                1 -> VcpHttpResponse(200, statusResponse(VcpOperationStatus.ERROR, VcpFault.INSUFFICIENT_PRIVILEGES))
                else -> VcpHttpResponse(200, plaintextCommandResponse(ByteArray(0)))
            }
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        val failure = result as VcpCommandOutcome.Failure
        assertEquals(VcpErrors.faultMessage(VcpFault.INSUFFICIENT_PRIVILEGES), failure.message)
        assertEquals(VcpFault.INSUFFICIENT_PRIVILEGES, failure.fault)
        assertEquals(2, h.requests.size)
    }

    @Test
    fun `unknown key id fault reports key not paired without retry`() {
        val h = Harness()
        h.defaultResponder { _, index ->
            when (index) {
                1 -> VcpHttpResponse(200, statusResponse(VcpOperationStatus.ERROR, VcpFault.UNKNOWN_KEY_ID))
                else -> VcpHttpResponse(200, plaintextCommandResponse(ByteArray(0)))
            }
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        assertEquals(VcpErrors.KEY_NOT_PAIRED, (result as VcpCommandOutcome.Failure).message)
        assertEquals(2, h.requests.size)
    }

    // ---------------------------------------------------------------------
    // 핸드셰이크 응답 검증
    // ---------------------------------------------------------------------

    @Test
    fun `session info status key not on whitelist is reported as not paired`() {
        val notWhitelisted = ProtoWriter().apply {
            uint32(1, 6)
            bytes(2, hex(VcpTestVectors.VEHICLE_PUBLIC_HEX))
            bytes(3, hex(VcpTestVectors.EPOCH_HEX))
            fixed32(4, 2650)
            uint32(5, VcpVcsec.SESSION_INFO_STATUS_KEY_NOT_ON_WHITELIST)
        }.toByteArray()
        val h = Harness()
        h.respond = { request, _ -> validHandshakeResponse(request, notWhitelisted) }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        assertEquals(VcpErrors.KEY_NOT_PAIRED, (result as VcpCommandOutcome.Failure).message)
        assertEquals(1, h.requests.size)
    }

    @Test
    fun `handshake response with a bad session info tag is rejected`() {
        val encoded = hex(VcpTestVectors.SESSION_INFO_HEX)
        val h = Harness()
        h.respond = { request, _ ->
            VcpHttpResponse(200, sessionInfoResponse(encoded, ByteArray(32), request.uuid!!))
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        assertEquals(VcpErrors.SESSION_INFO_INVALID, (result as VcpCommandOutcome.Failure).message)
        assertEquals(1, h.requests.size)
    }

    @Test
    fun `handshake response with UNKNOWN_KEY_ID fault reports key not paired`() {
        val h = Harness()
        h.respond = { _, _ -> VcpHttpResponse(200, statusResponse(VcpOperationStatus.ERROR, VcpFault.UNKNOWN_KEY_ID)) }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        assertEquals(VcpErrors.KEY_NOT_PAIRED, (result as VcpCommandOutcome.Failure).message)
        assertEquals(1, h.requests.size)
    }

    @Test
    fun `handshake response without session info fails cleanly`() {
        val h = Harness()
        val response = ProtoWriter().apply {
            message(7, VcpMessages.destination(domain = VcpDomain.VEHICLE_SECURITY))
        }.toByteArray()
        h.respond = { _, _ -> VcpHttpResponse(200, response) }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        assertEquals(VcpErrors.SESSION_INFO_MISSING, (result as VcpCommandOutcome.Failure).message)
    }

    // ---------------------------------------------------------------------
    // HTTP 오류 · 절전 · VCSEC 앱 계층 오류
    // ---------------------------------------------------------------------

    @Test
    fun `HTTP 408 during handshake maps to asleep`() {
        val h = Harness()
        h.respond = { _, _ -> VcpHttpResponse(408, null, "{\"error\":\"vehicle is offline\"}") }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertEquals(VcpCommandOutcome.Asleep, result)
        assertEquals(1, h.requests.size)
    }

    @Test
    fun `HTTP 503 during command maps to asleep`() {
        val h = Harness()
        h.defaultResponder { _, _ -> VcpHttpResponse(503, null, "{\"error\":\"vehicle unavailable\"}") }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertEquals(VcpCommandOutcome.Asleep, result)
        assertEquals(2, h.requests.size)
    }

    @Test
    fun `HTTP 422 maps to protocol not supported`() {
        val h = Harness()
        h.defaultResponder { _, _ -> VcpHttpResponse(422, null, "{\"error\":\"not supported\"}") }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertEquals(VcpErrors.HTTP_NOT_SUPPORTED, (result as VcpCommandOutcome.Failure).message)
    }

    @Test
    fun `HTTP 500 reports status code and error body`() {
        val h = Harness()
        h.defaultResponder { _, _ -> VcpHttpResponse(500, null, "{\"error\":\"internal error\"}") }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        val message = (result as VcpCommandOutcome.Failure).message
        assertTrue(message.contains("HTTP 500"))
        assertTrue(message.contains("internal error"))
    }

    @Test
    fun `HTTP 200 without a response field fails with empty response`() {
        val h = Harness()
        h.defaultResponder { _, _ -> VcpHttpResponse(200, null, "{}") }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertEquals(VcpErrors.EMPTY_RESPONSE, (result as VcpCommandOutcome.Failure).message)
    }

    @Test
    fun `HTTP 401 TeslaApiException propagates for the token refresh retry`() {
        val h = Harness()
        h.respond = { _, _ -> throw TeslaApiException("unauthorized", 401, "unauthorized") }

        var code = 0
        try {
            h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)
        } catch (e: TeslaApiException) {
            code = e.httpCode
        }
        assertEquals(401, code)
    }

    @Test
    fun `vcsec nominal error is mapped to a Korean message`() {
        val h = Harness()
        h.defaultResponder { _, _ ->
            VcpHttpResponse(
                200,
                plaintextCommandResponse(vcsecNominal(VcpVcsec.GENERICERROR_VEHICLE_NOT_IN_PARK))
            )
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.TRUNK_OPEN, h::post)

        assertTrue(result is VcpCommandOutcome.Failure)
        assertEquals(
            VcpErrors.nominalError(VcpVcsec.GENERICERROR_VEHICLE_NOT_IN_PARK),
            (result as VcpCommandOutcome.Failure).message
        )
        assertTrue(result.message.contains("주차"))
    }

    @Test
    fun `vcsec command status WAIT maps to busy`() {
        val h = Harness()
        h.defaultResponder { _, _ ->
            VcpHttpResponse(200, plaintextCommandResponse(vcsecCommandStatus(VcpOperationStatus.WAIT)))
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertEquals(VcpErrors.BUSY, (result as VcpCommandOutcome.Failure).message)
    }

    @Test
    fun `vcsec app layer counter fault triggers fresh handshake and retry`() {
        val h = Harness()
        h.defaultResponder { _, index ->
            when (index) {
                1 -> VcpHttpResponse(
                    200,
                    plaintextCommandResponse(
                        vcsecCommandStatus(
                            VcpOperationStatus.ERROR,
                            VcpVcsec.SIGNED_MESSAGE_INFORMATION_FAULT_TOKEN_AND_COUNTER_INVALID
                        )
                    )
                )
                else -> VcpHttpResponse(200, plaintextCommandResponse(ByteArray(0)))
            }
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertTrue(result is VcpCommandOutcome.Success)
        assertEquals(4, h.requests.size)
        assertNotNull(h.parsed[2].sessionInfoRequestPublicKey)
    }

    @Test
    fun `protocol operation status WAIT maps to busy without retry`() {
        val h = Harness()
        h.defaultResponder { _, _ ->
            VcpHttpResponse(200, statusResponse(VcpOperationStatus.WAIT, VcpFault.NONE))
        }

        val result = h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post)

        assertEquals(VcpErrors.BUSY, (result as VcpCommandOutcome.Failure).message)
        assertEquals(2, h.requests.size)
    }

    @Test
    fun `resetSession forces a new handshake on the next command`() {
        val h = Harness()
        h.defaultResponder()
        assertTrue(h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post) is VcpCommandOutcome.Success)
        h.client.resetSession()
        assertTrue(h.client.sendVcsecCommand(VcpVcsecCommand.DOOR_UNLOCK, h::post) is VcpCommandOutcome.Success)
        assertEquals(4, h.requests.size)
        assertNotNull(h.parsed[2].sessionInfoRequestPublicKey)
    }
}
