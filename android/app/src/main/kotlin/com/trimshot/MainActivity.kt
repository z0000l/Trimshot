package com.trimshot

import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trimshot.ui.screens.EditScreen
import com.trimshot.ui.screens.HomeScreen
import com.trimshot.ui.theme.TrimShotTheme
import com.trimshot.viewmodel.MainViewModel
import com.trimshot.viewmodel.UiEvent
import kotlinx.coroutines.launch

/**
 * 单 Activity + ViewModel + Compose 屏间切换。
 *
 * 路由判断:`currentIndex >= 0` → 编辑屏,否则 → 主屏。
 *
 * Snackbar 共享 —— HostState 在 Root 创建,两个屏的 Scaffold.snackbarHost 都引用它,
 * 这样 EditScreen 触发的"已导出"提示在屏内能看到;切回主屏后,如果还有 Snackbar
 * 没消失也跟过去。
 */
class MainActivity : ComponentActivity() {

    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrimShotTheme { Root(viewModel) }
        }
    }
}

@Composable
private fun Root(viewModel: MainViewModel) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val currentIndex by viewModel.currentIndex.collectAsStateWithLifecycle()
    val output by viewModel.output.collectAsStateWithLifecycle()
    val snapEnabled by viewModel.snapEnabled.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    suspend fun showExportSnackbar(uri: Uri?, message: String) {
        val r = snackbar.showSnackbar(
            message = message,
            actionLabel = if (uri != null) "查看" else null,
            withDismissAction = true,
        )
        if (uri != null && r == SnackbarResult.ActionPerformed) {
            runCatching {
                val view = android.content.Intent(android.content.Intent.ACTION_VIEW, uri)
                view.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                viewModel.getApplication<android.app.Application>().startActivity(view)
            }
        }
    }

    // 记当前等待删除确认的源 Uri —— 系统对话框关掉后用来回收队列项。
    var pendingDelete by remember { mutableStateOf<PendingDelete?>(null) }
    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        val pending = pendingDelete
        if (pending != null) {
            val confirmed = result.resultCode == android.app.Activity.RESULT_OK
            viewModel.finishDeleteRequest(
                uris = pending.sourceUris,
                confirmed = confirmed,
                advanceAfter = pending.advanceAfter,
            )
            scope.launch {
                showExportSnackbar(
                    uri = pending.exportedUri,
                    message = if (confirmed) pending.successMessage else pending.fallbackMessage,
                )
            }
        }
        pendingDelete = null
    }

    /** Switch onCheckedChange 委托:SAF 选图已给源图授权,开关只控制导出后的删除动作。 */
    val onDeleteOriginalChange: (Boolean) -> Unit = { enabled ->
        viewModel.setDeleteOriginal(enabled)
    }

    // 收一次性事件 → Snackbar / IntentSender。
    LaunchedEffect(Unit) {
        viewModel.events.collect { ev ->
            when (ev) {
                is UiEvent.Toast -> snackbar.showSnackbar(ev.message)
                is UiEvent.Exported -> {
                    showExportSnackbar(ev.uri, ev.message)
                }
                is UiEvent.DeleteRequest -> {
                    pendingDelete = PendingDelete(
                        sourceUris = ev.sourceUris,
                        exportedUri = ev.exportedUri,
                        successMessage = ev.successMessage,
                        fallbackMessage = ev.fallbackMessage,
                        advanceAfter = ev.advanceAfter,
                    )
                    deleteLauncher.launch(IntentSenderRequest.Builder(ev.sender).build())
                }
            }
        }
    }

    val current = items.getOrNull(currentIndex)
    if (current != null) {
        EditScreen(
            item = current,
            output = output,
            snapEnabled = snapEnabled,
            snackbarHost = snackbar,
            onBack = { viewModel.backToHome() },
            onParamsChange = { viewModel.updateParams(currentIndex, it) },
            onRectChange = { viewModel.updateRect(currentIndex, it) },
            onReDetect = { viewModel.reDetect(currentIndex) },
            onOutputChange = { viewModel.setOutput(it) },
            onDeleteOriginalChange = onDeleteOriginalChange,
            onSnapEnabledChange = { viewModel.setSnapEnabled(it) },
            onExport = { viewModel.exportCurrent() },
        )
    } else {
        HomeScreen(
            items = items,
            snackbarHost = snackbar,
            onPick = { uris -> viewModel.addUris(uris) },
            onItemClick = { idx -> viewModel.selectByIndex(idx) },
            onExportAll = { viewModel.exportAll() },
            onClear = { viewModel.clearAll() },
        )
    }
}

private data class PendingDelete(
    val sourceUris: List<Uri>,
    val exportedUri: Uri?,
    val successMessage: String,
    val fallbackMessage: String,
    val advanceAfter: Boolean,
)
