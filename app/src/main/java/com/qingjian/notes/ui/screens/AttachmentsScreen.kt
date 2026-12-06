package com.qingjian.notes.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AudioFile
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.qingjian.notes.data.AttachmentItem
import com.qingjian.notes.data.AttachmentKind
import com.qingjian.notes.ui.viewmodel.NotesViewModel
import com.qingjian.notes.util.AttachmentCleaner
import com.qingjian.notes.util.toastShort

/**
 * v12: 附件中心。
 *
 * 统一列出图片 (note_images) 与音频 (正文 [音频](uri)), 显示引用它的笔记;
 * 同时扫描应用私有目录, 找出删除笔记后遗留的无引用文件并支持一键清理。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AttachmentsScreen(
    viewModel: NotesViewModel,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit
) {
    val context = LocalContext.current
    val items by viewModel.attachments.collectAsState()
    val scan by viewModel.orphanScan.collectAsState()
    val scanning by viewModel.scanningOrphans.collectAsState()
    val cleanupResult by viewModel.cleanupResult.collectAsState()

    var filter by remember { mutableStateOf<AttachmentKind?>(null) }
    var showCleanupConfirm by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) { viewModel.scanOrphanAttachments(context) }
    LaunchedEffect(cleanupResult) {
        val deleted = cleanupResult ?: return@LaunchedEffect
        context.toastShort("已清理 $deleted 个无引用附件")
        viewModel.consumeCleanupResult()
        viewModel.scanOrphanAttachments(context)
    }

    val imageCount = items.count { it.kind == AttachmentKind.IMAGE }
    val audioCount = items.count { it.kind == AttachmentKind.AUDIO }
    val filtered = if (filter == null) items else items.filter { it.kind == filter }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("附件中心") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(onClick = { viewModel.scanOrphanAttachments(context) }, enabled = !scanning) {
                        Icon(Icons.Filled.Refresh, contentDescription = "重新扫描")
                    }
                    IconButton(
                        onClick = { showCleanupConfirm = true },
                        enabled = !scanning && !scan?.files.isNullOrEmpty()
                    ) {
                        Icon(Icons.Filled.DeleteSweep, contentDescription = "清理无引用附件")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(16.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Text(
                        text = "共 ${items.size} 个附件",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "图片 $imageCount · 音频 $audioCount",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = when {
                            scanning -> "正在扫描无引用附件…"
                            scan == null -> "尚未扫描"
                            scan?.files.isNullOrEmpty() -> "无引用附件：0 个"
                            else -> "无引用附件：${scan?.files?.size} 个 · " +
                                AttachmentCleaner.formatSize(scan?.totalBytes ?: 0L)
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = if (!scan?.files.isNullOrEmpty()) {
                            MaterialTheme.colorScheme.error
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    )
                    if (!scan?.files.isNullOrEmpty()) {
                        Spacer(Modifier.height(8.dp))
                        Button(onClick = { showCleanupConfirm = true }) {
                            Text("清理无引用附件")
                        }
                    }
                }
            }

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                FilterChip(
                    selected = filter == null,
                    onClick = { filter = null },
                    label = { Text("全部 ${items.size}") }
                )
                FilterChip(
                    selected = filter == AttachmentKind.IMAGE,
                    onClick = { filter = AttachmentKind.IMAGE },
                    label = { Text("图片 $imageCount") }
                )
                FilterChip(
                    selected = filter == AttachmentKind.AUDIO,
                    onClick = { filter = AttachmentKind.AUDIO },
                    label = { Text("音频 $audioCount") }
                )
            }

            if (filtered.isEmpty()) {
                Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                    Text(
                        text = if (items.isEmpty()) "还没有附件" else "当前筛选下没有附件",
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    items(filtered, key = { it.key }) { item ->
                        AttachmentRow(item = item, onOpenNote = onOpenNote)
                    }
                }
            }
        }
    }

    if (showCleanupConfirm) {
        val files = scan?.files.orEmpty()
        AlertDialog(
            onDismissRequest = { showCleanupConfirm = false },
            title = { Text("清理无引用附件") },
            text = {
                Text(
                    "将永久删除 ${files.size} 个文件 (" +
                        AttachmentCleaner.formatSize(scan?.totalBytes ?: 0L) +
                        ")。这些文件没有被任何笔记 (含回收站) 引用。此操作不可撤销。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    showCleanupConfirm = false
                    viewModel.deleteOrphanAttachments()
                }) { Text("确认清理") }
            },
            dismissButton = {
                TextButton(onClick = { showCleanupConfirm = false }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun AttachmentRow(
    item: AttachmentItem,
    onOpenNote: (Long) -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onOpenNote(item.noteId) },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surface
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (item.kind == AttachmentKind.IMAGE) {
                AsyncImage(
                    model = item.uri,
                    contentDescription = item.displayName,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(52.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(MaterialTheme.colorScheme.primaryContainer),
                    contentAlignment = Alignment.Center
                ) {
                    Icon(
                        Icons.Filled.AudioFile,
                        contentDescription = "音频",
                        tint = MaterialTheme.colorScheme.primary
                    )
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "引用自：${item.noteTitle.ifBlank { "无标题" }}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Icon(
                Icons.Filled.ChevronRight,
                contentDescription = "打开笔记",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
