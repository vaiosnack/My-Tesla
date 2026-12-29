package com.example.teslacam.tesla.vcp

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * VCP 암호·메시지 구현을 독립 벡터(Python `cryptography`로 생성, [VcpTestVectors])와 대조한다.
 */
class TeslaVcpCryptoTest {

    private val sec1Pem = VcpTestVectors.SEC1_PEM
    private val pkcs8Pem = VcpTestVectors.PKCS8_PEM

    private fun parseKey(pem: String): VcpEcKey {
        val result = VcpKeyParser.parsePem(pem)
        assertTrue("expected Success but was $result", result is VcpKeyParseResult.Success)
        return (result as VcpKeyParseResult.Success).key
    }

    private fun parseFailure(pem: String): VcpKeyError {
        val result = VcpKeyParser.parsePem(pem)
        assertTrue("expected Failure but was $result", result is VcpKeyParseResult.Failure)
        return (result as VcpKeyParseResult.Failure).error
    }

    // ---------------------------------------------------------------------
    // PEM 해석 · 공개키 유도
    // ---------------------------------------------------------------------

    @Test
    fun `SEC1 and PKCS8 PEM parse to the same key and derived uncompressed public key`() {
        val sec1 = parseKey(sec1Pem)
        val pkcs8 = parseKey(pkcs8Pem)
        assertEquals(VcpTestVectors.CLIENT_PUBLIC_HEX, sec1.publicKeyUncompressed.toHex())
        assertEquals(VcpTestVectors.CLIENT_PUBLIC_HEX, pkcs8.publicKeyUncompressed.toHex())
        assertEquals(sec1.privateScalar, pkcs8.privateScalar)
        assertEquals(65, sec1.publicKeyUncompressed.size)
        assertEquals(0x04.toByte(), sec1.publicKeyUncompressed[0])
    }

    @Test
    fun `PEM with a leading EC PARAMETERS block is accepted`() {
        val params = "-----BEGIN EC PARAMETERS-----\nBggqhkjOPQMBBw==\n-----END EC PARAMETERS-----\n"
        val key = parseKey(params + sec1Pem)
        assertEquals(VcpTestVectors.CLIENT_PUBLIC_HEX, key.publicKeyUncompressed.toHex())
    }

    @Test
    fun `empty and non-PEM text are rejected`() {
        assertEquals(VcpKeyError.EMPTY, parseFailure("   \n "))
        assertEquals(VcpKeyError.NOT_PEM, parseFailure("hello world"))
    }

    @Test
    fun `public key blocks without a private key are rejected`() {
        val publicPem = "-----BEGIN PUBLIC KEY-----\nMFkwEwYHKoZIzj0CAQYIKoZIzj0DAQcDQgAE\n-----END PUBLIC KEY-----\n"
        assertEquals(VcpKeyError.UNSUPPORTED_BLOCK, parseFailure(publicPem))
    }

    @Test
    fun `corrupted base64 DER is rejected`() {
        val broken = "-----BEGIN EC PRIVATE KEY-----\n@@@notbase64@@@\n-----END EC PRIVATE KEY-----\n"
        assertEquals(VcpKeyError.INVALID_DER, parseFailure(broken))
    }

