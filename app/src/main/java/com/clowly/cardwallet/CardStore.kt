package com.clowly.cardwallet

import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.util.UUID

internal const val MAX_IMAGE_SIZE = 50L * 1024 * 1024
private const val SCHEMA_VERSION = 2
private const val MAX_ENCRYPTED_FIELDS_SIZE = 128

internal data class SavedCard(val id: String, val details: CardDetails, val imageName: String)

internal fun List<SavedCard>.moveCardTo(id: String, destination: Int): List<SavedCard> {
    val from = indexOfFirst { it.id == id }
    if (from < 0 || destination !in indices || from == destination) return this
    return toMutableList().apply { add(destination, removeAt(from)) }
}

internal class ImageTooLarge : IOException()
internal class InvalidImage : IOException()

internal class CardStore(
    private val directory: File,
    private val cipher: CardSecretCipher,
    private val validateImage: (File) -> Unit = {},
) {
    private val index = File(directory, "cards.dat")

    @Synchronized
    fun list(): List<SavedCard> {
        if (!index.exists()) return emptyList()
        return DataInputStream(index.inputStream().buffered()).use { input ->
            val version = input.readInt()
            if (version !in 1..SCHEMA_VERSION) throw IOException("Unsupported wallet format")
            val count = input.readInt()
            if (count < 0 || count > index.length() / 6) throw IOException("Invalid wallet index")
            List(count) {
                val id = input.readUTF()
                val name = input.readUTF()
                val note = input.readUTF()
                val details = if (version == 1) CardDetails(note = note) else readDetails(input, id, note)
                SavedCard(id, details, name)
            }
        }
    }

    fun imageFile(card: SavedCard): File = File(directory, card.imageName)

    @Synchronized
    fun save(id: String?, details: CardDetails, image: InputStream?): SavedCard {
        require(details.note.length <= MAX_NOTE_LENGTH)
        require(details.name.length <= MAX_NAME_LENGTH && details.bank.length <= MAX_NAME_LENGTH)
        require(details.validationError() == null)
        val cards = list().toMutableList()
        val oldIndex = if (id == null) -1 else cards.indexOfFirst { it.id == id }
        if (id != null && oldIndex == -1) throw IOException("Card not found")
        val old = cards.getOrNull(oldIndex)
        if (old == null && image == null) throw InvalidImage()
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create wallet directory")

        val newImage = image?.let(::copyImage)
        val card = SavedCard(old?.id ?: UUID.randomUUID().toString(), details, newImage?.name ?: checkNotNull(old).imageName)
        if (oldIndex == -1) cards.add(0, card) else cards[oldIndex] = card
        try {
            writeIndex(cards)
        } catch (error: Exception) {
            newImage?.delete()
            throw error
        }
        if (newImage != null && old != null) imageFile(old).delete()
        return card
    }

    @Synchronized
    fun delete(id: String) {
        val cards = list()
        val removed = cards.find { it.id == id } ?: return
        writeIndex(cards.filterNot { it.id == id })
        imageFile(removed).delete()
    }

    @Synchronized
    fun reorder(ids: List<String>): List<SavedCard> {
        val current = list()
        val byId = current.associateBy { it.id }
        require(ids.size == current.size && ids.toSet() == byId.keys && byId.size == current.size)
        val ordered = ids.map(byId::getValue)
        if (ordered != current) writeIndex(ordered)
        return ordered
    }

    @Synchronized
    fun backup(output: java.io.OutputStream, password: CharArray) {
        WalletBackup.write(output, password, list(), ::imageFile)
    }

    @Synchronized
    fun restore(input: InputStream, password: CharArray): Pair<List<SavedCard>, Int> {
        val current = list()
        val existing = current.mapTo(hashSetOf()) { it.id }
        val additions = mutableListOf<SavedCard>()
        var skipped = 0
        if (!directory.isDirectory && !directory.mkdirs()) throw IOException("Cannot create wallet directory")
        try {
            WalletBackup.read(input, password) { id, details, image ->
                if (id in existing) {
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    while (image.read(buffer) != -1) { /* Authenticate skipped images too. */ }
                    skipped++
                } else {
                    additions.add(SavedCard(id, details, copyImage(image).name))
                }
            }
            val result = (current + additions) to skipped
            if (additions.isNotEmpty()) writeIndex(result.first)
            return result
        } catch (failure: Exception) {
            additions.forEach { imageFile(it).delete() }
            throw failure
        }
    }

    private fun copyImage(source: InputStream): File {
        val temporary = File.createTempFile("image-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { output ->
                var size = 0L
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val count = source.read(buffer)
                    if (count < 0) break
                    size += count
                    if (size > MAX_IMAGE_SIZE) throw ImageTooLarge()
                    output.write(buffer, 0, count)
                }
                if (size == 0L) throw InvalidImage()
                output.fd.sync()
            }
            validateImage(temporary)
            val permanent = File(directory, "${UUID.randomUUID()}.image")
            Files.move(temporary.toPath(), permanent.toPath(), ATOMIC_MOVE)
            return permanent
        } finally {
            temporary.delete()
        }
    }

    private fun writeIndex(cards: List<SavedCard>) {
        val temporary = File.createTempFile("index-", ".tmp", directory)
        try {
            FileOutputStream(temporary).use { file ->
                val output = DataOutputStream(file.buffered())
                output.writeInt(SCHEMA_VERSION)
                output.writeInt(cards.size)
                for (card in cards) {
                    output.writeUTF(card.id)
                    output.writeUTF(card.imageName)
                    writeDetails(output, card)
                }
                output.flush()
                file.fd.sync()
            }
            Files.move(temporary.toPath(), index.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
        } finally {
            temporary.delete()
        }
    }

    private fun writeDetails(output: DataOutputStream, card: SavedCard) {
        val details = card.details
        output.writeUTF(details.note)
        output.writeUTF(details.name)
        output.writeUTF(details.bank)
        output.writeUTF(details.expiry)
        if (details.number.isEmpty() && details.cvv.isEmpty()) {
            output.writeInt(0)
            return
        }
        val buffer = ByteArrayOutputStream()
        DataOutputStream(buffer).use {
            it.writeUTF(details.number)
            it.writeUTF(details.cvv)
        }
        val plaintext = buffer.toByteArray()
        val encrypted = try {
            cipher.encrypt(card.id, plaintext)
        } finally {
            plaintext.fill(0)
        }
        output.writeInt(encrypted.size)
        output.write(encrypted)
    }

    private fun readDetails(input: DataInputStream, cardId: String, note: String): CardDetails {
        val details = CardDetails(name = input.readUTF(), bank = input.readUTF(), expiry = input.readUTF(), note = note)
        val length = input.readInt()
        if (length == 0) return details
        if (length !in 1..MAX_ENCRYPTED_FIELDS_SIZE) throw IOException("Invalid encrypted field length")
        val encrypted = ByteArray(length).also(input::readFully)
        val plaintext = cipher.decrypt(cardId, encrypted)
        return try {
            DataInputStream(plaintext.inputStream()).use {
                details.copy(number = it.readUTF(), cvv = it.readUTF())
            }
        } finally {
            plaintext.fill(0)
        }
    }
}
