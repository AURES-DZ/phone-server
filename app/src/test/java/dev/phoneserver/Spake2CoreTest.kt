package dev.phoneserver

import org.junit.Assert.assertEquals
import org.junit.Test
import java.math.BigInteger

/**
 * Pins [Spake2Core] against vectors from an independent Python prototype of the same
 * BoringSSL SPAKE25519 construction (Edwards25519 affine arithmetic, SHA-512 transcript,
 * HKDF-SHA-256, AES-128-GCM), which also cross-checked the M/N points against BoringSSL's
 * published decimal coordinates and group orders, and HKDF against the RFC 5869 vector.
 * Only the two-argument assertEquals form is used.
 */
class Spake2CoreTest {

    private fun hex(bytes: ByteArray): String = bytes.joinToString("") { "%02x".format(it) }

    private fun unhex(text: String): ByteArray {
        val out = ByteArray(text.length / 2)
        for (i in out.indices) {
            out[i] = ((Character.digit(text[2 * i], 16) shl 4) + Character.digit(text[2 * i + 1], 16)).toByte()
        }
        return out
    }

    // ===== spec-shaped exchange: adb names (incl. NUL) + code||exporter password =================

    @Test fun adbVectorBothSidesDeriveThePinnedKeyAndWrongCodeDiverges() {
        val exporter = ByteArray(64) { it.toByte() }
        val password = Spake2Core.passwordMaterialForCode("515-109", exporter)
        assertEquals("353135313039" + hex(exporter), hex(password!!))
        val aliceSeed = ByteArray(64) { it.toByte() }
        val bobSeed = ByteArray(64) { (64 + it).toByte() }

        val aliceMessage = Spake2Core.generateMessage(
            Spake2Core.Role.ALICE, Spake2Core.CLIENT_NAME, Spake2Core.SERVER_NAME, password, aliceSeed,
        )
        assertEquals("25a7c3ee31f5990031a946e8e80218e8522fbbee294176f4b7d3fcf7a4bba59a", hex(aliceMessage!!))
        val bobMessage = Spake2Core.generateMessage(
            Spake2Core.Role.BOB, Spake2Core.SERVER_NAME, Spake2Core.CLIENT_NAME, password, bobSeed,
        )
        assertEquals("d5e0205b4e2d2e38b24ffe6a0e32de6c9ddda87c4224935975a95b9360df13f3", hex(bobMessage!!))

        val aliceKey = Spake2Core.processMessage(
            Spake2Core.Role.ALICE, Spake2Core.CLIENT_NAME, Spake2Core.SERVER_NAME,
            aliceMessage!!, password, aliceSeed, bobMessage!!,
        )
        val bobKey = Spake2Core.processMessage(
            Spake2Core.Role.BOB, Spake2Core.SERVER_NAME, Spake2Core.CLIENT_NAME,
            bobMessage!!, password, bobSeed, aliceMessage!!,
        )
        val expectedKey = "90383a7b5967925ca22eefb41952a1f5a0a10230ce7788791414c3580bd3761e" +
            "0163cc8c6ed8db00ee1cb9c1068d8b39802e2233340f9315a8552ed571416d50"
        assertEquals(expectedKey, hex(aliceKey!!))
        assertEquals(expectedKey, hex(bobKey!!))
        assertEquals(hex(aliceKey!!), hex(bobKey!!))

        // A wrong code (same exporter) derives a different key on the client side.
        val wrongPassword = Spake2Core.passwordMaterialForCode("515110", exporter)!!
        val wrongKey = Spake2Core.processMessage(
            Spake2Core.Role.ALICE, Spake2Core.CLIENT_NAME, Spake2Core.SERVER_NAME,
            aliceMessage!!, wrongPassword, aliceSeed, bobMessage!!,
        )
        val expectedWrong = "09b64cf0b6aa29155fbd8b9e3693555de9d6d09bed63050b397579ad874ac15" +
            "6382fca91bf0dd440745ccd2e5a1b61c72efb6d639a69ef796501f9f6e9539dd7"
        assertEquals(expectedWrong, hex(wrongKey!!))
        assertEquals(false, hex(wrongKey!!) == hex(aliceKey!!))

        // HKDF peer-info key and the local confirmation MACs follow from the same material.
        assertEquals("b8963bbbf22e0b62eba13d87c7641be5", hex(Spake2Core.peerInfoKey(aliceKey!!)!!))
        assertEquals(
            "fa6c71a3e1869b5bb23b38e71dac18c97b8eeedf293a00e1993f4db2939c286b",
            hex(Spake2Core.clientConfirmationMac(aliceKey!!)!!),
        )
        assertEquals(
            "68ccbcafc3e26e3a2b43a02dad8e947eaea9322a437673ce0a9f0cbb303494a2",
            hex(Spake2Core.serverConfirmationMac(aliceKey!!)!!),
        )
        assertEquals(
            false,
            hex(Spake2Core.clientConfirmationMac(wrongKey!!)!!) == hex(Spake2Core.clientConfirmationMac(aliceKey!!)!!),
        )
    }

