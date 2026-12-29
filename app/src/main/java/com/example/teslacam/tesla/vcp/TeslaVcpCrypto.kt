package com.example.teslacam.tesla.vcp

import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.security.MessageDigest
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** 테슬라 VCP 메타데이터 TLV(태그-길이-값) 직렬화. `protocol.md` Metadata serialization 그대로다. */
class VcpMetadata {
    private val out = ByteArrayOutputStream()

    fun add(tag: Int, value: ByteArray) {
        if (value.size > 255) throw VcpProtocolException("metadata field too long")
        out.write(tag and 0xFF)
        out.write(value.size and 0xFF)
        out.write(value)
    }

    fun addUint32(tag: Int, value: Int) = add(tag, ProtoReader.bigEndian32(value))

    fun addUint32(tag: Int, value: Long) = add(tag, ProtoReader.bigEndian32(value.toInt()))

    /** 메타데이터 + 종료 바이트(0xFF) + [payload]. Go의 `metadata.Checksum`과 같은 바이트열이다. */
    fun serialize(payload: ByteArray = EMPTY): ByteArray {
        val base = out.toByteArray()
        val result = ByteArray(base.size + 1 + payload.size)
        System.arraycopy(base, 0, result, 0, base.size)
        result[base.size] = VcpTags.END.toByte()
        System.arraycopy(payload, 0, result, base.size + 1, payload.size)
        return result
    }

    companion object {
        private val EMPTY = ByteArray(0)
    }
}

/** NIST P-256(secp256r1, prime256v1) 곡선 연산 — 개인키에서 공개키를 유도하고 ECDH를 계산한다. */
internal object P256Curve {
    val P: BigInteger = BigInteger("ffffffff00000001000000000000000000000000ffffffffffffffffffffffff", 16)
    private val A: BigInteger = P.subtract(BigInteger.valueOf(3))
    private val B: BigInteger = BigInteger("5ac635d8aa3a93e7b3ebbd55769886bc651d06b0cc53b0f63bce3c3e27d2604b", 16)
    val N: BigInteger = BigInteger("ffffffff00000000ffffffffffffffffbce6faada7179e84f3b9cac2fc632551", 16)
    private val GX: BigInteger = BigInteger("6b17d1f2e12c4247f8bce6e563a440f277037d812deb33a0f4a13945d898c296", 16)
    private val GY: BigInteger = BigInteger("4fe342e2fe1a7f9b8ee7eb4a7c0f9e162bce33576b315ececbb6406837bf51f5", 16)

    data class Point(val x: BigInteger, val y: BigInteger)

    fun isOnCurve(x: BigInteger, y: BigInteger): Boolean {
        if (x.signum() < 0 || x >= P || y.signum() < 0 || y >= P) return false
        val left = y.multiply(y).mod(P)
        val right = x.multiply(x).multiply(x).add(A.multiply(x)).add(B).mod(P)
        return left == right
    }

    /** 점 덧셈. 무한원점(null)을 항등원으로 쓴다. */
    fun add(p: Point?, q: Point?): Point? {
        if (p == null) return q
        if (q == null) return p
        if (p.x == q.x) {
            return if (p.y == q.y) double(p) else null
        }
        val lambda = q.y.subtract(p.y).mod(P)
            .multiply(q.x.subtract(p.x).mod(P).modInverse(P)).mod(P)
        val x3 = lambda.multiply(lambda).subtract(p.x).subtract(q.x).mod(P)
        val y3 = lambda.multiply(p.x.subtract(x3)).subtract(p.y).mod(P)
        return Point(x3, y3)
    }

    fun double(p: Point?): Point? {
        if (p == null || p.y.signum() == 0) return null
        val lambda = p.x.multiply(p.x).multiply(BigInteger.valueOf(3)).add(A).mod(P)
            .multiply(p.y.shiftLeft(1).mod(P).modInverse(P)).mod(P)
        val x3 = lambda.multiply(lambda).subtract(p.x.shiftLeft(1)).mod(P)
        val y3 = lambda.multiply(p.x.subtract(x3)).subtract(p.y).mod(P)
        return Point(x3, y3)
    }

    fun multiply(k: BigInteger, point: Point): Point? {
        if (k.signum() <= 0) return null
        var result: Point? = null
        var addend: Point? = point
        var scalar = k
        while (scalar.signum() > 0) {
            if (scalar.testBit(0)) result = add(result, addend)
            addend = double(addend)
            scalar = scalar.shiftRight(1)
        }
        return result
    }

