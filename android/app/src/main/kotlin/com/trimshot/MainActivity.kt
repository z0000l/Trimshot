package com.trimshot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
 * 顶层路由判断:`currentIndex >= 0` → 编辑屏,否则 → 主屏。
 * 跟 Windows 端"空状态 ↔ 工作区"的切换语义一致(都靠队列是否有当前选中决定)。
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

    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    // 一次性事件 → Snackbar。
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
                        viewModel.getApplication<android.app.Application>().let { ctx ->
                            runCatching {
                                val view = android.content.Intent(
                                    android.content.Intent.ACTION_VIEW,
                                    ev.uri,
                                )
                                view.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                                ctx.startActivity(view)
                            }
                        }
                    }
                }
            }
        }
    }

    val current = items.getOrNull(currentIndex)
    if (current != null) {
        EditScreen(
            item = current,
            output = output,
            onBack = { viewModel.backToHome() },
            onParamsChange = { viewModel.updateParams(currentIndex, it) },
            onReDetect = { viewModel.reDetect(currentIndex) },
            onOutputChange = { viewModel.setOutput(it) },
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
