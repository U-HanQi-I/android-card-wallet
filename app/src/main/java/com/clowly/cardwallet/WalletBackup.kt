package com.clowly.cardwallet

import java.io.*
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

private const val FORMAT = 0x43574201 // CWB, version 1
private const val BLOCK = 64 * 1024
private const val TAG = 16
private const val MAX_CARDS = 10000

// Each archive has its own key. Authenticate the count, each record and every
// image block in sequence so a short read, reordered block or wrong password fails.
private class Frames(password: CharArray, salt: ByteArray) {
    private var sequence = 0L
    private val key: SecretKeySpec
    init {
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        try {
            val raw = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { key = SecretKeySpec(raw, "AES") } finally { raw.fill(0) }
        } finally { spec.clearPassword() }
    }

    fun transform(mode: Int, data: ByteArray): ByteArray {
        val nonce = ByteBuffer.allocate(12).putInt(FORMAT).putLong(sequence++).array()
        return Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(128, nonce))
        }.doFinal(data)
    }
}

internal object WalletBackup {
    fun write(stream: OutputStream, password: CharArray, cards: List<SavedCard>, image: (SavedCard) -> File) {
        require(cards.size in 1..MAX_CARDS && password.size >= 8)
        val output = DataOutputStream(stream.buffered())
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val frames = Frames(password, salt)
        output.writeInt(FORMAT)
        output.write(salt)
        fun frame(bytes: ByteArray) {
            try { output.write(frames.transform(Cipher.ENCRYPT_MODE, bytes)) }
            finally { bytes.fill(0) }
        }
        frame(ByteBuffer.allocate(4).putInt(cards.size).array())
        for (card in cards) {
            val file = image(card)
            val length = file.length()
            require(length in 1..MAX_IMAGE_SIZE)
            val metadata = ByteArrayOutputStream()
            DataOutputStream(metadata).use { out ->
                out.writeUTF(card.id)
                with(card.details) {
                    listOf(name, bank, number, expiry, cvv, note).forEach(out::writeUTF)
                }
                out.writeLong(length)
            }
            require(metadata.size() in 1..BLOCK)
            output.writeInt(metadata.size())
            frame(metadata.toByteArray())
            DataInputStream(file.inputStream()).use { input ->
                var left = length
                while (left > 0) {
                    val part = ByteArray(minOf(left, BLOCK.toLong()).toInt())
                    input.readFully(part)
                    frame(part)
                    left -= part.size
                }
                require(input.read() == -1)
            }
        }
        output.flush()
    }

    fun read(stream: InputStream, password: CharArray, receive: (String, CardDetails, InputStream) -> Unit) {
        val input = DataInputStream(stream.buffered())
        require(input.readInt() == FORMAT)
        val frames = Frames(password, ByteArray(16).also(input::readFully))
        fun frame(size: Int): ByteArray {
            require(size in 1..BLOCK)
            return frames.transform(Cipher.DECRYPT_MODE, ByteArray(size + TAG).also(input::readFully))
        }
        val count = ByteBuffer.wrap(frame(4)).int
        require(count in 1..MAX_CARDS)
        val seen = hashSetOf<String>()
        repeat(count) {
            val bytes = frame(input.readInt())
            val meta = DataInputStream(bytes.inputStream())
            val id = meta.readUTF()
            require(UUID.fromString(id).toString() == id && seen.add(id))
            val details = CardDetails(meta.readUTF(), meta.readUTF(), meta.readUTF(), meta.readUTF(), meta.readUTF(), meta.readUTF())
            val length = meta.readLong()
            require(meta.read() == -1 && length in 1..MAX_IMAGE_SIZE)
            bytes.fill(0)
            require(details.name.length <= MAX_NAME_LENGTH && details.bank.length <= MAX_NAME_LENGTH)
            require(details.note.length <= MAX_NOTE_LENGTH && details.validationError() == null)
            val image = object : InputStream() {
                var left = length
                var part = ByteArray(0).inputStream()
                override fun read(): Int {
                    val single = ByteArray(1)
                    return if (read(single, 0, 1) < 0) -1 else single[0].toInt() and 255
                }
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (len == 0) return 0
                    if (left == 0L) return -1
                    if (part.available() == 0) part = frame(minOf(left, BLOCK.toLong()).toInt()).inputStream()
                    return part.read(b, off, len).also { left -= it }
                }
            }
            receive(id, details, image)
            require(image.left == 0L)
        }
        require(input.read() == -1)
    }
}
