package com.clowly.cardwallet

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import javax.crypto.spec.SecretKeySpec

class WalletBackupTest {
    @get:Rule val folder = TemporaryFolder()
    private val password = "记住这个密码🔐12345".toCharArray()
    private val details = CardDetails("备份用卡", "银行", "1234567890123456", "04/31", "012", "private note")
    private val image = ByteArray(145000) { (it % 233).toByte() }
    private fun store(dir: File, seed: Int) =
        CardStore(dir, AesCardSecretCipher { SecretKeySpec(ByteArray(32) { seed.toByte() }, "AES") })
    private fun CardStore.export() = ByteArrayOutputStream().also { backup(it, password) }.toByteArray()

    @Test fun differentDeviceAndRepeatImport() {
        val from = store(folder.newFolder(), 1)
        val a = from.save(null, details, image.inputStream())
        val b = from.save(null, CardDetails(), byteArrayOf(2).inputStream())
        from.reorder(listOf(a.id, b.id))
        val bytes = from.export()
        assertFalse(bytes.contentEquals(from.export()))
        for (secret in listOf(details.note, details.number, a.id)) assertFalse(bytes.toString(Charsets.ISO_8859_1).contains(secret))
        val dir = folder.newFolder()
        val to = store(dir, 2)
        val local = to.save(null, CardDetails(name = "保留"), byteArrayOf(1).inputStream())
        val (cards, skipped) = to.restore(bytes.inputStream(), password)
        assertEquals(0, skipped)
        assertEquals(listOf(local.id, a.id, b.id), cards.map { it.id })
        val reopened = store(dir, 2)
        assertEquals(cards, reopened.list())
        assertEquals(details, cards[1].details)
        assertArrayEquals(image, reopened.imageFile(cards[1]).readBytes())
        val edited = reopened.save(a.id, details.copy(note = "changed"), null)
        val before = dir.list()!!.sorted()
        assertEquals(2, reopened.restore(bytes.inputStream(), password).second)
        assertEquals(edited, reopened.list()[1])
        assertEquals(before, dir.list()!!.sorted())
    }

    @Test fun malformedFilesAndWrongPasswordDoNotChangeWallet() {
        val from = store(folder.newFolder(), 1)
        from.save(null, details, image.inputStream())
        from.save(null, CardDetails(), byteArrayOf(3).inputStream())
        val bytes = from.export()
        val dir = folder.newFolder()
        val target = store(dir, 2)
        val local = target.save(null, CardDetails(), byteArrayOf(7).inputStream())
        val before = dir.list()!!.sorted()
        val index = File(dir, "cards.dat").readBytes()
        for ((data, pass) in listOf(
            bytes to "wrong password".toCharArray(),
            bytes.copyOf(bytes.size - 1) to password,
            bytes.clone().apply { this[lastIndex] = (last().toInt() xor 1).toByte() } to password,
            (bytes + 42.toByte()) to password,
            ByteArray(4) to password,
        )) {
            assertThrows(Exception::class.java) { target.restore(data.inputStream(), pass) }
            assertEquals(listOf(local), target.list())
            assertEquals(before, dir.list()!!.sorted())
            assertArrayEquals(index, File(dir, "cards.dat").readBytes())
        }
    }
}