    @Test
    fun `P-384 keys and other curves are rejected as not P-256`() {
        val p384Sec1 = "-----BEGIN EC PRIVATE KEY-----\n" +
            "MIGkAgEBBDBaJUfQBEW11LLvAJj1UUub9C4jL3vL7l/Vlzgw+NQydOH2In/lb06S\n" +
            "AyRj3L+OT2mgBwYFK4EEACKhZANiAAQVCsLIb5I2ydREHxmPKGwhylDbLJlWBbDQ\n" +
            "bofkNNJ+F9oJF3Z6GwvC8zKVtoNat6bYKyleZbevKrEnCj86Rgt3C7HGL6o/Vc0q\n" +
            "42uLx/KbrAqWhWp9EKkbxISIOog5RNU=\n-----END EC PRIVATE KEY-----\n"
        val p384Pkcs8 = "-----BEGIN PRIVATE KEY-----\n" +
            "MIG2AgEAMBAGByqGSM49AgEGBSuBBAAiBIGeMIGbAgEBBDBaJUfQBEW11LLvAJj1\n" +
            "UUub9C4jL3vL7l/Vlzgw+NQydOH2In/lb06SAyRj3L+OT2mhZANiAAQVCsLIb5I2\n" +
            "ydREHxmPKGwhylDbLJlWBbDQbofkNNJ+F9oJF3Z6GwvC8zKVtoNat6bYKyleZbev\n" +
            "KrEnCj86Rgt3C7HGL6o/Vc0q42uLx/KbrAqWhWp9EKkbxISIOog5RNU=\n-----END PRIVATE KEY-----\n"
        val secp256k1 = "-----BEGIN EC PRIVATE KEY-----\n" +
            "MC4CAQEEICt+FRYortKmq/cViAnPTzyfHA4tO0pZaHeGlaSzwtHgoAcGBSuBBAAK\n" +
            "-----END EC PRIVATE KEY-----\n"
        assertEquals(VcpKeyError.NOT_P256, parseFailure(p384Sec1))
        assertEquals(VcpKeyError.NOT_P256, parseFailure(p384Pkcs8))
        assertEquals(VcpKeyError.NOT_P256, parseFailure(secp256k1))
    }

    @Test
    fun `zero or out-of-range private scalar is rejected`() {
        val zeroScalar = "-----BEGIN EC PRIVATE KEY-----\n" +
            "MDECAQEEIAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAoAoGCCqGSM49\nAwEH\n" +
            "-----END EC PRIVATE KEY-----\n"
        assertEquals(VcpKeyError.INVALID_PRIVATE_KEY, parseFailure(zeroScalar))
    }

    @Test
    fun `embedded public key that does not match the private key is rejected`() {
        val mismatch = "-----BEGIN EC PRIVATE KEY-----\n" +
            "MHcCAQEEIF2IcgIyqhujEVRrktH1kTdTcEflJpxL2Cp2jmPE7s90oAoGCCqGSM49\n" +
            "AwEHoUQDQgAEOEm4LsLzQVdKLeTqSa7n0+A6NfcYwYx8Ay+TIBNbCyLp07yYFP3x\n" +
            "QYXntoalalqwyvaX4HTU7gg9YePc17zd0A==\n-----END EC PRIVATE KEY-----\n"
        assertEquals(VcpKeyError.PUBLIC_KEY_MISMATCH, parseFailure(mismatch))
    }

    // ---------------------------------------------------------------------
    // ECDH · 세션 키
    // ---------------------------------------------------------------------

    @Test
    fun `ECDH session key matches independent vector`() {
        val key = parseKey(sec1Pem)
        val sessionKey = VcpCrypto.sessionKey(key, hex(VcpTestVectors.VEHICLE_PUBLIC_HEX))
        assertNotNull(sessionKey)
        assertEquals(VcpTestVectors.SESSION_KEY_HEX, sessionKey!!.toHex())
        assertEquals(16, sessionKey.size)
    }

    @Test
    fun `session key rejects invalid vehicle public keys`() {
        val key = parseKey(sec1Pem)
        assertNull(VcpCrypto.sessionKey(key, ByteArray(65)))
        assertNull(VcpCrypto.sessionKey(key, byteArrayOf(0x02) + ByteArray(64)))
        assertNull(VcpCrypto.sessionKey(key, hex(VcpTestVectors.VEHICLE_PUBLIC_HEX).copyOfRange(0, 64)))
        // 점이 곡선 위에 있지 않은 경우
        val offCurve = hex(VcpTestVectors.VEHICLE_PUBLIC_HEX).copyOf()
        offCurve[64] = (offCurve[64].toInt() xor 0x01).toByte()
        assertNull(VcpCrypto.sessionKey(key, offCurve))
    }

