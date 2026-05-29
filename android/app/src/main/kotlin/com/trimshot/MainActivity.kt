package com.trimshot

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Bundle
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.ui.platform.LocalContext
import com.trimshot.ui.screens.EditScreen
import com.trimshot.ui.screens.HomeScreen
import com.trimshot.ui.theme.TrimShotTheme
import com.trimshot.viewmodel.MainViewModel
import com.trimshot.viewmodel.UiEvent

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
            val systemDark = isSystemInDarkTheme()
            var darkTheme by rememberSaveable { mutableStateOf(systemDark) }
            TrimShotTheme(darkTheme = darkTheme) {
                Root(
                    viewModel = viewModel,
                    darkTheme = darkTheme,
                    onToggleTheme = { darkTheme = !darkTheme },
                )
            }
        }
    }
}

@Composable
private fun Root(
    viewModel: MainViewModel,
    darkTheme: Boolean,
    onToggleTheme: () -> Unit,
) {
    val items by viewModel.items.collectAsStateWithLifecycle()
    val currentIndex by viewModel.currentIndex.collectAsStateWithLifecycle()
    val output by viewModel.output.collectAsStateWithLifecycle()
    val snapEnabled by viewModel.snapEnabled.collectAsStateWithLifecycle()

    val snackbar = remember { SnackbarHostState() }
    val context = LocalContext.current
    val finishApp: () -> Unit = { context.findActivity()?.finish() }

    val picker = rememberLauncherForActivityResult(
        contract = OpenImagesForEdit(),
    ) { picked ->
        picked.uris.forEach { uri ->
            listOf(
                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                Intent.FLAG_GRANT_WRITE_URI_PERMISSION,
            ).forEach { flag ->
                if (picked.flags and flag != 0) {
                    runCatching {
                        context.contentResolver.takePersistableUriPermission(uri, flag)
                    }
                }
            }
        }
        if (picked.uris.isNotEmpty()) viewModel.addUris(picked.uris)
    }
    val launchPicker = { picker.launch(Unit) }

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
                targetUris = pending.targetUris,
                confirmed = confirmed,
                exportedUri = pending.exportedUri,
                successMessage = pending.successMessage,
                fallbackMessage = pending.fallbackMessage,
                advanceAfter = pending.advanceAfter,
            )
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
                        targetUris = ev.targetUris,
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

    val effectiveIndex = when {
        currentIndex in items.indices -> currentIndex
        items.isNotEmpty() -> 0
        else -> -1
    }
    LaunchedEffect(items.size, currentIndex, effectiveIndex) {
        if (effectiveIndex >= 0 && effectiveIndex != currentIndex) {
            viewModel.selectByIndex(effectiveIndex)
        }
    }

    val current = items.getOrNull(effectiveIndex)
    if (current != null) {
        EditScreen(
            item = current,
            items = items,
            currentIndex = effectiveIndex,
            output = output,
            snapEnabled = snapEnabled,
            snackbarHost = snackbar,
            darkTheme = darkTheme,
            onBack = finishApp,
            onPickMore = launchPicker,
            onToggleTheme = onToggleTheme,
            onSelectItem = { idx -> viewModel.selectByIndex(idx) },
            onParamsChange = { viewModel.updateParams(effectiveIndex, it) },
            onRectChange = { viewModel.updateRect(effectiveIndex, it) },
            onReDetect = { viewModel.reDetect(effectiveIndex) },
            onOutputChange = { viewModel.setOutput(it) },
            onDeleteOriginalChange = onDeleteOriginalChange,
            onSnapEnabledChange = { viewModel.setSnapEnabled(it) },
            onExport = { viewModel.exportCurrent() },
        )
    } else {
        HomeScreen(
            snackbarHost = snackbar,
            darkTheme = darkTheme,
            onPick = launchPicker,
            onToggleTheme = onToggleTheme,
        )
    }
}

private data class PendingDelete(
    val sourceUris: List<Uri>,
    val targetUris: List<Uri>,
    val exportedUri: Uri?,
    val successMessage: String,
    val fallbackMessage: String,
    val advanceAfter: Boolean,
)

private data class PickedImages(val uris: List<Uri>, val flags: Int)

private tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

private class OpenImagesForEdit : ActivityResultContract<Unit, PickedImages>() {
    override fun createIntent(context: Context, input: Unit): Intent {
        return Intent(Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            type = "image/*"
            putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION,
            )
        }
    }

    override fun parseResult(resultCode: Int, intent: Intent?): PickedImages {
        if (resultCode != Activity.RESULT_OK || intent == null) {
            return PickedImages(emptyList(), 0)
        }
        val uris = buildList {
            val clipData = intent.clipData
            if (clipData != null) {
                for (i in 0 until clipData.itemCount) {
                    clipData.getItemAt(i).uri?.let(::add)
                }
            } else {
                intent.data?.let(::add)
            }
        }.take(20)
        return PickedImages(uris, intent.flags)
    }
}
