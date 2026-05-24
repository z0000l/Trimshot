package com.trimshot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trimshot.core.CropMode
import com.trimshot.core.CropParams
import com.trimshot.data.OutputConfig
import com.trimshot.data.OutputFormat
import com.trimshot.data.QueueItem
import com.trimshot.ui.components.CropOverlay
import kotlin.math.roundToInt

/**
 * 编辑屏 —— 大图 + 红框 + 底部 Sheet 参数面板。
 *
 * 与 Windows 端"中栏编辑器 + 右栏 inspector"对应:Android 屏幕窄,
 * 改为顶部 AppBar + 全屏 CropOverlay + 底部参数面板的纵向布局。
 *
 * M2 阶段:自动检测的红框 + 容差/外扩滑块联动 + 模式切换 + 输出格式选择 + 导出。
 * M3 加八手柄微调;M4 加批量;M6 加更多设置项。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(
    item: QueueItem,
    output: OutputConfig,
    onBack: () -> Unit,
    onParamsChange: (CropParams) -> Unit,
    onReDetect: () -> Unit,
    onOutputChange: (OutputConfig) -> Unit,
    onExport: () -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        text = item.name,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    OutlinedButton(
                        onClick = onReDetect,
                        modifier = Modifier.padding(end = 8.dp),
                    ) { Text("重新检测") }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        bottomBar = {
            ParamsPanel(
                params = item.params,
                output = output,
                rect = item.rect,
                detected = item.detected,
                onParamsChange = onParamsChange,
                onOutputChange = onOutputChange,
                onExport = onExport,
            )
        },
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
        ) {
            CropOverlay(
                bitmap = item.bitmap,
                cropRect = item.rect,
                modifier = Modifier.fillMaxSize(),
            )
            if (!item.detected && item.error != null) {
                ErrorBanner(message = item.error, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun ErrorBanner(message: String, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.padding(16.dp),
        shape = RoundedCornerShape(10.dp),
        color = MaterialTheme.colorScheme.errorContainer,
    ) {
        Text(
            text = "⚠ $message",
            color = MaterialTheme.colorScheme.onErrorContainer,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            fontSize = 12.sp,
        )
    }
}

@Composable
private fun ParamsPanel(
    params: CropParams,
    output: OutputConfig,
    rect: com.trimshot.core.CropRect,
    detected: Boolean,
    onParamsChange: (CropParams) -> Unit,
    onOutputChange: (OutputConfig) -> Unit,
    onExport: () -> Unit,
) {
    Surface(
        tonalElevation = 4.dp,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            // 模式分段
            Row(verticalAlignment = Alignment.CenterVertically) {
                FilterChip(
                    selected = params.mode == CropMode.SOLID,
                    onClick = { onParamsChange(params.copy(mode = CropMode.SOLID)) },
                    label = { Text("纯色裁剪") },
                )
                Box(Modifier.width(8.dp))
                FilterChip(
                    selected = params.mode == CropMode.SMART,
                    onClick = { onParamsChange(params.copy(mode = CropMode.SMART)) },
                    label = { Text("智能识别") },
                )
                Box(Modifier.weight(1f))
                Text(
                    text = "${rect.width} × ${rect.height}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            Box(Modifier.height(8.dp))

            // 容差滑块
            SliderRow(
                label = "容差",
                value = params.fuzz,
                valueRange = 0f..100f,
                onValueChange = { onParamsChange(params.copy(fuzz = it)) },
                suffix = "${params.fuzz.roundToInt()}",
            )
            // 外扩滑块
            SliderRow(
                label = "外扩",
                value = params.padding.toFloat(),
                valueRange = 0f..200f,
                onValueChange = { onParamsChange(params.copy(padding = it.roundToInt())) },
                suffix = "${params.padding} px",
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 8.dp))

            // 输出格式 + 导出
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "格式",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Box(Modifier.width(8.dp))
                OutputFormat.entries.forEach { fmt ->
                    FilterChip(
                        selected = output.format == fmt,
                        onClick = { onOutputChange(output.copy(format = fmt)) },
                        label = { Text(fmt.name) },
                        modifier = Modifier.padding(end = 4.dp),
                    )
                }
                Box(Modifier.weight(1f))
                Button(
                    onClick = onExport,
                    enabled = detected,
                ) { Text("导出") }
            }
        }
    }
}

@Composable
private fun SliderRow(
    label: String,
    value: Float,
    valueRange: ClosedFloatingPointRange<Float>,
    onValueChange: (Float) -> Unit,
    suffix: String,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(
            text = label,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.width(48.dp),
        )
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = suffix,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(48.dp),
        )
    }
}
