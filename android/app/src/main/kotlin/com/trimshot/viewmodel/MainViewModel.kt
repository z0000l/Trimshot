package com.trimshot.viewmodel

import android.app.Application
import android.content.IntentSender
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.trimshot.core.CropParams
import com.trimshot.core.CropRect
import com.trimshot.core.detectCrop
import com.trimshot.data.Exporter
import com.trimshot.data.ImageLoader
import com.trimshot.data.ItemStatus
import com.trimshot.data.OutputConfig
import com.trimshot.data.QueueItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext

private const val EXPORT_CONCURRENCY = 4

/**
 * 单 Activity 共享的状态机 —— 队列 + 当前选中 + 导出配置。
 *
 * 与 Windows `windows/src/main.ts` 控制器层对应:那边用全局 `store` + `currentItem()`,
 * 这边用 StateFlow + viewModelScope 协程。
 *
 * 注意:M3 阶段加了八手柄、自动跳下一张、移入回收站(API 30+);M4 才做批量并发。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    // ---- 状态 ----

    private val _items = MutableStateFlow<List<QueueItem>>(emptyList())
    val items: StateFlow<List<QueueItem>> = _items.asStateFlow()

    /** 当前编辑的图片在 items 里的索引;-1 表示在首页(无选中)。 */
    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _output = MutableStateFlow(OutputConfig(deleteOriginal = Exporter.isDeleteSupported))
    val output: StateFlow<OutputConfig> = _output.asStateFlow()

    private val _snapEnabled = MutableStateFlow(true)
    val snapEnabled: StateFlow<Boolean> = _snapEnabled.asStateFlow()

    /** 一次性事件:导出成功 / 失败 / 删除请求 → UI 弹 Snackbar 或启 IntentSender。 */
    private val _events = MutableSharedFlow<UiEvent>(replay = 0, extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    // ---- 当前选中 ----

    fun current(): QueueItem? = _items.value.getOrNull(_currentIndex.value)

    fun selectByIndex(index: Int) {
        if (index in _items.value.indices) _currentIndex.value = index
    }

    fun backToHome() {
        _currentIndex.value = -1
    }

    // ---- 队列管理 ----

    fun addUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            val context = getApplication<Application>()
            val existing = _items.value.map { it.id }.toHashSet()
            val newOnes = mutableListOf<QueueItem>()
            for (uri in uris) {
                if (existing.contains(uri.toString())) continue
                try {
                    newOnes.add(ImageLoader.loadQueueItem(context, uri))
                } catch (e: Throwable) {
                    _events.tryEmit(UiEvent.Toast("加载失败:${e.message ?: "未知错误"}"))
                }
            }
            if (newOnes.isEmpty()) return@launch
            _items.value = _items.value + newOnes
            if (_currentIndex.value < 0) {
                _currentIndex.value = _items.value.indexOfFirst { it.id == newOnes.first().id }
                detect(_currentIndex.value)
            }
        }
    }

    fun removeAt(index: Int) {
        val list = _items.value.toMutableList()
        if (index !in list.indices) return
        val removed = list.removeAt(index)
        removed.bitmap.recycle()
        _items.value = list
        val cur = _currentIndex.value
        if (cur == index) _currentIndex.value = cur.coerceAtMost(list.size - 1)
        else if (cur > index) _currentIndex.value = cur - 1
    }

    fun clearAll() {
        _items.value.forEach { it.bitmap.recycle() }
        _items.value = emptyList()
        _currentIndex.value = -1
    }

    // ---- 检测 + 参数 + 手柄改框 ----

    fun updateParams(index: Int, params: CropParams) {
        mutate(index) { it.copy(params = params) }
        detect(index)
    }

    /** 手柄拖动直接改 rect,不触发 detect(用户已经手动框定)。 */
    fun updateRect(index: Int, rect: CropRect) {
        mutate(index) { it.copy(rect = rect, detected = true, status = ItemStatus.READY, error = null) }
    }

    fun reDetect(index: Int) = detect(index)

    private fun detect(index: Int) {
        val target = _items.value.getOrNull(index) ?: return
        viewModelScope.launch {
            val result = withContext(Dispatchers.Default) {
                detectCrop(target.pixels, target.width, target.height, target.params)
            }
            mutate(index) {
                it.copy(
                    rect = result.rect,
                    detected = result.detected,
                    sampledBg = result.bgColor,
                    snap = result.snap,
                    viewportRevision = it.viewportRevision + 1,
                    status = if (result.detected) ItemStatus.READY else ItemStatus.ERROR,
                    error = if (result.detected) null else "未检测到主体",
                )
            }
        }
    }

    private fun mutate(index: Int, block: (QueueItem) -> QueueItem) {
        val list = _items.value.toMutableList()
        if (index !in list.indices) return
        list[index] = block(list[index])
        _items.value = list
    }

    private fun mutateById(id: String, block: (QueueItem) -> QueueItem): QueueItem? {
        var updated: QueueItem? = null
        val list = _items.value.toMutableList()
        val index = list.indexOfFirst { it.id == id }
        if (index < 0) return null
        updated = block(list[index])
        list[index] = updated!!
        _items.value = list
        return updated
    }

    // ---- 导出 ----

    fun setOutput(config: OutputConfig) {
        _output.value = config
    }

    fun setDeleteOriginal(enabled: Boolean) {
        _output.value = _output.value.copy(deleteOriginal = enabled)
    }

    fun setSnapEnabled(enabled: Boolean) {
        _snapEnabled.value = enabled
    }

    fun exportCurrent() {
        val idx = _currentIndex.value
        val item = _items.value.getOrNull(idx) ?: return
        viewModelScope.launch {
            val out = _output.value
            when (val result = exportOne(item.id, out)) {
                is ExportResult.Success -> {
                    val waiting = handleDeleteAfterExport(
                        successes = listOf(result),
                        deleteOriginal = out.deleteOriginal,
                        viewUri = result.outputUri,
                        advanceAfterDialog = true,
                    )
                    if (!waiting) advanceToNextPending()
                }
                is ExportResult.Failure -> {
                    _events.emit(UiEvent.Toast("导出失败:${result.reason}"))
                }
            }
        }
    }

    fun exportAll() {
        val targets = _items.value
            .filter { it.status != ItemStatus.EXPORTED && it.status != ItemStatus.EXPORTING }
            .map { it.id }
        if (targets.isEmpty()) {
            _events.tryEmit(UiEvent.Toast("没有可导出的图片"))
            return
        }

        viewModelScope.launch {
            val out = _output.value
            val semaphore = Semaphore(EXPORT_CONCURRENCY)
            val results = targets.map { id ->
                async {
                    semaphore.withPermit { exportOne(id, out) }
                }
            }.awaitAll()
            val successes = results.filterIsInstance<ExportResult.Success>()
            val failures = results.filterIsInstance<ExportResult.Failure>()

            if (successes.isNotEmpty()) {
                handleDeleteAfterExport(
                    successes = successes,
                    deleteOriginal = out.deleteOriginal,
                    viewUri = null,
                    advanceAfterDialog = false,
                )
            }
            if (failures.isNotEmpty()) {
                _events.emit(UiEvent.Toast("导出失败 ${failures.size} 张"))
            }
            if (successes.isEmpty() && failures.isEmpty()) {
                _events.emit(UiEvent.Toast("没有可导出的图片"))
            }
        }
    }

    private sealed class ExportResult {
        data class Success(
            val itemId: String,
            val sourceUri: Uri,
            val outputUri: Uri,
        ) : ExportResult()
        data class Failure(val itemId: String, val reason: String) : ExportResult()
    }

    private suspend fun exportOne(itemId: String, out: OutputConfig): ExportResult {
        mutateById(itemId) { it.copy(status = ItemStatus.EXPORTING, error = null) }
            ?: return ExportResult.Failure(itemId, "图片不存在")
        return try {
            val item = ensureDetected(itemId)
                ?: return ExportResult.Failure(itemId, "未检测到主体")
            val baseName = item.name.substringBeforeLast('.', item.name)
            val fileName = out.naming.replace("{name}", baseName).ifBlank { baseName }
            val uri = Exporter.export(
                context = getApplication(),
                bitmap = item.bitmap,
                rect = item.rect,
                format = out.format,
                quality = out.quality,
                jpgBg = out.jpgBg,
                fileName = fileName,
            )
            mutateById(itemId) { it.copy(status = ItemStatus.EXPORTED, error = null) }
            ExportResult.Success(itemId = itemId, sourceUri = item.uri, outputUri = uri)
        } catch (e: Throwable) {
            mutateById(itemId) { it.copy(status = ItemStatus.ERROR, error = e.message) }
            ExportResult.Failure(itemId, e.message ?: "未知错误")
        }
    }

    private suspend fun ensureDetected(itemId: String): QueueItem? {
        val item = _items.value.firstOrNull { it.id == itemId } ?: return null
        if (item.detected) return item

        val result = withContext(Dispatchers.Default) {
            detectCrop(item.pixels, item.width, item.height, item.params)
        }
        return mutateById(itemId) {
            it.copy(
                rect = result.rect,
                detected = result.detected,
                sampledBg = result.bgColor,
                snap = result.snap,
                viewportRevision = it.viewportRevision + 1,
                status = if (result.detected) ItemStatus.EXPORTING else ItemStatus.ERROR,
                error = if (result.detected) null else "未检测到主体",
            )
        }?.takeIf { it.detected }
    }

    private suspend fun handleDeleteAfterExport(
        successes: List<ExportResult.Success>,
        deleteOriginal: Boolean,
        viewUri: Uri?,
        advanceAfterDialog: Boolean,
    ): Boolean {
        val sourceUris = successes.map { it.sourceUri }
        if (!deleteOriginal) {
            _events.emit(UiEvent.Exported(viewUri, exportMessage(successes.size, deleted = false)))
            return false
        }

        val attempt = withContext(Dispatchers.IO) {
            Exporter.buildDeleteRequest(getApplication(), sourceUris)
        }
        val trashedSources = attempt.trashed.toSet()
        trashedSources.forEach { confirmDeleted(it) }

        val sender = attempt.sender
        if (sender != null) {
            val pending = attempt.pending.ifEmpty { sourceUris.filterNot(trashedSources::contains) }
            val willDeleteAll = (trashedSources + pending).containsAll(sourceUris)
            _events.emit(
                UiEvent.DeleteRequest(
                    sender = sender,
                    sourceUris = pending,
                    targetUris = attempt.targetUris,
                    exportedUri = viewUri,
                    successMessage = exportMessage(successes.size, deleted = willDeleteAll),
                    fallbackMessage = exportMessage(successes.size, deleted = trashedSources.containsAll(sourceUris)),
                    advanceAfter = advanceAfterDialog,
                )
            )
            return true
        }

        val deletedAll = trashedSources.containsAll(sourceUris)
        _events.emit(UiEvent.Exported(viewUri, exportMessage(successes.size, deleted = deletedAll)))
        if (!deletedAll && attempt.reason != null) {
            _events.emit(UiEvent.Toast("原图未移入回收站"))
        }
        return false
    }

    private fun exportMessage(count: Int, deleted: Boolean): String {
        val base = if (count <= 1) "导出成功" else "导出成功 $count 张"
        return if (deleted) "${base}，原图已移入回收站" else base
    }

    /** 系统删除对话框用户确认后,本地把对应 item 也从队列移除。 */
    fun confirmDeleted(uri: Uri) {
        val idx = _items.value.indexOfFirst { it.uri == uri }
        if (idx >= 0) removeAt(idx)
    }

    fun finishDeleteRequest(
        uris: List<Uri>,
        targetUris: List<Uri>,
        confirmed: Boolean,
        exportedUri: Uri?,
        successMessage: String,
        fallbackMessage: String,
        advanceAfter: Boolean,
    ) {
        viewModelScope.launch {
            if (!confirmed) {
                _events.emit(UiEvent.Exported(exportedUri, fallbackMessage))
                if (advanceAfter) advanceToNextPending()
                return@launch
            }

            val verified = withContext(Dispatchers.IO) {
                Exporter.verifyTrashed(getApplication(), uris, targetUris)
            }.toSet()
            verified.forEach { confirmDeleted(it) }

            val allVerified = verified.containsAll(uris)
            _events.emit(UiEvent.Exported(exportedUri, if (allVerified) successMessage else fallbackMessage))
            if (!allVerified) {
                _events.emit(UiEvent.Toast("系统未确认原图已进入回收站"))
            }
            if (advanceAfter) advanceToNextPending()
        }
    }

    private fun advanceToNextPending() {
        val items = _items.value
        val nextIdx = items.indexOfFirst {
            it.status != ItemStatus.EXPORTED && it.status != ItemStatus.EXPORTING
        }
        if (nextIdx >= 0) {
            _currentIndex.value = nextIdx
            if (!items[nextIdx].detected) detect(nextIdx)
        } else {
            _currentIndex.value = -1 // 全导完 → 回主屏
        }
    }

    override fun onCleared() {
        super.onCleared()
        _items.value.forEach { runCatching { it.bitmap.recycle() } }
    }
}

/** UI 一次性事件 —— 用于触发 Snackbar / IntentSender 启动等。 */
sealed class UiEvent {
    data class Toast(val message: String) : UiEvent()
    data class Exported(val uri: Uri?, val message: String) : UiEvent()
    /** 请求 Activity 启动系统授权对话框把原图移入回收站。 */
    data class DeleteRequest(
        val sender: IntentSender,
        val sourceUris: List<Uri>,
        val targetUris: List<Uri>,
        val exportedUri: Uri?,
        val successMessage: String,
        val fallbackMessage: String,
        val advanceAfter: Boolean,
    ) : UiEvent()
}
