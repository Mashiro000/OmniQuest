package com.omniquest.core.adb

import android.util.Base64
import java.io.File
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher

/**
 * Generates, persists and signs ADB RSA-2048 keys using Android adbd's exact RSAPublicKey wire struct.
 */
class AdbCrypto(private val keyDir: File) {
    private val privFile = File(keyDir, "omniquest_adb.priv")
    private val pubFile = File(keyDir, "omniquest_adb.pub")

    val keyPair: KeyPair by lazy { loadOrGenerate() }

    private fun loadOrGenerate(): KeyPair {
        if (!keyDir.exists()) keyDir.mkdirs()
        if (privFile.exists() && pubFile.exists()) {
            return runCatching {
                val kf = KeyFactory.getInstance("RSA")
                val priv = kf.generatePrivate(PKCS8EncodedKeySpec(privFile.readBytes()))
                val pub = kf.generatePublic(X509EncodedKeySpec(pubFile.readBytes()))
                KeyPair(pub, priv)
            }.getOrElse { generateAndSave() }
        }
        return generateAndSave()
    }

    private fun generateAndSave(): KeyPair {
        val gen = KeyPairGenerator.getInstance("RSA")
        gen.initialize(2048)
        val kp = gen.generateKeyPair()
        privFile.writeBytes(kp.private.encoded)
        pubFile.writeBytes(kp.public.encoded)
        return kp
    }

    /**
     * Signs the 20-byte SHA-1 token sent by adbd using RSA/ECB/PKCS1Padding with SHA1 DigestInfo prefix.
     */
    fun signToken(token: ByteArray): ByteArray {
        val sha1Prefix = byteArrayOf(
            0x30, 0x21, 0x30, 0x09, 0x06, 0x05, 0x2b, 0x0e,
            0x03, 0x02, 0x1a, 0x05, 0x00, 0x04, 0x14
        )
        val payload = ByteArray(sha1Prefix.size + token.size)
        System.arraycopy(sha1Prefix, 0, payload, 0, sha1Prefix.size)
        System.arraycopy(token, 0, payload, sha1Prefix.size, token.size)
        val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
        cipher.init(Cipher.ENCRYPT_MODE, keyPair.private)
        return cipher.doFinal(payload)
    }

    /**
     * Builds the Android adbd public key payload: Base64(RSAPublicKeyStruct) + " omniquest@quest\0"
     */
    fun getAdbPublicKeyPayload(userLabel: String = "omniquest@quest"): ByteArray {
        val rsaPub = keyPair.public as RSAPublicKey
        val structBytes = convertRsaPublicKeyToAdbStruct(rsaPub)
        val b64 = Base64.encodeToString(structBytes, Base64.NO_WRAP)
        return "$b64 $userLabel\u0000".toByteArray(Charsets.UTF_8)
    }

    private fun convertRsaPublicKeyToAdbStruct(pubKey: RSAPublicKey): ByteArray {
        val keyWords = 64 // 2048 / 32
        val r32 = BigInteger.ZERO.setBit(32)
        val n = pubKey.modulus
        val r = BigInteger.ZERO.setBit(keyWords * 32)
        val rr = r.modPow(BigInteger.valueOf(2), n)
        val rem = n.remainder(r32)
        val n0Inv = rem.modInverse(r32).negate().remainder(r32)

        val buf = ByteBuffer.allocate(524).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt(keyWords)
        buf.putInt(n0Inv.toInt())

        var tempN = n
        for (i in 0 until keyWords) {
            val dr = tempN.divideAndRemainder(r32)
            tempN = dr[0]
            buf.putInt(dr[1].toInt())
        }

        var tempRR = rr
        for (i in 0 until keyWords) {
            val dr = tempRR.divideAndRemainder(r32)
            tempRR = dr[0]
            buf.putInt(dr[1].toInt())
        }

        buf.putInt(pubKey.publicExponent.toInt())
        return buf.array()
    }
}