    @Test fun genericVectorWithRawPasswordMaterialAlsoAgreesOnBothSides() {
        val aliceName = "alice".toByteArray(Charsets.US_ASCII)
        val bobName = "bob".toByteArray(Charsets.US_ASCII)
        val password = "123456".toByteArray(Charsets.US_ASCII)
        val aliceSeed = ByteArray(64) { 0x11.toByte() }
        val bobSeed = ByteArray(64) { 0x22.toByte() }

        val aliceMessage = Spake2Core.generateMessage(
            Spake2Core.Role.ALICE, aliceName, bobName, password, aliceSeed,
        )!!
        assertEquals("0217169d8949c1dc9fb329389e4ac43642ffe40e30c40937c80baf364c0bc837", hex(aliceMessage))
        val bobMessage = Spake2Core.generateMessage(
            Spake2Core.Role.BOB, bobName, aliceName, password, bobSeed,
        )!!
        assertEquals("711caacf0a733bad2eb43ee53459aee57f773c5cd93d83c2cbfe7ff056b4a28e", hex(bobMessage))

        val aliceKey = Spake2Core.processMessage(
            Spake2Core.Role.ALICE, aliceName, bobName, aliceMessage, password, aliceSeed, bobMessage,
        )!!
        val bobKey = Spake2Core.processMessage(
            Spake2Core.Role.BOB, bobName, aliceName, bobMessage, password, bobSeed, aliceMessage,
        )!!
        val expectedKey = "8129711095fca863696e0fb3495740248e1ef40d2bdf4e803c24bcaf731b1ea1b4c" +
            "55b2acb38066958be87bc741b2024927bf154da5cdb03c49cb2f22c160168"
        assertEquals(expectedKey, hex(aliceKey))
        assertEquals(expectedKey, hex(bobKey))

        val wrongKey = Spake2Core.processMessage(
            Spake2Core.Role.ALICE, aliceName, bobName, aliceMessage,
            "123457".toByteArray(Charsets.US_ASCII), aliceSeed, bobMessage,
        )!!
        assertEquals(
            "dec601ebe76dba578932812d46591bf8d1c6d3e303d243b2531ba5e6c4df1949cea6c2917693" +
                "58a4d71d768bb3ad3eabc0f7d1af31f6243568013988a60d46ad",
            hex(wrongKey),
        )
        assertEquals("94f142d9ff4135f89d17fb5c8cd74ac4", hex(Spake2Core.peerInfoKey(aliceKey)!!))
    }