    fun multiplyBase(k: BigInteger): Point? = multiply(k, Point(GX, GY))

    fun decodeUncompressed(bytes: ByteArray): Point? {
        if (bytes.size != 65 || bytes[0] != 0x04.toByte()) return null
        val x = BigInteger(1, bytes.copyOfRange(1, 33))
        val y = BigInteger(1, bytes.copyOfRange(33, 65))
        if (!isOnCurve(x, y)) return null
        return Point(x, y)
    }

    fun encodeUncompressed(point: Point): ByteArray =
        byteArrayOf(0x04) + toFixed32(point.x) + toFixed32(point.y)

    fun toFixed32(value: BigInteger): ByteArray {
        val raw = value.toByteArray()
        val out = ByteArray(32)
        if (raw.size <= 32) {
            System.arraycopy(raw, 0, out, 32 - raw.size, raw.size)
        } else {
            System.arraycopy(raw, raw.size - 32, out, 0, 32)
        }
        return out
    }
}

/** 해석된 EC P-256 개인키. 개인 스칼라는 로그·문자열 변환 없이 메모리에만 둔다. */
class VcpEcKey internal constructor(
    val privateScalar: BigInteger,
    val publicKeyUncompressed: ByteArray
)

enum class VcpKeyError {
    EMPTY,
    NOT_PEM,
    UNSUPPORTED_BLOCK,
    INVALID_DER,
    NOT_P256,
    INVALID_PRIVATE_KEY,
    PUBLIC_KEY_MISMATCH
}

sealed class VcpKeyParseResult {
    data class Success(val key: VcpEcKey) : VcpKeyParseResult()
    data class Failure(val error: VcpKeyError) : VcpKeyParseResult()
}

/**
 * 가상 키 개인키 PEM 해석기.
 *
 * - PKCS#8(`-----BEGIN PRIVATE KEY-----`)과 SEC1(`-----BEGIN EC PRIVATE KEY-----`) 둘 다 지원한다.
 * - EC P-256(prime256v1, OID 1.2.840.10045.3.1.7)만 허용한다. RSA·다른 곡선·명시적 곡선 파라미터는 거부.
 * - PEM 안에 공개키가 들어 있으면 개인키로 유도한 공개키와 일치하는지 확인한다.
 */
object VcpKeyParser {
    private const val OID_EC_PUBLIC_KEY = "1.2.840.10045.2.1"
    private const val OID_PRIME256V1 = "1.2.840.10045.3.1.7"

    private val PEM_BLOCK = Regex(
        "-----BEGIN ([A-Z0-9 ]+)-----([\\s\\S]*?)-----END \\1-----"
    )

    fun parsePem(pem: String): VcpKeyParseResult {
        val text = pem.trim()
        if (text.isEmpty()) return VcpKeyParseResult.Failure(VcpKeyError.EMPTY)
        val blocks = PEM_BLOCK.findAll(text).map { match ->
            match.groupValues[1].trim() to match.groupValues[2]
        }.toList()
        if (blocks.isEmpty()) return VcpKeyParseResult.Failure(VcpKeyError.NOT_PEM)

        val paramsOid = blocks.firstOrNull { it.first == "EC PARAMETERS" }?.let { block ->
            val der = decodeBase64(block.second) ?: return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
            val oid = try {
                val tlv = Asn1Reader(der).read()
                if (tlv.tag == TAG_OID) oidToString(tlv.value) else null
            } catch (e: Exception) {
                null
            }
            oid
        }

        val pkcs8 = blocks.firstOrNull { it.first == "PRIVATE KEY" }
        val sec1 = blocks.firstOrNull { it.first == "EC PRIVATE KEY" }
        return when {
            pkcs8 != null -> parsePkcs8(decodeBase64(pkcs8.second))
            sec1 != null -> parseSec1Der(decodeBase64(sec1.second), paramsOid)
            else -> VcpKeyParseResult.Failure(VcpKeyError.UNSUPPORTED_BLOCK)
        }
    }

    private fun decodeBase64(body: String): ByteArray? {
        val compact = body.filterNot { it.isWhitespace() }
        if (compact.isEmpty()) return null
        return try {
            Base64.getDecoder().decode(compact)
        } catch (e: IllegalArgumentException) {
            null
        }
    }

