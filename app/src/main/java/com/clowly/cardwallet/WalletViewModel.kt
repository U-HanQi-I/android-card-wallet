package com.clowly.cardwallet

import android.app.Application
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal class WalletViewModel(
    application: Application,
    private val saved: SavedStateHandle,
) : AndroidViewModel(application) {
    private val store = CardStore(File(application.noBackupFilesDir, "wallet"), AesCardSecretCipher(AndroidCardKey::get)) { file ->
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.absolutePath, options)
        if (options.outWidth <= 0 || options.outHeight <= 0) throw InvalidImage()
    }

    var cards by mutableStateOf(emptyList<SavedCard>())
        private set
    var selectedId by mutableStateOf(saved.get<String>("selected"))
        private set
    var editing by mutableStateOf(saved.get<Boolean>("editing") ?: false)
        private set
    var pickedImage by mutableStateOf(saved.get<String>("image"))
        private set
    var draft by mutableStateOf(CardDetails())
        private set
    var validation by mutableStateOf<CardFieldError?>(null)
        private set
    var shownSecret by mutableStateOf<CardSecret?>(null)
        private set
    private var restoreEditor = editing
    var loading by mutableStateOf(true)
        private set
    var loadFailed by mutableStateOf(false)
        private set
    var busy by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    val selected: SavedCard? get() = cards.find { it.id == selectedId }
    val editorImage: Any? get() = pickedImage?.let(Uri::parse) ?: selected?.let(::imageFile)

    init { load() }

    fun load() {
        loading = true
        loadFailed = false
        viewModelScope.launch {
            try {
                cards = withContext(Dispatchers.IO) { store.list() }
                if (selectedId != null && selected == null) {
                    setSelected(null)
                    closeEditor()
                } else if (restoreEditor) {
                    draft = selected?.details?.asEditorDraft() ?: CardDetails()
                }
                restoreEditor = false
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                loadFailed = true
            } finally {
                loading = false
            }
        }
    }

    fun imageFile(card: SavedCard): File = store.imageFile(card)

    fun open(card: SavedCard) {
        hideSecrets()
        setSelected(card.id)
    }

    fun beginNew(uri: Uri) {
        // The system picker can return before the index has loaded after process recreation.
        if (busy) return
        setSelected(null)
        changeDraft(CardDetails())
        hideSecrets()
        replaceImage(uri)
        setEditorOpen(true)
    }

    fun beginEdit() {
        val card = selected ?: return
        changeDraft(card.details.asEditorDraft())
        hideSecrets()
        clearPickedImage()
        setEditorOpen(true)
    }

    fun replaceImage(uri: Uri) {
        if (busy) return
        pickedImage = uri.toString()
        saved["image"] = pickedImage
    }

    fun changeDraft(value: CardDetails) {
        if (busy) return
        draft = value
        validation = null
    }

    fun toggleSecret(secret: CardSecret) {
        if (!busy) shownSecret = if (shownSecret == secret) null else secret
    }

    fun hideSecrets() {
        shownSecret = null
    }

    var sortDraft by mutableStateOf<List<SavedCard>?>(null)
        private set

    fun startSorting() {
        if (!busy && cards.size > 1) sortDraft = cards
    }

    fun moveCard(id: String, destination: Int) {
        if (!busy) sortDraft = sortDraft?.moveCardTo(id, destination)
    }

    fun saveOrder() {
        val order = sortDraft ?: return
        perform("无法保存卡片顺序，请重试。") {
            cards = withContext(Dispatchers.IO) { store.reorder(order.map { it.id }) }
            sortDraft = null
        }
    }

    fun back() {
        if (!busy && sortDraft != null) {
            sortDraft = null
            return
        }
        if (busy) return
        hideSecrets()
        if (editing) closeEditor() else setSelected(null)
    }

    fun clearError() { error = null }

    private var pendingPassword: CharArray? = null
    var transfer by mutableStateOf<String?>(null)
        private set

    fun prepareTransfer(password: CharArray) {
        pendingPassword?.fill('\u0000')
        pendingPassword = password
    }

    override fun onCleared() {
        pendingPassword?.fill('\u0000')
        super.onCleared()
    }

    fun finishTransfer(uri: Uri?, restoring: Boolean) {
        val password = pendingPassword
        pendingPassword = null
        if (uri == null || busy || password == null) {
            password?.fill('\u0000')
            if (uri != null) error = "操作已中断，请重新选择文件。"
            return
        }
        val failure = if (restoring) "恢复失败，请检查密码、备份文件和剩余空间。"
            else "备份失败，请检查存储空间并重新导出。"
        perform(failure) {
            transfer = if (restoring) "正在校验并恢复卡片…" else "正在加密备份…"
            try {
                val resolver = getApplication<Application>().contentResolver
                if (restoring) {
                    val (updated, skipped) = withContext(Dispatchers.IO) {
                        checkNotNull(resolver.openInputStream(uri)).use { store.restore(it, password) }
                    }
                    val added = updated.size - cards.size
                    cards = updated
                    error = "已恢复 ${added} 张，跳过 ${skipped} 张已有卡片。"
                } else {
                    withContext(Dispatchers.IO) {
                        checkNotNull(resolver.openOutputStream(uri, "wt")).use { store.backup(it, password) }
                    }
                    error = "已加密备份 ${cards.size} 张卡片。"
                }
            } finally {
                password.fill('\u0000')
                transfer = null
            }
        }
    }

    fun save() {
        if (busy || !editing || editorImage == null) return
        val id = selectedId
        val details = draft.forStorage()
        val invalid = details.validationError()
        if (invalid != null) {
            validation = invalid
            error = invalid.message
            return
        }
        hideSecrets()
        val uri = pickedImage?.let(Uri::parse)
        perform("无法保存卡片，请重新选择卡面后重试。") {
            val (card, updated) = withContext(Dispatchers.IO) {
                val card = if (uri != null) {
                    val stream = getApplication<Application>().contentResolver.openInputStream(uri)
                        ?: throw InvalidImage()
                    stream.use { store.save(id, details, it) }
                } else {
                    store.save(id, details, null)
                }
                card to store.list()
            }
            cards = updated
            setSelected(card.id)
            closeEditor()
        }
    }

    fun delete() {
        val id = selectedId ?: return
        perform("删除失败，请重试。") {
            cards = withContext(Dispatchers.IO) {
                store.delete(id)
                store.list()
            }
            closeEditor()
            setSelected(null)
        }
    }

    private fun perform(fallback: String, operation: suspend () -> Unit) {
        if (busy) return
        busy = true
        viewModelScope.launch {
            try {
                operation()
            } catch (e: CancellationException) {
                throw e
            } catch (_: ImageTooLarge) {
                error = "卡面图片超过 50 MB，请换一张。"
            } catch (_: InvalidImage) {
                error = "无法读取这张图片，请重新选择。"
            } catch (_: Exception) {
                error = fallback
            } finally {
                busy = false
            }
        }
    }

    private fun setSelected(id: String?) {
        selectedId = id
        saved["selected"] = id
    }

    private fun setEditorOpen(value: Boolean) {
        editing = value
        saved["editing"] = value
    }

    private fun clearPickedImage() {
        pickedImage = null
        saved.remove<String>("image")
    }

    private fun closeEditor() {
        setEditorOpen(false)
        clearPickedImage()
        draft = CardDetails()
        validation = null
        hideSecrets()
    }
}