    @Test fun malformedExchangeInputsFailClosed() {
        val aliceName = "alice".toByteArray(Charsets.US_ASCII)
        val bobName = "bob".toByteArray(Charsets.US_ASCII)
        val password = "123456".toByteArray(Charsets.US_ASCII)
        val seed = ByteArray(64) { 0x11.toByte() }
        val message = Spake2Core.generateMessage(Spake2Core.Role.ALICE, aliceName, bobName, password, seed)!!

        // A peer message that is not a curve point, or is the wrong size, yields no key.
        assertEquals(
            null,
            Spake2Core.processMessage(
                Spake2Core.Role.BOB, bobName, aliceName, message, password, seed, ByteArray(32) { (-1).toByte() },
            ),
        )
        assertEquals(
            null,
            Spake2Core.processMessage(
                Spake2Core.Role.BOB, bobName, aliceName, message, password, seed, ByteArray(31) { 0x22.toByte() },
            ),
        )
        // Empty password material and a short ephemeral seed never produce a message.
        assertEquals(
            null,
            Spake2Core.generateMessage(Spake2Core.Role.ALICE, aliceName, bobName, ByteArray(0), seed),
        )
        assertEquals(
            null,
            Spake2Core.generateMessage(Spake2Core.Role.ALICE, aliceName, bobName, password, ByteArray(63)),
        )
        // A tampered (still decodable) peer point derives a different key, never the honest one.
        val bobSeed = ByteArray(64) { 0x22.toByte() }
        val honestBobMessage = Spake2Core.generateMessage(
            Spake2Core.Role.BOB, bobName, aliceName, password, bobSeed,
        )!!
        val honestKey = Spake2Core.processMessage(
            Spake2Core.Role.ALICE, aliceName, bobName, message, password, seed, honestBobMessage,
        )!!
        val tampered = honestBobMessage.copyOf()
        tampered[0] = (tampered[0].toInt() xor 1).toByte()
        val tamperedKey = Spake2Core.processMessage(
            Spake2Core.Role.ALICE, aliceName, bobName, message, password, seed, tampered,
        )
        assertEquals(false, tamperedKey != null && hex(tamperedKey) == hex(honestKey))
    }

    // ===== HKDF =================================================================================

    @Test fun hkdfMatchesRfc5869Case1() {
        val ikm = ByteArray(22) { 0x0b.toByte() }
        val salt = ByteArray(13) { it.toByte() }
        val info = ByteArray(10) { (0xf0 + it).toByte() }
        assertEquals(
            "3cb25f25faacd57a90434f64d0362f2a2d2d0a90cf1a5a4c5db02d56ecc4c5b" +
                "f34007208d5b887185865",
            hex(Spake2Core.hkdfSha256(ikm, salt, info, 42)!!),
        )
        // Null salt means 32 zero bytes (the AOSP peer-info derivation); length bounds fail closed.
        assertEquals(
            hex(Spake2Core.hkdfSha256(ikm, ByteArray(32), info, 16)!!),
            hex(Spake2Core.hkdfSha256(ikm, null, info, 16)!!),
        )
        assertEquals(null, Spake2Core.hkdfSha256(ByteArray(0), salt, info, 16))
        assertEquals(null, Spake2Core.hkdfSha256(ikm, salt, info, 0))
        assertEquals(null, Spake2Core.hkdfSha256(ikm, salt, info, 255 * 32 + 1))
        assertEquals(null, Spake2Core.peerInfoKey(ByteArray(0)))
        assertEquals(null, Spake2Core.hmacSha256(ByteArray(0), byteArrayOf(1)))
        assertEquals(null, Spake2Core.clientConfirmationMac(ByteArray(0)))
    }

    // ===== points =================================================================================

    @Test fun pointEncodingsRoundTripAndGroupOrderHolds() {
        assertEquals(
            Spake2Core.POINT_M_ENCODED_HEX,
            hex(Spake2Core.encodePoint(Spake2Core.decodePoint(unhex(Spake2Core.POINT_M_ENCODED_HEX))!!)!!),
        )
        assertEquals(
            Spake2Core.POINT_N_ENCODED_HEX,
            hex(Spake2Core.encodePoint(Spake2Core.decodePoint(unhex(Spake2Core.POINT_N_ENCODED_HEX))!!)!!),
        )
        assertEquals(
            Spake2Core.BASE_POINT_ENCODED_HEX,
            hex(Spake2Core.encodePoint(Spake2Core.basePoint()!!)!!),
        )
        val identityHex = "01" + "00".repeat(31)
        assertEquals(identityHex, hex(Spake2Core.encodePoint(Spake2Core.IDENTITY_POINT)!!))
        assertEquals(
            identityHex,
            hex(Spake2Core.encodePoint(Spake2Core.scalarMult(Spake2Core.basePoint()!!, Spake2Core.GROUP_ORDER)!!)!!),
        )
        assertEquals(
            identityHex,
            hex(Spake2Core.encodePoint(Spake2Core.scalarMult(Spake2Core.basePoint()!!, BigInteger.ZERO)!!)!!),
        )
        // Non-canonical / malformed encodings fail closed.
        assertEquals(null, Spake2Core.decodePoint(ByteArray(32) { (-1).toByte() }))
        assertEquals(null, Spake2Core.decodePoint(ByteArray(31)))
        assertEquals(null, Spake2Core.scalarMult(Spake2Core.basePoint()!!, BigInteger("-1")))
        assertEquals(null, Spake2Core.encodePoint(Spake2Core.Point(BigInteger.ONE, BigInteger.ONE)))
    }

