package com.qingjian.notes.ui.screens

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Label
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qingjian.notes.data.NoteEntity
import com.qingjian.notes.ui.viewmodel.NotesViewModel
import com.qingjian.notes.util.formatRelativeTime

/**
 * v12: 每日回顾 / 随机漫游。
 * 每次进入或点「换一批」, 按"上次查看时间"加权抽取 3 条很久没看的旧笔记,
 * 支持 再看 / 归档 / 加标签, 让沉淀的笔记重新被用起来。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DailyReviewScreen(
    viewModel: NotesViewModel,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit
) {
    val notes by viewModel.reviewNotes.collectAsState()
    val loading by viewModel.reviewLoading.collectAsState()
    var tagTarget by remember { mutableStateOf<NoteEntity?>(null) }
    var tagText by remember { mutableStateOf("") }

    LaunchedEffect(Unit) { viewModel.refreshDailyReview() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("每日回顾") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { viewModel.refreshDailyReview() },
                        enabled = !loading
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "换一批")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        }
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            if (loading && notes.isEmpty()) {
                CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
            } else if (notes.isEmpty()) {
                Column(
                    modifier = Modifier.align(Alignment.Center),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Icon(
                        Icons.Filled.AutoAwesome,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(40.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    Text("还没有可回顾的笔记", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    item {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant
                            )
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = "今天翻出 ${notes.size} 条旧笔记",
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Spacer(Modifier.height(2.dp))
                                Text(
                                    text = "越久没看越容易被选中，看看有没有值得续写的内容。",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                    items(notes, key = { it.id }) { note ->
                        ReviewCard(
                            note = note,
                            onRead = {
                                viewModel.markViewed(note.id)
                                onOpenNote(note.id)
                            },
                            onArchive = { viewModel.archiveReviewNote(note) },
                            onAddTag = {
                                tagTarget = note
                                tagText = ""
                            }
                        )
                    }
                }
            }
        }
    }

    tagTarget?.let { note ->
        AlertDialog(
            onDismissRequest = { tagTarget = null },
            title = { Text("加标签") },
            text = {
                Column {
                    Text(
                        text = "为「${note.title.ifBlank { "无标题" }}」添加标签",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(Modifier.height(8.dp))
                    OutlinedTextField(
                        value = tagText,
                        onValueChange = { tagText = it },
                        singleLine = true,
                        label = { Text("标签名") }
                    )
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        viewModel.addTagFromReview(note, tagText)
                        tagTarget = null
                    },
                    enabled = tagText.isNotBlank()
                ) { Text("添加") }
            },
            dismissButton = {
                TextButton(onClick = { tagTarget = null }) { Text("取消") }
            }
        )
    }
}

@Composable
private fun ReviewCard(
    note: NoteEntity,
    onRead: () -> Unit,
    onArchive: () -> Unit,
    onAddTag: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text(
                text = note.title.ifBlank { "无标题" },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            val snippet = note.content.replace('\n', ' ').trim()
            if (snippet.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = snippet,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(6.dp))
            Text(
                text = buildString {
                    append("创建于 ${formatRelativeTime(note.createdAt)}")
                    note.lastViewedAt?.let { append(" · 上次查看 ${formatRelativeTime(it)}") }
                },
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            val tags = note.tags.split(",").map { it.trim() }.filter { it.isNotBlank() }
            if (tags.isNotEmpty()) {
                Spacer(Modifier.height(4.dp))
                Text(
                    text = tags.joinToString("  ") { "#$it" },
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton(onClick = onRead) {
                    Icon(Icons.Filled.Visibility, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("再看")
                }
                TextButton(onClick = onAddTag) {
                    Icon(Icons.Filled.Label, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.size(4.dp))
                    Text("加标签")
                }
                TextButton(onClick = onArchive) {
                    Text("归档")
                }
            }
        }
    }
}
