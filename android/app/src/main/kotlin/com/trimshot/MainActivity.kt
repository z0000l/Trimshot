package com.trimshot

import android.os.Bundle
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.trimshot.data.Exporter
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

    val context = LocalContext.current
    val snackbar = remember { SnackbarHostState() }
    val scope = androidx.compose.runtime.rememberCoroutineScope()

    // 记当前等待删除确认的源 Uri —— 系统对话框关掉后用来回收队列项。
    var pendingDeleteUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val deleteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartIntentSenderForResult(),
    ) { result ->
        if (result.resultCode == android.app.Activity.RESULT_OK) {
            pendingDeleteUri?.let { viewModel.confirmDeleted(it) }
        }
        pendingDeleteUri = null
    }

    // 读媒体权限 launcher —— 用户开"删除原图"Switch 时按需弹一次。
    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { granted ->
        if (granted) {
            viewModel.setDeleteOriginal(true)
        } else {
            scope.launch {
                snackbar.showSnackbar("未授予读媒体权限,无法启用自动删除")
            }
        }
    }

    /** Switch onCheckedChange 委托:开 → 必要时弹权限;关 → 直接关。 */
    val onDeleteOriginalChange: (Boolean) -> Unit = { enabled ->
        if (!enabled) {
            viewModel.setDeleteOriginal(false)
        } else if (Exporter.hasReadMediaPermission(context)) {
            viewModel.setDeleteOriginal(true)
        } else {
            permLauncher.launch(Exporter.requiredReadPermission())
        }
    }

    // 收一次性事件 → Snackbar / IntentSender。
    LaunchedEffect(Unit) {
        viewModel.events.collect { ev ->
            when (ev) {
                is UiEvent.Toast -> snackbar.showSnackbar(ev.message)
                is UiEvent.Exported -> {
                    val r = snackbar.showSnackbar(
                        message = "已导出 ${ev.sourceName} → Pictures/TrimShot",
                        actionLabel = "查看",
                        withDismissAction = true,
                    )
                    if (r == SnackbarResult.ActionPerformed) {
                        runCatching {
                            val view = android.content.Intent(android.content.Intent.ACTION_VIEW, ev.uri)
                            view.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                            viewModel.getApplication<android.app.Application>().startActivity(view)
                        }
                    }
                }
                is UiEvent.DeleteRequest -> {
                    pendingDeleteUri = ev.sourceUri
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
            snackbarHost = snackbar,
            onBack = { viewModel.backToHome() },
            onParamsChange = { viewModel.updateParams(currentIndex, it) },
            onRectChange = { viewModel.updateRect(currentIndex, it) },
            onReDetect = { viewModel.reDetect(currentIndex) },
            onOutputChange = { viewModel.setOutput(it) },
            onDeleteOriginalChange = onDeleteOriginalChange,
            onExport = { viewModel.exportCurrent() },
        )
    } else {
        HomeScreen(
            items = items,
            snackbarHost = snackbar,
            onPick = { uris -> viewModel.addUris(uris) },
            onItemClick = { idx -> viewModel.selectByIndex(idx) },
            onClear = { viewModel.clearAll() },
        )
    }
}