    // ---------------------------------------------------------------------
    // 메타데이터 · HMAC
    // ---------------------------------------------------------------------

    @Test
    fun `session info HMAC matches the published protocol doc vector`() {
        val tag = TeslaVcpSigner.sessionInfoTag(
            sharedKey = hex(VcpTestVectors.DOC_KEY_HEX),
            vin = VcpTestVectors.DOC_VIN,
            challenge = hex(VcpTestVectors.DOC_CHALLENGE_HEX),
            encodedSessionInfo = hex(VcpTestVectors.DOC_SESSION_INFO_HEX)
        )
        assertEquals(VcpTestVectors.DOC_SESSION_INFO_TAG_HEX, tag.toHex())
    }

    @Test
    fun `session info HMAC matches independent vector`() {
        val tag = TeslaVcpSigner.sessionInfoTag(
            sharedKey = hex(VcpTestVectors.SESSION_KEY_HEX),
            vin = VcpTestVectors.VIN,
            challenge = hex(VcpTestVectors.CHALLENGE_HEX),
            encodedSessionInfo = hex(VcpTestVectors.SESSION_INFO_HEX)
        )
        assertEquals(VcpTestVectors.SESSION_INFO_TAG_HEX, tag.toHex())
    }

    @Test
    fun `metadata serialization matches independent vectors`() {
        val sessionMeta = VcpMetadata().apply {
            add(VcpTags.SIGNATURE_TYPE, byteArrayOf(VcpSignatureTypes.HMAC.toByte()))
            add(VcpTags.PERSONALIZATION, VcpTestVectors.VIN.toByteArray(Charsets.UTF_8))
            add(VcpTags.CHALLENGE, hex(VcpTestVectors.CHALLENGE_HEX))
        }
        assertEquals(VcpTestVectors.SESSION_INFO_META_HEX + "ff", sessionMeta.serialize().toHex())
        assertEquals(
            VcpTestVectors.SESSION_INFO_META_HEX + "ff" + VcpTestVectors.SESSION_INFO_HEX,
            sessionMeta.serialize(hex(VcpTestVectors.SESSION_INFO_HEX)).toHex()
        )
    }

    // ---------------------------------------------------------------------
    // AES-128-GCM
    // ---------------------------------------------------------------------

    @Test
    fun `AES-GCM seal matches the published protocol doc vector`() {
        val metadata = VcpMetadata().apply {
            add(VcpTags.SIGNATURE_TYPE, byteArrayOf(VcpSignatureTypes.AES_GCM_PERSONALIZED.toByte()))
            add(VcpTags.DOMAIN, byteArrayOf(VcpDomain.INFOTAINMENT.toByte()))
            add(VcpTags.PERSONALIZATION, VcpTestVectors.DOC_VIN.toByteArray(Charsets.UTF_8))
            add(VcpTags.EPOCH, hex("4c463f9cc0d3d26906e982ed224adde6"))
            addUint32(VcpTags.EXPIRES_AT, 2655)
            addUint32(VcpTags.COUNTER, 7)
            addUint32(VcpTags.FLAGS, 2)
        }.serialize()
        assertEquals(VcpTestVectors.DOC_METADATA_HEX, metadata.toHex())
        val aad = VcpCrypto.sha256(metadata)
        assertEquals(VcpTestVectors.DOC_AAD_HEX, aad.toHex())

        val sealed = VcpCrypto.aesGcmSeal(
            key = hex(VcpTestVectors.DOC_KEY_HEX),
            nonce = hex(VcpTestVectors.DOC_NONCE_HEX),
            plaintext = hex(VcpTestVectors.DOC_PLAINTEXT_HEX),
            aad = aad
        )
        assertEquals(VcpTestVectors.DOC_SEALED_HEX, (sealed.ciphertext + sealed.tag).toHex())
        assertEquals("38038e8c0f2e", sealed.ciphertext.toHex())
        assertEquals("c228e0ff64991481db3a7bbc133696c5", sealed.tag.toHex())
    }