    // ===== pairing code + password material =======================================================

    @Test fun pairingCodeNormalizationAndPasswordMaterial() {
        assertEquals("515109", Spake2Core.normalizePairingCode("515109"))
        assertEquals("515109", Spake2Core.normalizePairingCode(" 515 109 "))
        assertEquals("515109", Spake2Core.normalizePairingCode("515-109"))
        assertEquals("515109", Spake2Core.normalizePairingCode("51 51-09"))
        assertEquals(null, Spake2Core.normalizePairingCode(null))
        assertEquals(null, Spake2Core.normalizePairingCode(""))
        assertEquals(null, Spake2Core.normalizePairingCode("51510"))
        assertEquals(null, Spake2Core.normalizePairingCode("5151090"))
        assertEquals(null, Spake2Core.normalizePairingCode("51510a"))
        assertEquals(true, Spake2Core.isValidPairingCode("515-109"))
        assertEquals(false, Spake2Core.isValidPairingCode("12345"))

        assertEquals(
            "353135313039" + "00".repeat(64),
            hex(Spake2Core.passwordMaterialForCode("515109", ByteArray(64))!!),
        )
        assertEquals(null, Spake2Core.passwordMaterialForCode("515109", ByteArray(63)))
        assertEquals(null, Spake2Core.passwordMaterialForCode("515109", null))
        assertEquals(null, Spake2Core.passwordMaterialForCode("bad", ByteArray(64)))

        // AOSP identities/exporter label carry their terminating NUL (sizeof, not strlen).
        assertEquals(16, Spake2Core.CLIENT_NAME.size)
        assertEquals(16, Spake2Core.SERVER_NAME.size)
        assertEquals(10, Spake2Core.TLS_EXPORTER_LABEL.size)
        assertEquals("6164622d6c6162656c00", hex(Spake2Core.TLS_EXPORTER_LABEL))
        assertEquals(Spake2Core.Role.ALICE, Spake2Core.parseRole("client"))
        assertEquals(Spake2Core.Role.BOB, Spake2Core.parseRole(" Server "))
        assertEquals(null, Spake2Core.parseRole("mallory"))
    }

    // ===== framing ==================================================================================

