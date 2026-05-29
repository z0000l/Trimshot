package com.trimshot.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trimshot.core.CropMode
import com.trimshot.core.CropParams
import com.trimshot.core.CropRect
import com.trimshot.data.Exporter
import com.trimshot.data.OutputConfig
import com.trimshot.data.OutputFormat
import com.trimshot.data.QueueItem
import com.trimshot.ui.components.CropOverlay
import kotlin.math.roundToInt

/**
 * 编辑屏 —— 大图 + 红框 + 八手柄 + 底部参数面板。
 *
 * M3 修复 / 新增:
 *  - SnackbarHost 由 Root 注入,导出反馈能弹出来
 *  - FilterChip → Material 3 SegmentedButton(选中态视觉更明确)
 *  - 八手柄拖动改框(在 CropOverlay 里)
 *  - "导出后移入回收站" Switch
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun EditScreen(
    item: QueueItem,
    items: List<QueueItem>,
    currentIndex: Int,
    output: OutputConfig,
    snapEnabled: Boolean,
    snackbarHost: SnackbarHostState,
    darkTheme: Boolean,
    onBack: () -> Unit,
    onPickMore: () -> Unit,
    onToggleTheme: () -> Unit,
    onSelectItem: (Int) -> Unit,
    onParamsChange: (CropParams) -> Unit,
    onRectChange: (CropRect) -> Unit,
    onReDetect: () -> Unit,
    onOutputChange: (OutputConfig) -> Unit,
    onDeleteOriginalChange: (Boolean) -> Unit,
    onSnapEnabledChange: (Boolean) -> Unit,
    onExport: () -> Unit,
) {
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            Column(Modifier.background(MaterialTheme.colorScheme.surface.copy(alpha = 0.94f))) {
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
                        TextButton(onClick = onToggleTheme) {
                            Text(if (darkTheme) "明亮" else "深色")
                        }
                        OutlinedButton(
                            onClick = onReDetect,
                            modifier = Modifier.padding(end = 8.dp),
                        ) { Text("重检") }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = Color.Transparent,
                    ),
                )
                QueueStrip(
                    items = items,
                    currentIndex = currentIndex,
                    onPickMore = onPickMore,
                    onSelectItem = onSelectItem,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
        bottomBar = {
            ParamsPanel(
                params = item.params,
                output = output,
                rect = item.rect,
                snapEnabled = snapEnabled,
                detected = item.detected,
                onParamsChange = onParamsChange,
                onOutputChange = onOutputChange,
                onDeleteOriginalChange = onDeleteOriginalChange,
                onSnapEnabledChange = onSnapEnabledChange,
                onExport = onExport,
            )
        },
    ) { padding ->
        Box(modifier = Modifier.fillMaxSize().padding(padding)) {
            CropOverlay(
                bitmap = item.bitmap,
                cropRect = item.rect,
                snapData = item.snap,
                snapEnabled = snapEnabled,
                edgeInset = item.params.edgeInset,
                autoFrameKey = item.viewportRevision.takeIf { item.detected },
                onRectChange = onRectChange,
                modifier = Modifier.fillMaxSize(),
            )
            if (!item.detected && item.error != null) {
                ErrorBanner(message = item.error, modifier = Modifier.align(Alignment.BottomCenter))
            }
        }
    }
}

@Composable
private fun QueueStrip(
    items: List<QueueItem>,
    currentIndex: Int,
    onPickMore: () -> Unit,
    onSelectItem: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    if (items.isEmpty()) return
    LazyRow(
        modifier = modifier
            .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.34f)),
        contentPadding = PaddingValues(start = 12.dp, top = 6.dp, end = 12.dp, bottom = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(items, key = { _, it -> it.id }) { index, queueItem ->
            QueueThumb(
                item = queueItem,
                selected = index == currentIndex,
                onClick = { onSelectItem(index) },
            )
        }
        item(key = "add") {
            QueueAddTile(onClick = onPickMore)
        }
    }
}

@Composable
private fun QueueThumb(
    item: QueueItem,
    selected: Boolean,
    onClick: () -> Unit,
) {
    val thumb = remember(item.id) { item.bitmap.asImageBitmap() }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.62f))
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.7f),
                shape = shape,
            )
            .clickable(onClick = onClick),
    ) {
        Image(
            bitmap = thumb,
            contentDescription = item.name,
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
private fun QueueAddTile(onClick: () -> Unit) {
    val shape = RoundedCornerShape(8.dp)
    val strokeColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.9f)
    Box(
        modifier = Modifier
            .size(48.dp)
            .clip(shape)
            .clickable(onClick = onClick)
            .drawBehind {
                drawRoundRect(
                    color = strokeColor,
                    style = Stroke(
                        width = 1.2.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(8.dp.toPx(), 5.dp.toPx())),
                    ),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(8.dp.toPx(), 8.dp.toPx()),
                )
            },
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = Icons.Default.Add,
            contentDescription = "添加图片",
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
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

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ParamsPanel(
    params: CropParams,
    output: OutputConfig,
    rect: CropRect,
    snapEnabled: Boolean,
    detected: Boolean,
    onParamsChange: (CropParams) -> Unit,
    onOutputChange: (OutputConfig) -> Unit,
    onDeleteOriginalChange: (Boolean) -> Unit,
    onSnapEnabledChange: (Boolean) -> Unit,
    onExport: () -> Unit,
) {
    Surface(tonalElevation = 4.dp, modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            // 模式分段 —— Material 3 SegmentedButton 选中态视觉更明确(填充 + 勾选 icon)。
            Row(verticalAlignment = Alignment.CenterVertically) {
                val modes = listOf(CropMode.SOLID to "纯色裁剪", CropMode.SMART to "智能识别")
                SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                    modes.forEachIndexed { i, (mode, label) ->
                        SegmentedButton(
                            selected = params.mode == mode,
                            onClick = { onParamsChange(params.copy(mode = mode)) },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = modes.size),
                        ) { Text(label) }
                    }
                }
                Text(
                    text = "${rect.width} × ${rect.height}",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(start = 8.dp),
                )
            }

            Box(Modifier.height(4.dp))

            SliderRow(
                label = "容差",
                value = params.fuzz,
                valueRange = 0f..100f,
                onValueChange = { onParamsChange(params.copy(fuzz = it)) },
                suffix = "${params.fuzz.roundToInt()}",
            )
            SliderRow(
                label = "外扩",
                value = params.padding.toFloat(),
                valueRange = 0f..200f,
                onValueChange = { onParamsChange(params.copy(padding = it.roundToInt())) },
                suffix = "${params.padding} px",
            )
            SliderRow(
                label = "内缩",
                value = params.edgeInset.toFloat(),
                valueRange = 0f..24f,
                onValueChange = { onParamsChange(params.copy(edgeInset = it.roundToInt())) },
                suffix = "${params.edgeInset} px",
            )

            HorizontalDivider(modifier = Modifier.padding(vertical = 4.dp))

            // 格式 + 导出
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "格式",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.width(48.dp),
                )
                val formats = OutputFormat.entries
                SingleChoiceSegmentedButtonRow(modifier = Modifier.weight(1f)) {
                    formats.forEachIndexed { i, fmt ->
                        SegmentedButton(
                            selected = output.format == fmt,
                            onClick = { onOutputChange(output.copy(format = fmt)) },
                            shape = SegmentedButtonDefaults.itemShape(index = i, count = formats.size),
                        ) { Text(fmt.name) }
                    }
                }
            }

            Box(Modifier.height(4.dp))

            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CompactSwitch(
                    checked = output.deleteOriginal,
                    enabled = Exporter.isDeleteSupported,
                    label = if (Exporter.isDeleteSupported) "移入回收站" else "需 Android 11+",
                    onCheckedChange = onDeleteOriginalChange,
                )
                CompactSwitch(
                    checked = snapEnabled,
                    enabled = detected,
                    label = "吸附",
                    onCheckedChange = onSnapEnabledChange,
                )
                Box(Modifier.weight(1f))
                Button(onClick = onExport, enabled = detected) { Text("导出") }
            }
        }
    }
}

@Composable
private fun CompactSwitch(
    checked: Boolean,
    enabled: Boolean,
    label: String,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(
            checked = checked,
            onCheckedChange = onCheckedChange,
            enabled = enabled,
        )
        Box(Modifier.width(6.dp))
        Text(
            text = label,
            fontSize = 12.sp,
            color = if (enabled)
                MaterialTheme.colorScheme.onSurface
            else
                MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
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
    Row(modifier = Modifier.height(34.dp), verticalAlignment = Alignment.CenterVertically) {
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
            modifier = Modifier.weight(1f).height(34.dp),
        )
        Text(
            text = suffix,
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.width(52.dp).padding(start = 8.dp),
        )
    }
}