    @Test
    fun `AES-GCM open round trips and rejects tampered tags`() {
        val key = hex(VcpTestVectors.DOC_KEY_HEX)
        val nonce = hex(VcpTestVectors.DOC_NONCE_HEX)
        val aad = hex(VcpTestVectors.DOC_AAD_HEX)
        val sealed = VcpCrypto.aesGcmSeal(key, nonce, hex(VcpTestVectors.DOC_PLAINTEXT_HEX), aad)

        val opened = VcpCrypto.aesGcmOpen(key, nonce, sealed.ciphertext, aad, sealed.tag)
        assertEquals(VcpTestVectors.DOC_PLAINTEXT_HEX, opened!!.toHex())

        val tamperedTag = sealed.tag.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertNull(VcpCrypto.aesGcmOpen(key, nonce, sealed.ciphertext, aad, tamperedTag))
        val tamperedAad = aad.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() }
        assertNull(VcpCrypto.aesGcmOpen(key, nonce, sealed.ciphertext, tamperedAad, sealed.tag))
    }

    // ---------------------------------------------------------------------
    // 명령 페이로드 · HMAC 명령 벡터
    // ---------------------------------------------------------------------

    @Test
    fun `vcsec command payloads match official tesla-control mapping`() {
        assertEquals(VcpTestVectors.PAYLOAD_UNLOCK_HEX, VcpVcsecCommand.DOOR_UNLOCK.payload().toHex())
        assertEquals(VcpTestVectors.PAYLOAD_TRUNK_OPEN_HEX, VcpVcsecCommand.TRUNK_OPEN.payload().toHex())
        assertEquals(VcpTestVectors.PAYLOAD_TRUNK_CLOSE_HEX, VcpVcsecCommand.TRUNK_CLOSE.payload().toHex())
        assertEquals(VcpTestVectors.PAYLOAD_FRUNK_OPEN_HEX, VcpVcsecCommand.FRUNK_OPEN.payload().toHex())
        // RKE_ACTION_UNLOCK = 0 oneof 값도 반드시 직렬화돼야 한다.
        assertEquals("1000", VcpVcsecCommand.DOOR_UNLOCK.payload().toHex())
    }

    @Test
    fun `HMAC personalized unlock request matches independent vector byte for byte`() {
        val key = parseKey(sec1Pem)
        val session = vectorSession()
        val request = TeslaVcpSigner.buildAuthorizedCommand(
            session = session,
            key = key,
            vin = VcpTestVectors.VIN,
            payload = VcpVcsecCommand.DOOR_UNLOCK.payload(),
            toDomain = VcpDomain.VEHICLE_SECURITY,
            flags = VcpFlags.DEFAULT,
            nowMillis = VECTOR_NOW_MS,
            uuid = hex(VcpTestVectors.COMMAND_UUID_HEX),
            routingAddress = hex(VcpTestVectors.ROUTING_HEX)
        )

        assertEquals(VcpSignatureTypes.HMAC_PERSONALIZED, request.signatureType)
        assertEquals(VcpTestVectors.UNLOCK_META_HEX, request.metadata.toHex())
        assertEquals(VcpTestVectors.UNLOCK_TAG_HEX, request.tag.toHex())
        assertEquals(VcpTestVectors.UNLOCK_REQUEST_HEX, request.bytes.toHex())
        assertEquals(VcpTestVectors.UNLOCK_REQUEST_ID_HEX, request.requestId.toHex())
        assertEquals(7, request.counter)
        assertEquals(2660L, request.expiresAt)
        assertEquals(7, session.counter)

        val parsed = VcpMessages.parseRoutableMessage(request.bytes)
        assertEquals(VcpDomain.VEHICLE_SECURITY, parsed.toDomain)
        assertEquals(VcpTestVectors.ROUTING_HEX, parsed.fromDestination?.routingAddress!!.toHex())
        assertEquals(VcpTestVectors.COMMAND_UUID_HEX, parsed.uuid!!.toHex())
        assertEquals(VcpFlags.DEFAULT, parsed.flags)
        assertArrayEquals(VcpVcsecCommand.DOOR_UNLOCK.payload(), parsed.payload)
        val sig = parsed.signatureData!!
        assertEquals(VcpTestVectors.CLIENT_PUBLIC_HEX, sig.signerPublicKey!!.toHex())
        assertNull(sig.aesGcmDetached)
        val hmac = sig.hmacPersonalized!!
        assertEquals(VcpTestVectors.EPOCH_HEX, hmac.epoch.toHex())
        assertEquals(7, hmac.counter)
        assertEquals(2660L, hmac.expiresAt)
        assertEquals(VcpTestVectors.UNLOCK_TAG_HEX, hmac.tag.toHex())
    }

    @Test
    fun `subsequent command increments counter and follows lifetime`() {
        val key = parseKey(sec1Pem)
        val session = vectorSession()
        TeslaVcpSigner.buildAuthorizedCommand(
            session, key, VcpTestVectors.VIN, VcpVcsecCommand.DOOR_UNLOCK.payload(),
            VcpDomain.VEHICLE_SECURITY, VcpFlags.DEFAULT, VECTOR_NOW_MS,
            uuid = hex(VcpTestVectors.COMMAND_UUID_HEX),
            routingAddress = hex(VcpTestVectors.ROUTING_HEX)
        )
        val second = TeslaVcpSigner.buildAuthorizedCommand(
            session, key, VcpTestVectors.VIN, VcpVcsecCommand.TRUNK_OPEN.payload(),
            VcpDomain.VEHICLE_SECURITY, VcpFlags.DEFAULT, VECTOR_NOW_MS + 3_000L,
            uuid = hex(VcpTestVectors.COMMAND_UUID_HEX),
            routingAddress = hex(VcpTestVectors.ROUTING_HEX)
        )
        assertEquals(8, second.counter)
        assertEquals(2663L, second.expiresAt)
        assertEquals(8, session.counter)
        val parsed = VcpMessages.parseRoutableMessage(second.bytes)
        assertEquals(8, parsed.signatureData!!.hmacPersonalized!!.counter)
        assertArrayEquals(VcpVcsecCommand.TRUNK_OPEN.payload(), parsed.payload)
    }

    @Test
    fun `zero flags are omitted from the authenticated metadata`() {
        val key = parseKey(sec1Pem)
        val request = TeslaVcpSigner.buildAuthorizedCommand(
            session = vectorSession(), key = key, vin = VcpTestVectors.VIN,
            payload = VcpVcsecCommand.DOOR_UNLOCK.payload(),
            toDomain = VcpDomain.VEHICLE_SECURITY, flags = 0, nowMillis = VECTOR_NOW_MS,
            uuid = hex(VcpTestVectors.COMMAND_UUID_HEX),
            routingAddress = hex(VcpTestVectors.ROUTING_HEX)
        )
        assertTrue(request.metadata.toHex().endsWith("050400000007ff"))
        val parsed = VcpMessages.parseRoutableMessage(request.bytes)
        assertEquals(0, parsed.flags)
    }

    // ---------------------------------------------------------------------
    // Detached AES-GCM (도메인이 detached 플래그를 알려 줄 때)
    // ---------------------------------------------------------------------

    @Test
    fun `detached AES-GCM request matches independent vector`() {
        val key = parseKey(sec1Pem)
        val session = vectorSession(flags = VcpSession.FLAG_SUPPORTS_DETACHED_ENCRYPTION)
        assertTrue(session.supportsDetachedEncryption)
        val request = TeslaVcpSigner.buildAuthorizedCommand(
            session = session, key = key, vin = VcpTestVectors.VIN,
            payload = VcpVcsecCommand.TRUNK_OPEN.payload(),
            toDomain = VcpDomain.VEHICLE_SECURITY, flags = VcpFlags.DEFAULT,
            nowMillis = VECTOR_NOW_MS,
            uuid = hex(VcpTestVectors.COMMAND_UUID_HEX),
            routingAddress = hex(VcpTestVectors.ROUTING_HEX),
            nonce = hex("a0a1a2a3a4a5a6a7a8a9aaab")
        )
        assertEquals(VcpSignatureTypes.AES_GCM_DETACHED, request.signatureType)
        assertEquals(VcpTestVectors.DETACHED_META_HEX, request.metadata.toHex())
        assertEquals(VcpTestVectors.DETACHED_REQUEST_HEX, request.bytes.toHex())
        assertEquals(VcpTestVectors.DETACHED_REQUEST_ID_HEX, request.requestId.toHex())
        assertEquals(VcpTestVectors.DETACHED_TAG_HEX, request.tag.toHex())

        val parsed = VcpMessages.parseRoutableMessage(request.bytes)
        val detached = parsed.signatureData!!.aesGcmDetached!!
        assertEquals("2200", detached.prefix.toHex())
        assertEquals(7, detached.counter)
        assertEquals(2660L, detached.expiresAt)
        assertEquals("a0a1a2a3a4a5a6a7a8a9aaab", detached.nonce.toHex())
        // 암호문은 안쪽 페이로드(0801 → 28 01)의 암호문이어야 한다.
        assertEquals(VcpTestVectors.DETACHED_REQUEST_HEX, request.bytes.toHex())
    }

    @Test
    fun `detached falls back to HMAC when the command cannot be split`() {
        val key = parseKey(sec1Pem)
        val session = vectorSession(flags = VcpSession.FLAG_SUPPORTS_DETACHED_ENCRYPTION)
        // RKEAction은 oneof enum(varint) 필드라 Go EncryptDetach처럼 나눌 수 없다 → HMAC 경로.
        val request = TeslaVcpSigner.buildAuthorizedCommand(
            session = session, key = key, vin = VcpTestVectors.VIN,
            payload = VcpVcsecCommand.DOOR_UNLOCK.payload(),
            toDomain = VcpDomain.VEHICLE_SECURITY, flags = VcpFlags.DEFAULT,
            nowMillis = VECTOR_NOW_MS,
            uuid = hex(VcpTestVectors.COMMAND_UUID_HEX),
            routingAddress = hex(VcpTestVectors.ROUTING_HEX),
            nonce = hex("a0a1a2a3a4a5a6a7a8a9aaab")
        )
        assertEquals(VcpSignatureTypes.HMAC_PERSONALIZED, request.signatureType)
        assertEquals(VcpTestVectors.UNLOCK_REQUEST_HEX, request.bytes.toHex())
    }

    // ---------------------------------------------------------------------
    // 차량 응답 복호화
    // ---------------------------------------------------------------------

    @Test
    fun `response metadata and AES-GCM response decryption match independent vector`() {
        val metadata = TeslaVcpSigner.responseMetadata(
            vin = VcpTestVectors.VIN,
            fromDomain = VcpDomain.VEHICLE_SECURITY,
            counter = 1,
            responseFlags = 0,
            requestId = hex(VcpTestVectors.UNLOCK_REQUEST_ID_HEX),
            fault = 0
        )
        assertEquals(VcpTestVectors.RESPONSE_META_HEX, metadata.toHex())

        val response = VcpMessages.parseRoutableMessage(hex(VcpTestVectors.RESPONSE_MESSAGE_HEX))
        assertEquals(VcpDomain.VEHICLE_SECURITY, response.fromDomain)
        assertNotNull(response.signatureData?.aesGcmResponse)
        val plaintext = TeslaVcpSigner.decryptResponse(
            session = vectorSession(),
            vin = VcpTestVectors.VIN,
            response = response,
            requestId = hex(VcpTestVectors.UNLOCK_REQUEST_ID_HEX)
        )
        assertNotNull(plaintext)
        assertEquals(VcpTestVectors.RESPONSE_PLAINTEXT_HEX, plaintext!!.toHex())

        val vcsec = VcpMessages.parseVcsecResponse(plaintext)
        assertEquals(VcpOperationStatus.OK, vcsec.commandOperationStatus)
        assertNull(vcsec.nominalErrorCode)
    }

    @Test
    fun `response decryption returns null for wrong request id or tampered ciphertext`() {
        val response = VcpMessages.parseRoutableMessage(hex(VcpTestVectors.RESPONSE_MESSAGE_HEX))
        val wrongId = hex(VcpTestVectors.UNLOCK_REQUEST_ID_HEX).copyOf().also { it[0] = 9 }
        assertNull(TeslaVcpSigner.decryptResponse(vectorSession(), VcpTestVectors.VIN, response, wrongId))

        val tampered = response.copy(payload = response.payload!!.copyOf().also { it[0] = (it[0].toInt() xor 0x01).toByte() })
        assertNull(
            TeslaVcpSigner.decryptResponse(
                vectorSession(), VcpTestVectors.VIN, tampered, hex(VcpTestVectors.UNLOCK_REQUEST_ID_HEX)
            )
        )
    }

    @Test
    fun `plaintext response payload is returned as is when no GCM signature is present`() {
        val response = VcpRoutableMessage(payload = byteArrayOf(1, 2, 3))
        assertArrayEquals(
            byteArrayOf(1, 2, 3),
            TeslaVcpSigner.decryptResponse(vectorSession(), VcpTestVectors.VIN, response, byteArrayOf(8))
        )
    }

    // ---------------------------------------------------------------------
    // VCSEC 응답 해석
    // ---------------------------------------------------------------------

    @Test
    fun `vcsec response parses command status and nominal error`() {
        // FromVCSECMessage { commandStatus { operationStatus = WAIT(1) } }
        val wait = ProtoWriter().apply { message(4, ProtoWriter().apply { uint32(1, 1) }.toByteArray()) }.toByteArray()
        val waitStatus = VcpMessages.parseVcsecResponse(wait)
        assertEquals(VcpOperationStatus.WAIT, waitStatus.commandOperationStatus)
        assertNull(waitStatus.nominalErrorCode)

        // FromVCSECMessage { nominalError { genericError = VEHICLE_NOT_IN_PARK(5) } }
        val nominal = ProtoWriter().apply {
            message(46, ProtoWriter().apply { uint32(1, 5) }.toByteArray())
        }.toByteArray()
        val nominalStatus = VcpMessages.parseVcsecResponse(nominal)
        assertEquals(5, nominalStatus.nominalErrorCode)
        assertNull(nominalStatus.commandOperationStatus)

        // 빈 메시지 = 성공 (protocol.md)
        val empty = VcpMessages.parseVcsecResponse(ByteArray(0))
        assertNull(empty.commandOperationStatus)
        assertNull(empty.nominalErrorCode)
    }

    @Test
    fun `session info parser applies proto3 defaults for omitted fields`() {
        val info = VcpMessages.parseSessionInfo(hex(VcpTestVectors.SESSION_INFO_HEX))
        assertEquals(6, info.counter)
        assertEquals(VcpTestVectors.VEHICLE_PUBLIC_HEX, info.publicKey.toHex())
        assertEquals(VcpTestVectors.EPOCH_HEX, info.epoch.toHex())
        assertEquals(2650L, info.clockTime)
        assertEquals(0, info.status)
        assertEquals(0, info.handle)
        assertEquals(0, info.flags)
    }
}
