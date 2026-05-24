package com.trimshot.ui.screens

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.Image
import com.trimshot.data.QueueItem
import com.trimshot.ui.theme.BrandLogo

/**
 * 主屏 —— 选图入口 + 队列网格。
 *
 * 与 Windows 端三栏布局不同(Android 屏幕窄,用单列网格);仍保留:
 *  - 顶栏 brand + 标题
 *  - 空状态居中插画 + 大按钮
 *  - 有图后:Grid 缩略图 + FAB 继续加图
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    items: List<QueueItem>,
    snackbarHost: SnackbarHostState,
    onPick: (List<android.net.Uri>) -> Unit,
    onItemClick: (Int) -> Unit,
    onClear: () -> Unit,
) {
    // Photo Picker —— API 33+ 原生,旧版自动回落到 ACTION_OPEN_DOCUMENT。
    val picker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickMultipleVisualMedia(maxItems = 20),
    ) { uris ->
        if (uris.isNotEmpty()) onPick(uris)
    }
    val launchPicker = {
        picker.launch(
            androidx.activity.result.PickVisualMediaRequest(
                ActivityResultContracts.PickVisualMedia.ImageOnly
            )
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = {
                    Box(Modifier.padding(start = 12.dp)) { BrandLogo(size = 28.dp) }
                },
                title = {
                    Text(
                        text = "裁图大师",
                        fontWeight = FontWeight.Bold,
                        fontSize = 18.sp,
                    )
                },
                actions = {
                    if (items.isNotEmpty()) {
                        Button(
                            onClick = onClear,
                            modifier = Modifier.padding(end = 8.dp),
                        ) { Text("清空") }
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
        floatingActionButton = {
            if (items.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = launchPicker,
                    text = { Text("添加") },
                    icon = { Icon(Icons.Default.Add, contentDescription = null) },
                )
            }
        },
    ) { padding ->
        if (items.isEmpty()) {
            EmptyState(onPick = launchPicker, modifier = Modifier.padding(padding))
        } else {
            QueueGrid(items = items, onItemClick = onItemClick, contentPadding = padding)
        }
    }
}

@Composable
private fun EmptyState(onPick: () -> Unit, modifier: Modifier = Modifier) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandLogo(size = 96.dp, cornerRadius = 24.dp)
        Box(Modifier.height(24.dp))
        Text(
            text = "拖入或选择图片",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Box(Modifier.height(8.dp))
        Text(
            text = "支持 PNG / JPG / WebP / HEIC,自动裁掉四周留白",
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        Box(Modifier.height(24.dp))
        Button(onClick = onPick) {
            Icon(Icons.Default.Add, contentDescription = null)
            Box(Modifier.width(8.dp))
            Text("选择图片")
        }
    }
}

@Composable
private fun QueueGrid(
    items: List<QueueItem>,
    onItemClick: (Int) -> Unit,
    contentPadding: PaddingValues,
) {
    LazyVerticalGrid(
        columns = GridCells.Adaptive(minSize = 120.dp),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 12.dp,
            end = 12.dp,
            top = contentPadding.calculateTopPadding() + 8.dp,
            bottom = contentPadding.calculateBottomPadding() + 96.dp, // FAB 让位
        ),
        verticalArrangement = Arrangement.spacedBy(10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        itemsIndexed(items, key = { _, it -> it.id }) { idx, item ->
            QueueCard(item = item, onClick = { onItemClick(idx) })
        }
    }
}

@Composable
private fun QueueCard(item: QueueItem, onClick: () -> Unit) {
    val thumb = remember(item.id) { item.bitmap.asImageBitmap() }
    Column(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant,
                shape = RoundedCornerShape(12.dp),
            )
            .background(MaterialTheme.colorScheme.surface),
    ) {
        Box(Modifier.fillMaxWidth().height(110.dp)) {
            Image(
                bitmap = thumb,
                contentDescription = item.name,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color(0xFFEFEFEF))
                    .clip(RoundedCornerShape(topStart = 12.dp, topEnd = 12.dp)),
            )
            // 状态徽标(右上角)
            StatusBadge(item, modifier = Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Column(Modifier.padding(8.dp)) {
            Text(
                text = item.name,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "${item.width} × ${item.height}",
                fontSize = 10.5.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Button(
            onClick = onClick,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 8.dp, end = 8.dp, bottom = 8.dp),
        ) { Text("编辑") }
    }
}

@Composable
private fun StatusBadge(item: QueueItem, modifier: Modifier = Modifier) {
    val (text, color) = when (item.status) {
        com.trimshot.data.ItemStatus.PENDING -> "待处理" to MaterialTheme.colorScheme.outline
        com.trimshot.data.ItemStatus.READY -> "已就绪" to MaterialTheme.colorScheme.primary
        com.trimshot.data.ItemStatus.EXPORTING -> "导出中" to MaterialTheme.colorScheme.tertiary
        com.trimshot.data.ItemStatus.EXPORTED -> "已导出" to Color(0xFF34C759)
        com.trimshot.data.ItemStatus.ERROR -> "出错" to MaterialTheme.colorScheme.error
    }
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.9f))
            .padding(horizontal = 6.dp, vertical = 2.dp),
    ) {
        Text(text = text, color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold)
    }
}
