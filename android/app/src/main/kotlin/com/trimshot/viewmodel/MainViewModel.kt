package com.trimshot.viewmodel

import android.app.Application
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 单 Activity 共享的状态机 —— 队列 + 当前选中 + 导出配置。
 *
 * 与 Windows `windows/src/main.ts` 控制器层对应:那边用全局 `store` + `currentItem()`,
 * 这边用 StateFlow + viewModelScope 协程。
 *
 * 注意:M2 单张闭环阶段不做并发批量导出(M4 才做)、不做手柄手势(M3 才做)。
 */
class MainViewModel(app: Application) : AndroidViewModel(app) {

    // ---- 状态 ----

    private val _items = MutableStateFlow<List<QueueItem>>(emptyList())
    val items: StateFlow<List<QueueItem>> = _items.asStateFlow()

    /** 当前编辑的图片在 items 里的索引;-1 表示在首页(无选中)。 */
    private val _currentIndex = MutableStateFlow(-1)
    val currentIndex: StateFlow<Int> = _currentIndex.asStateFlow()

    private val _output = MutableStateFlow(OutputConfig())
    val output: StateFlow<OutputConfig> = _output.asStateFlow()

    /** 一次性事件:导出成功/失败 → UI 弹 Snackbar。 */
    private val _events = MutableSharedFlow<UiEvent>(replay = 0, extraBufferCapacity = 8)
    val events: SharedFlow<UiEvent> = _events.asSharedFlow()

    // ---- 当前选中 ----

    /** 当前编辑项;null 表示没选中(在首页或队列为空)。 */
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
                    val item = ImageLoader.loadQueueItem(context, uri)
                    newOnes.add(item)
                } catch (e: Throwable) {
                    _events.tryEmit(UiEvent.Toast("加载失败:${e.message ?: "未知错误"}"))
                }
            }
            if (newOnes.isEmpty()) return@launch
            val merged = _items.value + newOnes
            _items.value = merged
            // 第一批图加进来 → 自动选中第一张并跳到编辑屏。
            if (_currentIndex.value < 0) {
                _currentIndex.value = _items.value.indexOfFirst { it.id == newOnes.first().id }
                detect(_currentIndex.value)
            } else {
                // 已经在编辑屏 → 仅追加,不切换焦点。
            }
        }
    }

    fun removeAt(index: Int) {
        val list = _items.value.toMutableList()
        if (index !in list.indices) return
        val removed = list.removeAt(index)
        removed.bitmap.recycle()
        _items.value = list
        // 调整当前索引
        val cur = _currentIndex.value
        if (cur == index) {
            _currentIndex.value = (cur).coerceAtMost(list.size - 1)
        } else if (cur > index) {
            _currentIndex.value = cur - 1
        }
    }

    fun clearAll() {
        _items.value.forEach { it.bitmap.recycle() }
        _items.value = emptyList()
        _currentIndex.value = -1
    }

    // ---- 检测 + 参数 ----

    fun updateParams(index: Int, params: CropParams) {
        mutate(index) { it.copy(params = params) }
        detect(index)
    }

    fun updateRect(index: Int, rect: CropRect) {
        mutate(index) { it.copy(rect = rect, detected = true) }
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

    // ---- 导出 ----

    fun setOutput(config: OutputConfig) {
        _output.value = config
    }

    fun exportCurrent() {
        val idx = _currentIndex.value
        val item = _items.value.getOrNull(idx) ?: return
        viewModelScope.launch {
            mutate(idx) { it.copy(status = ItemStatus.EXPORTING) }
            val out = _output.value
            try {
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
                mutate(idx) { it.copy(status = ItemStatus.EXPORTED) }
                _events.emit(UiEvent.Exported(uri, item.name))
            } catch (e: Throwable) {
                mutate(idx) { it.copy(status = ItemStatus.ERROR, error = e.message) }
                _events.emit(UiEvent.Toast("导出失败:${e.message ?: "未知错误"}"))
            }
        }
    }

    override fun onCleared() {
        super.onCleared()
        _items.value.forEach { runCatching { it.bitmap.recycle() } }
    }
}

/** UI 一次性事件 —— 用于触发 Snackbar / Toast 等。 */
sealed class UiEvent {
    data class Toast(val message: String) : UiEvent()
    data class Exported(val uri: Uri, val sourceName: String) : UiEvent()
}
