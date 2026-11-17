package com.example.notes.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.example.notes.NotesApplication
import com.example.notes.sync.WebDavSettings
import com.example.notes.sync.WebDavSyncManager
import com.example.notes.util.formatTimestamp
import com.example.notes.widget.NotesAppWidget
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * 设置页的 WebDAV 同步卡片。
 *
 * 说明: 这是真实网络同步 (PROPFIND/PUT/GET), 不再是延时弹 Toast。
 * 同步失败 / 部分失败都会如实展示, 不会误报"同步完成"。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun WebDavSyncCard() {
    val context = LocalContext.current
    val repository = remember(context) {
        (context.applicationContext as NotesApplication).repository
    }
    val settings = remember(context) { WebDavSettings(context.applicationContext) }
    val manager = remember(context) { WebDavSyncManager(context.applicationContext, repository) }
    val scope = rememberCoroutineScope()

    var config by remember { mutableStateOf(settings.load()) }
    var lastSyncAt by remember { mutableStateOf(settings.lastSyncAt) }
    var status by remember { mutableStateOf(settings.lastResult) }
    var expanded by remember { mutableStateOf(!config.isConfigured) }
    var syncing by remember { mutableStateOf(false) }
    var testing by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = Icons.Filled.Sync,
                    contentDescription = "WebDAV 同步",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(24.dp)
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    text = "WebDAV 同步",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                text = "支持 Nextcloud / 坚果云 · 按更新时间双向增量同步, 冲突保留双版本",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = "当前同步笔记正文与元数据；图片 / 音频附件不参与同步。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(Modifier.height(8.dp))
            Text(
                text = if (lastSyncAt > 0L) "上次同步：${formatTimestamp(lastSyncAt)}" else "尚未同步",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            if (status.isNotBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = status,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            error?.let { message ->
                Spacer(Modifier.height(4.dp))
                Text(
                    text = message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error
                )
            }

            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(
                    onClick = {
                        settings.save(config)
                        error = null
                        status = "正在同步…"
                        scope.launch {
                            syncing = true
                            val result = runCatching {
                                manager.sync(config) { step -> status = step }
                            }
                            syncing = false
                            result.onSuccess { outcome ->
                                lastSyncAt = settings.lastSyncAt
                                status = outcome.summary()
                                NotesAppWidget.requestRefresh(context)
                            }.onFailure { e ->
                                Timber.tag("WebDavSync").e(e, "sync failed")
                                status = ""
                                error = "同步失败：${e.message ?: "网络错误"}"
                            }
                        }
                    },
                    enabled = config.isConfigured && !syncing && !testing
                ) {
                    if (syncing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onPrimary
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("同步中…")
                    } else {
                        Text("立即同步")
                    }
                }
                TextButton(
                    onClick = {
                        settings.save(config)
                        error = null
                        scope.launch {
                            testing = true
                            status = "正在测试连接…"
                            val result = runCatching { manager.testConnection(config) }
                            testing = false
                            result.onSuccess { status = it }
                                .onFailure {
                                    status = ""
                                    error = "连接失败：${it.message ?: "网络错误"}"
                                }
                        }
                    },
                    enabled = config.isConfigured && !syncing && !testing
                ) {
                    Text("测试连接")
                }
                TextButton(onClick = { expanded = !expanded }) {
                    Text(if (expanded) "收起配置" else "服务器配置")
                }
            }

            if (expanded) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = config.baseUrl,
                    onValueChange = { config = config.copy(baseUrl = it) },
                    label = { Text("WebDAV 文件夹地址") },
                    placeholder = { Text("https://dav.jianguoyun.com/dav/qingjian/") },
                    singleLine = true,
                    enabled = !syncing && !testing,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "填写目标文件夹的完整 URL, 以 / 结尾。Nextcloud 示例：\n" +
                        "https://你的域名/remote.php/dav/files/用户名/qingjian/",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = config.username,
                    onValueChange = { config = config.copy(username = it) },
                    label = { Text("用户名") },
                    singleLine = true,
                    enabled = !syncing && !testing,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = config.password,
                    onValueChange = { config = config.copy(password = it) },
                    label = { Text("密码 / 应用密码") },
                    singleLine = true,
                    visualTransformation = PasswordVisualTransformation(),
                    enabled = !syncing && !testing,
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(6.dp))
                Text(
                    text = "坚果云请使用「第三方应用 → 应用密码」；凭据只保存在本机应用私有存储。",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}