    @Test fun pairingPacketAndPeerInfoFraming() {
        val aliceMessage = unhex("25a7c3ee31f5990031a946e8e80218e8522fbbee294176f4b7d3fcf7a4bba59a")
        val packet = Spake2Core.encodePairingPacket(Spake2Core.PACKET_TYPE_SPAKE2_MSG, aliceMessage)!!
        assertEquals(
            "01000000002025a7c3ee31f5990031a946e8e80218e8522fbbee294176f4b7d3fcf7a4bba59a",
            hex(packet),
        )
        val decoded = Spake2Core.decodePairingPacket(packet)!!
        assertEquals(Spake2Core.PACKET_TYPE_SPAKE2_MSG, decoded.type)
        assertEquals(hex(aliceMessage), hex(decoded.payload))
        // Bad version, truncated packet, unknown type, and empty payload all fail closed.
        assertEquals(null, Spake2Core.decodePairingPacket(unhex("02000000010141")))
        assertEquals(null, Spake2Core.decodePairingPacket(packet.copyOf(packet.size - 1)))
        assertEquals(null, Spake2Core.decodePairingPacket(unhex("01020000000141")))
        assertEquals(null, Spake2Core.encodePairingPacket(2, aliceMessage))
        assertEquals(null, Spake2Core.encodePairingPacket(Spake2Core.PACKET_TYPE_SPAKE2_MSG, ByteArray(0)))

        val peerInfo = Spake2Core.buildPeerInfo(
            Spake2Core.PEER_INFO_TYPE_RSA_PUBLIC_KEY,
            "ssh-rsa-test-key".toByteArray(Charsets.US_ASCII),
        )!!
        assertEquals(Spake2Core.PEER_INFO_SIZE, peerInfo.size)
        val parsed = Spake2Core.parsePeerInfo(peerInfo)!!
        assertEquals(Spake2Core.PEER_INFO_TYPE_RSA_PUBLIC_KEY, parsed.type)
        assertEquals("7373682d7273612d746573742d6b6579", hex(parsed.data))

        val guid = Spake2Core.parsePeerInfo(
            Spake2Core.buildPeerInfo(
                Spake2Core.PEER_INFO_TYPE_DEVICE_GUID,
                "device-guid-1234".toByteArray(Charsets.US_ASCII),
            )!!,
        )!!
        assertEquals(Spake2Core.PEER_INFO_TYPE_DEVICE_GUID, guid.type)
        assertEquals("6465766963652d677569642d31323334", hex(guid.data))

        assertEquals(null, Spake2Core.parsePeerInfo(ByteArray(8191)))
        assertEquals(null, Spake2Core.buildPeerInfo(2, byteArrayOf(1)))
        assertEquals(null, Spake2Core.buildPeerInfo(Spake2Core.PEER_INFO_TYPE_RSA_PUBLIC_KEY, ByteArray(8192)))
        assertEquals(1, Spake2Core.PAIRING_PACKET_VERSION)
        assertEquals(16_384, Spake2Core.MAX_PAIRING_PAYLOAD)
    }

    // ===== AES-GCM peer-info wrapping ================================================================

    @Test fun aesGcmPeerInfoWrappingIsPinnedAndFailsClosedOnTamper() {
        val key = unhex("b8963bbbf22e0b62eba13d87c7641be5")
        val plain = Spake2Core.buildPeerInfo(
            Spake2Core.PEER_INFO_TYPE_RSA_PUBLIC_KEY,
            "ssh-rsa-test-key".toByteArray(Charsets.US_ASCII),
        )!!.copyOf(64)
        assertEquals(
            "007373682d7273612d746573742d6b6579" + "00".repeat(47),
            hex(plain),
        )
        val sealed = Spake2Core.aesGcmEncrypt(key, 0, plain)!!
        assertEquals(
            "9eb3d38b9cbd948b4d6c4902094eda649217c97a5dd7de764b282ad62f945550b6a20608c13f65c5" +
                "225b3478fa8a2ca4cebfe6dfde4476a477601ba1787ce01b48ed9ca362db85853680e8bf21ab5269",
            hex(sealed),
        )
        assertEquals(hex(plain), hex(Spake2Core.aesGcmDecrypt(key, 0, sealed)!!))

        // Wrong counter, wrong key, and a flipped tag byte (a wrong-code key does the same) fail closed.
        assertEquals(null, Spake2Core.aesGcmDecrypt(key, 1, sealed))
        assertEquals(null, Spake2Core.aesGcmDecrypt(unhex("94f142d9ff4135f89d17fb5c8cd74ac4"), 0, sealed))
        val tampered = sealed.copyOf()
        tampered[tampered.size - 1] = (tampered[tampered.size - 1].toInt() xor 1).toByte()
        assertEquals(null, Spake2Core.aesGcmDecrypt(key, 0, tampered))

        assertEquals("00".repeat(12), hex(Spake2Core.peerInfoNonce(0)!!))
        assertEquals("01" + "00".repeat(11), hex(Spake2Core.peerInfoNonce(1)!!))
        assertEquals("0001" + "00".repeat(10), hex(Spake2Core.peerInfoNonce(256)!!))
        assertEquals(null, Spake2Core.peerInfoNonce(-1))
        assertEquals(null, Spake2Core.aesGcmEncrypt(key, 0, ByteArray(0)))
        assertEquals(null, Spake2Core.aesGcmEncrypt(ByteArray(15), 0, plain))
        assertEquals(null, Spake2Core.aesGcmDecrypt(key, 0, ByteArray(16)))
    }
}
