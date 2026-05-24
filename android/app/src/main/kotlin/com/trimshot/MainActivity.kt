package com.trimshot

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import com.trimshot.ui.theme.TrimShotTheme

/**
 * 主 Activity —— Android M1 阶段是个最小的 Compose 骨架,
 * 验证 Material 3 + 主题 + 算法模块都能链接进来。
 * Photo Picker / 编辑屏 / 批量导出在后续 milestone(M2~M6)。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            TrimShotTheme {
                Scaffold(modifier = Modifier.fillMaxSize()) { inner ->
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(inner)
                            .padding(24.dpAlias()),
                        verticalArrangement = Arrangement.Center,
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = "裁图大师",
                            style = MaterialTheme.typography.headlineMedium,
                        )
                        Text(
                            text = "M1 — 算法核心就绪(见 :core 模块单测)",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                    }
                }
            }
        }
    }
}

// Compose `Dp` 字面量在 Kotlin 里要 import `dp` 扩展。挪到这避免主入口 import 杂乱。
@Suppress("NOTHING_TO_INLINE")
private inline fun Int.dpAlias() = androidx.compose.ui.unit.Dp(this.toFloat())

@Preview(showBackground = true)
@Composable
private fun MainPreview() {
    TrimShotTheme {
        Text("裁图大师")
    }
}
