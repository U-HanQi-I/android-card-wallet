package com.clowly.cardwallet

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.io.InputStream
import javax.crypto.spec.SecretKeySpec

class CardStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private fun newStore(dir: java.io.File) =
        CardStore(dir, AesCardSecretCipher { SecretKeySpec(ByteArray(32), "AES") })

    @Test fun moveUpDownAndToTopWithoutChangingOriginal() {
        val original = listOf("a", "b", "c").map { SavedCard(it, CardDetails(), it) }
        val (a, b, c) = original
        val raised = original.moveCardTo("c", 1)
        assertEquals(listOf(a, c, b), raised)
        assertEquals(original, raised.moveCardTo("c", 2))
        assertEquals(listOf(c, a, b), original.moveCardTo("c", 0))
        assertEquals(listOf(a, b, c), original)
        assertSame(original, original.moveCardTo("a", -1))
        assertSame(original, original.moveCardTo("c", 3))
        assertSame(original, original.moveCardTo("missing", 0))
    }

    @Test fun customOrderSurvivesRestartAndEdits() {
        val dir = folder.newFolder()
        val store = newStore(dir)
        val a = store.save(null, CardDetails(number = "12345678", cvv = "012"), byteArrayOf(1).inputStream())
        val b = store.save(null, CardDetails(name = "B"), byteArrayOf(2).inputStream())
        val c = store.save(null, CardDetails(note = "C"), byteArrayOf(3).inputStream())
        assertEquals(listOf(a, c, b), store.reorder(listOf(a.id, c.id, b.id)))
        val reopened = newStore(dir)
        assertEquals(listOf(a, c, b), reopened.list())
        assertArrayEquals(byteArrayOf(1), reopened.imageFile(a).readBytes())
        val changed = reopened.save(c.id, c.details.copy(name = "新名称"), null)
        assertEquals(listOf(a, changed, b), reopened.list())
        reopened.delete(changed.id)
        val d = reopened.save(null, CardDetails(), byteArrayOf(4).inputStream())
        assertEquals(listOf(d, a, b), newStore(dir).list())
    }

    @Test fun staleOrDuplicateOrderLeavesOriginalIndexIntact() {
        val dir = folder.newFolder()
        val store = newStore(dir)
        val a = store.save(null, CardDetails(), byteArrayOf(1).inputStream())
        val b = store.save(null, CardDetails(), byteArrayOf(2).inputStream())
        val index = dir.resolve("cards.dat")
        val before = index.readBytes()
        for (ids in listOf(listOf(a.id), listOf(a.id, a.id), listOf(a.id, "missing"))) {
            assertThrows(IllegalArgumentException::class.java) { store.reorder(ids) }
            assertArrayEquals(before, index.readBytes())
        }
        assertEquals(listOf(b, a), store.list())
    }

    @Test fun importsIndependentCopyAndReopensNewestFirst() {
        val source = folder.newFile().apply { writeBytes(byteArrayOf(1, 2, 3)) }
        val dir = folder.newFolder()
        val store = newStore(dir)
        val first = source.inputStream().use { store.save(null, CardDetails(note = "常用卡"), it) }
        val second = store.save(null, CardDetails(note = ""), byteArrayOf(9).inputStream())
        assertTrue(source.delete())
        val reopened = newStore(dir)
        assertEquals(listOf(second, first), reopened.list())
        assertArrayEquals(byteArrayOf(1, 2, 3), reopened.imageFile(first).readBytes())
    }

    @Test fun editsInPlaceAndDeletesReplacedAndRemovedImages() {
        val store = newStore(folder.newFolder())
        val first = store.save(null, CardDetails(note = "旧备注"), byteArrayOf(1).inputStream())
        val second = store.save(null, CardDetails(note = "第二张"), byteArrayOf(2).inputStream())
        val noted = store.save(first.id, CardDetails(note = "新备注\n第二行"), null)
        assertEquals(listOf(second, noted), store.list())
        assertEquals(first.imageName, noted.imageName)
        val replaced = store.save(first.id, noted.details, byteArrayOf(3).inputStream())
        assertEquals(listOf(second, replaced), store.list())
        assertEquals(first.id, replaced.id)
        assertFalse(store.imageFile(first).exists())
        assertArrayEquals(byteArrayOf(3), store.imageFile(replaced).readBytes())
        store.delete(first.id)
        assertFalse(store.imageFile(replaced).exists())
        assertEquals(listOf(second), store.list())
    }

    @Test fun interruptedReplacementKeepsOldCardAndCleansPartialCopy() {
        val dir = folder.newFolder()
        val store = newStore(dir)
        val saved = store.save(null, CardDetails(note = "保留"), byteArrayOf(1).inputStream())
        val before = dir.list()!!.sorted()
        val interrupted = object : InputStream() {
            override fun read(): Int = throw IOException("source disappeared")
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                b[off] = 7
                if (!started) { started = true; return 1 }
                return read()
            }
            private var started = false
        }
        assertThrows(IOException::class.java) { store.save(saved.id, CardDetails(note = "不保存"), interrupted) }
        assertEquals(listOf(saved), newStore(dir).list())
        assertArrayEquals(byteArrayOf(1), store.imageFile(saved).readBytes())
        assertEquals(before, dir.list()!!.sorted())
    }
}
