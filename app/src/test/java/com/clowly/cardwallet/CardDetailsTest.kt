package com.clowly.cardwallet

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.DataOutputStream
import java.io.IOException
import javax.crypto.spec.SecretKeySpec

class CardDetailsTest {
    @get:Rule val folder = TemporaryFolder()

    private fun cipher() = AesCardSecretCipher { SecretKeySpec(ByteArray(32) { (it + 1).toByte() }, "AES") }

    @Test fun readsLegacyCardsAndRetainsTheirContentAfterAnEdit() {
        val dir = folder.newFolder()
        val image = dir.resolve("old.image").apply { writeBytes(byteArrayOf(12, 9)) }
        DataOutputStream(dir.resolve("cards.dat").outputStream()).use {
            it.writeInt(1)
            it.writeInt(2)
            for (id in listOf("more-recent", "original")) {
                it.writeUTF(id)
                it.writeUTF(image.name)
                it.writeUTF("已有备注 $id")
            }
        }
        val store = CardStore(dir, cipher())
        val before = store.list()
        assertEquals(listOf("more-recent", "original"), before.map { it.id })
        assertEquals(CardDetails(note = "已有备注 original"), before.last().details)
        store.save("original", before.last().details.copy(name = "新版卡名"), null)
        val actual = CardStore(dir, cipher()).list()
        assertEquals(before.first(), actual.first())
        assertEquals(before.last().copy(details = before.last().details.copy(name = "新版卡名")), actual.last())
        assertArrayEquals(byteArrayOf(12, 9), store.imageFile(actual.last()).readBytes())
    }

    @Test fun storesSensitiveFieldsEncryptedAndPreservesLeadingZero() {
        val dir = folder.newFolder()
        val details = CardDetails(name = "示例卡", bank = "示例银行", number = "4242424242424242", expiry = "08/29",
            cvv = "007", note = "保留一般备注")
        val store = CardStore(dir, cipher())
        val card = store.save(null, details, byteArrayOf(1).inputStream())
        val file = dir.resolve("cards.dat").readBytes()
        assertFalse(file.toString(Charsets.ISO_8859_1).contains(details.number))
        assertFalse(file.toString(Charsets.ISO_8859_1).contains("\u0000\u0003007"))
        assertEquals(card, CardStore(dir, cipher()).list().single())
        val cleared = store.save(card.id, details.copy(number = "", cvv = ""), null)
        assertEquals(cleared, CardStore(dir, cipher()).list().single())
    }

    @Test fun refusesTamperedCiphertextAndDifferentCardId() {
        val cipher = cipher()
        val data = byteArrayOf(1, 2, 3)
        val first = cipher.encrypt("first", data)
        assertFalse(first.contentEquals(cipher.encrypt("first", data)))
        assertThrows(IOException::class.java) { cipher.decrypt("second", first) }
        first[first.lastIndex] = (first.last().toInt() xor 1).toByte()
        assertThrows(IOException::class.java) { cipher.decrypt("first", first) }
    }

    @Test fun normalizesExpiryAndPreservesAlreadyExpiredDates() {
        assertEquals("08/29", formatExpiry("08 / 29"))
        assertEquals("08", formatExpiry("08/"))
        assertNull(CardDetails(expiry = "01/01").validationError())
        assertNull(CardDetails().validationError())
        assertNotNull(CardDetails(expiry = "13/30").validationError())
        assertNotNull(CardDetails(expiry = "00/30").validationError())
        assertNotNull(CardDetails(expiry = "08/").validationError())
        assertNotNull(CardDetails(cvv = "01").validationError())
        assertNull(CardDetails(cvv = "0001").validationError())
        assertEquals("•••• 4242", maskedCardNumber("4242424242424242"))
        assertEquals("••••", maskedCardNumber("4242"))
    }

    @Test fun extraDigitsRemainInvalidInsteadOfBeingSilentlyDiscarded() {
        assertEquals(CardFieldError.Expiry, CardDetails(expiry = formatExpiry("08/291")).validationError())
        assertEquals(CardFieldError.Cvv, CardDetails(cvv = numericText("01234")).validationError())
        assertEquals(CardFieldError.Number,
            CardDetails(number = numericText("4242 4242 4242 4242 4242")).validationError())
    }
}
