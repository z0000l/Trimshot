package com.trimshot.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.trimshot.ui.theme.BrandLogo

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeScreen(
    snackbarHost: SnackbarHostState,
    darkTheme: Boolean,
    onPick: () -> Unit,
    onToggleTheme: () -> Unit,
) {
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
                    TextButton(onClick = onToggleTheme) {
                        Text(if (darkTheme) "明亮" else "深色")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.surface,
                ),
            )
        },
        snackbarHost = { SnackbarHost(snackbarHost) },
    ) { padding ->
        PickEntry(
            onPick = onPick,
            modifier = Modifier.padding(padding),
        )
    }
}

@Composable
private fun PickEntry(
    onPick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        BrandLogo(size = 88.dp, cornerRadius = 20.dp)
        Box(Modifier.height(22.dp))
        Text(
            text = "选择图片开始裁剪",
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold,
        )
        Box(Modifier.height(8.dp))
        Text(
            text = "支持 PNG / JPG / WebP / HEIC",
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
