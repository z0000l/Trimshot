package com.trimshot.ui.theme

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 品牌 logo —— 圆角靛蓝底 + 双 L 裁剪角(┏ ┛)。
 *
 * 与 Windows 端 `windows/src-tauri/icons/icon.ico`(gen-icons.mjs)同款,
 * 现用更轻的圆角线条:归一化 inset=0.325,t=0.06,arm=0.19。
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
        val inset = s * 0.325f
        val t = s * 0.06f
        val arm = s * 0.19f
        val e = s - inset

        val topLeft = Path().apply {
            moveTo(inset + arm, inset)
            lineTo(inset, inset)
            lineTo(inset, inset + arm)
        }
        val bottomRight = Path().apply {
            moveTo(e - arm, e)
            lineTo(e, e)
            lineTo(e, e - arm)
        }
        val stroke = Stroke(width = t, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawPath(path = topLeft, color = foreground, style = stroke)
        drawPath(path = bottomRight, color = foreground, style = stroke)
    }
}
