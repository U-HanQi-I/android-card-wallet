package com.clowly.cardwallet

import java.io.IOException
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

private const val NONCE_LENGTH = 12
private const val TAG_BITS = 128

internal interface CardSecretCipher {
    fun encrypt(cardId: String, plaintext: ByteArray): ByteArray
    fun decrypt(cardId: String, ciphertext: ByteArray): ByteArray
}

internal class AesCardSecretCipher(private val key: (create: Boolean) -> SecretKey) : CardSecretCipher {
    override fun encrypt(cardId: String, plaintext: ByteArray): ByteArray = cipherOperation {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key(true))
        val nonce = cipher.iv
        if (nonce.size != NONCE_LENGTH) throw IOException("Unexpected encryption nonce length")
        cipher.updateAAD(associatedData(cardId))
        nonce + cipher.doFinal(plaintext)
    }

    override fun decrypt(cardId: String, ciphertext: ByteArray): ByteArray = cipherOperation {
        if (ciphertext.size < NONCE_LENGTH + TAG_BITS / Byte.SIZE_BITS) {
            throw IOException("Incomplete encrypted card data")
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(false), GCMParameterSpec(TAG_BITS, ciphertext, 0, NONCE_LENGTH))
        cipher.updateAAD(associatedData(cardId))
        cipher.doFinal(ciphertext, NONCE_LENGTH, ciphertext.size - NONCE_LENGTH)
    }

    private fun associatedData(id: String): ByteArray = "card-wallet:secrets:v2:$id".encodeToByteArray()

    private inline fun cipherOperation(block: () -> ByteArray): ByteArray = try {
        block()
    } catch (error: GeneralSecurityException) {
        throw IOException("Could not process encrypted card data", error)
    }
}
