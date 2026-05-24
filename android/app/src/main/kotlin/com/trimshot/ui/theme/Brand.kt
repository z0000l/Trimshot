package com.trimshot.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.layout
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.Canvas

/**
 * 品牌 logo —— 圆角靛蓝底 + 双 L 裁剪角(┏ ┛)。
 *
 * 与 Windows 端 `windows/src-tauri/icons/icon.ico`(gen-icons.mjs)同款,
 * 几何参数(归一化 inset=0.28, t=0.092, arm=0.24)完全一致。
 */
@Composable
fun BrandLogo(
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
    background: Color = MaterialTheme.colorScheme.primary,
    foreground: Color = MaterialTheme.colorScheme.onPrimary,
    cornerRadius: Dp = 8.dp,
) {
    Canvas(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(cornerRadius))
            .background(background),
    ) {
        val s = this.size.minDimension
        val inset = s * 0.28f
        val t = s * 0.092f
        val arm = s * 0.24f
        val e = s - inset

        // 左上 ┏:水平短臂
        drawRect(
            color = foreground,
            topLeft = Offset(inset, inset),
            size = Size(arm, t),
        )
        // 左上 ┏:垂直短臂
        drawRect(
            color = foreground,
            topLeft = Offset(inset, inset),
            size = Size(t, arm),
        )
        // 右下 ┛:水平短臂
        drawRect(
            color = foreground,
            topLeft = Offset(e - arm, e - t),
            size = Size(arm, t),
        )
        // 右下 ┛:垂直短臂
        drawRect(
            color = foreground,
            topLeft = Offset(e - t, e - arm),
            size = Size(t, arm),
        )
    }
}