    private fun parsePkcs8(der: ByteArray?): VcpKeyParseResult {
        if (der == null) return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
        val (algOid, curveOid, privateKeyOctets) = try {
            val root = Asn1Reader(der).read()
            if (root.tag != TAG_SEQUENCE) return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
            val kids = root.children()
            if (kids.size < 3 || kids[0].tag != TAG_INTEGER || kids[1].tag != TAG_SEQUENCE || kids[2].tag != TAG_OCTET_STRING) {
                return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
            }
            val algKids = kids[1].children()
            if (algKids.size < 2 || algKids[0].tag != TAG_OID) {
                return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
            }
            val alg = oidToString(algKids[0].value)
            // 곡선 파라미터는 namedCurve OID여야 한다(명시적 파라미터 SEQUENCE는 지원하지 않음).
            if (algKids[1].tag != TAG_OID) return VcpKeyParseResult.Failure(VcpKeyError.NOT_P256)
            Triple(alg, oidToString(algKids[1].value), kids[2].value)
        } catch (e: Exception) {
            return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
        }
        if (algOid != OID_EC_PUBLIC_KEY) return VcpKeyParseResult.Failure(VcpKeyError.NOT_P256)
        if (curveOid != OID_PRIME256V1) return VcpKeyParseResult.Failure(VcpKeyError.NOT_P256)
        return parseSec1Der(privateKeyOctets, curveOid)
    }

    private fun parseSec1Der(der: ByteArray?, hintCurveOid: String?): VcpKeyParseResult {
        if (der == null) return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
        val parsed = try {
            val root = Asn1Reader(der).read()
            if (root.tag != TAG_SEQUENCE) return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
            val kids = root.children()
            if (kids.size < 2 || kids[0].tag != TAG_INTEGER || kids[1].tag != TAG_OCTET_STRING) {
                return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
            }
            var curveOid = hintCurveOid
            var embeddedPublic: ByteArray? = null
            for (extra in kids.drop(2)) {
                when (extra.tag) {
                    TAG_CONTEXT_0 -> {
                        // [0] parameters: namedCurve OID만 허용.
                        val inner = Asn1Reader(extra.value).read()
                        if (inner.tag != TAG_OID) return VcpKeyParseResult.Failure(VcpKeyError.NOT_P256)
                        curveOid = oidToString(inner.value)
                    }
                    TAG_CONTEXT_1 -> {
                        // [1] publicKey: BIT STRING(0x03) 또는 내용을 바로 담은 형태.
                        val inner = if (extra.value.isNotEmpty() && extra.value[0].toInt() == TAG_BIT_STRING) {
                            Asn1Reader(extra.value).read()
                        } else {
                            null
                        }
                        if (inner != null && inner.value.isNotEmpty() && inner.value[0].toInt() == 0) {
                            embeddedPublic = inner.value.copyOfRange(1, inner.value.size)
                        }
                    }
                    else -> Unit
                }
            }
            Triple(curveOid, BigInteger(1, kids[1].value), embeddedPublic)
        } catch (e: Exception) {
            return VcpKeyParseResult.Failure(VcpKeyError.INVALID_DER)
        }
        val (curveOid, scalar, embeddedPublic) = parsed
        if (curveOid != OID_PRIME256V1) return VcpKeyParseResult.Failure(VcpKeyError.NOT_P256)
        if (scalar.signum() <= 0 || scalar >= P256Curve.N) {
            return VcpKeyParseResult.Failure(VcpKeyError.INVALID_PRIVATE_KEY)
        }
        val point = P256Curve.multiplyBase(scalar)
            ?: return VcpKeyParseResult.Failure(VcpKeyError.INVALID_PRIVATE_KEY)
        val publicBytes = P256Curve.encodeUncompressed(point)
        if (embeddedPublic != null && !embeddedPublic.contentEquals(publicBytes)) {
            return VcpKeyParseResult.Failure(VcpKeyError.PUBLIC_KEY_MISMATCH)
        }
        return VcpKeyParseResult.Success(VcpEcKey(scalar, publicBytes))
    }

    private const val TAG_INTEGER = 0x02
    private const val TAG_BIT_STRING = 0x03
    private const val TAG_OCTET_STRING = 0x04
    private const val TAG_OID = 0x06
    private const val TAG_SEQUENCE = 0x30
    private const val TAG_CONTEXT_0 = 0xA0
    private const val TAG_CONTEXT_1 = 0xA1

    private class Asn1(val tag: Int, val value: ByteArray) {
        fun children(): List<Asn1> {
            val reader = Asn1Reader(value)
            val list = ArrayList<Asn1>()
            while (reader.hasMore()) list += reader.read()
            return list
        }
    }

    private class Asn1Reader(private val data: ByteArray) {
        private var pos = 0

        fun hasMore(): Boolean = pos < data.size

        fun read(): Asn1 {
            if (pos + 2 > data.size) throw VcpProtocolException("truncated DER")
            val tag = data[pos++].toInt() and 0xFF
            var length = data[pos++].toInt() and 0xFF
            if (length and 0x80 != 0) {
                val count = length and 0x7F
                if (count == 0 || count > 3 || pos + count > data.size) throw VcpProtocolException("bad DER length")
                length = 0
                repeat(count) {
                    length = (length shl 8) or (data[pos++].toInt() and 0xFF)
                }
            }
            if (length < 0 || pos + length > data.size) throw VcpProtocolException("truncated DER value")
            val value = data.copyOfRange(pos, pos + length)
            pos += length
            return Asn1(tag, value)
        }
    }

    private fun oidToString(value: ByteArray): String {
        if (value.isEmpty()) return ""
        val out = StringBuilder()
        val first = value[0].toInt() and 0xFF
        out.append(first / 40).append('.').append(first % 40)
        var acc = 0
        for (i in 1 until value.size) {
            val b = value[i].toInt() and 0xFF
            acc = (acc shl 7) or (b and 0x7F)
            if ((b and 0x80) == 0) {
                out.append('.').append(acc)
                acc = 0
            }
        }
        return out.toString()
    }
}

/** VCP 암호 연산(JCA 표준 구현 — JVM과 Android API 26+에서 동일하게 동작). */
object VcpCrypto {
    const val SESSION_INFO_LABEL = "session info"
    const val COMMAND_AUTH_LABEL = "authenticated command"
    const val SHARED_KEY_SIZE = 16
    const val NONCE_SIZE = 12
    const val TAG_SIZE = 16

    fun sha1(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-1").digest(data)

    fun sha256(data: ByteArray): ByteArray = MessageDigest.getInstance("SHA-256").digest(data)

    fun hmacSha256(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    /** 세션 키 K로부터 용도별 하위 키: HMAC-SHA256(K, label). */
    fun subkey(sessionKey: ByteArray, label: String): ByteArray =
        hmacSha256(sessionKey, label.toByteArray(Charsets.UTF_8))

    /**
     * ECDH P-256 키 합의 → 세션 키.
     * K = SHA1(BIG_ENDIAN(Sx, 32))[:16]. 차량 공개키가 P-256 비압축점이 아니면 null.
     */
    fun sessionKey(key: VcpEcKey, verifierPublicKey: ByteArray): ByteArray? {
        val point = P256Curve.decodeUncompressed(verifierPublicKey) ?: return null
        val shared = P256Curve.multiply(key.privateScalar, point) ?: return null
        val x = P256Curve.toFixed32(shared.x)
        return sha1(x).copyOfRange(0, SHARED_KEY_SIZE)
    }

    data class Sealed(val ciphertext: ByteArray, val tag: ByteArray)

    /** AES-128-GCM 봉인. ciphertext와 16바이트 태그를 나눠 돌려준다. */
    fun aesGcmSeal(key: ByteArray, nonce: ByteArray, plaintext: ByteArray, aad: ByteArray): Sealed {
        require(key.size == SHARED_KEY_SIZE) { "AES-GCM key must be 16 bytes" }
        require(nonce.size == NONCE_SIZE) { "AES-GCM nonce must be 12 bytes" }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_SIZE * 8, nonce))
        cipher.updateAAD(aad)
        val out = cipher.doFinal(plaintext)
        val ctLength = out.size - TAG_SIZE
        return Sealed(out.copyOfRange(0, ctLength), out.copyOfRange(ctLength, out.size))
    }

    /** AES-128-GCM 개봉. 태그 검증 실패·길이 오류면 null. */
    fun aesGcmOpen(
        key: ByteArray,
        nonce: ByteArray,
        ciphertext: ByteArray,
        aad: ByteArray,
        tag: ByteArray
    ): ByteArray? {
        if (key.size != SHARED_KEY_SIZE || nonce.size != NONCE_SIZE || tag.size != TAG_SIZE) return null
        return try {
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_SIZE * 8, nonce))
            cipher.updateAAD(aad)
            cipher.doFinal(ciphertext + tag)
        } catch (e: Exception) {
            null
        }
    }

    fun constantTimeEquals(a: ByteArray, b: ByteArray): Boolean = MessageDigest.isEqual(a, b)
}
