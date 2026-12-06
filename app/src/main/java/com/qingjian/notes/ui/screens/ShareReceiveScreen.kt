package com.qingjian.notes.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Today
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.qingjian.notes.share.SharedContent
import com.qingjian.notes.ui.viewmodel.NotesViewModel
import com.qingjian.notes.util.ImageUtils
import com.qingjian.notes.util.toastLong
import com.qingjian.notes.util.toastShort
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * v12: 系统分享 / 划词分享的落地页。
 * 用户可以选择「新建笔记」或「追加到今日日记」, 避免分享后还要手动粘贴。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ShareReceiveScreen(
    content: SharedContent,
    viewModel: NotesViewModel,
    onClose: () -> Unit,
    onOpenNote: (Long) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var busy by remember { mutableStateOf(false) }

    // 系统返回键也要消费分享内容, 避免下次进入还停留在本页
    BackHandler(enabled = !busy) { onClose() }

    fun createNote() {
        if (busy) return
        scope.launch {
            busy = true
            val result = runCatching {
                when (val shared = content) {
                    is SharedContent.Text -> {
                        val title = shared.text.lineSequence().firstOrNull()
                            ?.trim().orEmpty().take(40).ifBlank { "分享的笔记" }
                        viewModel.createNoteFromShare(
                            context = context,
                            title = title,
                            content = shared.text
                        )
                    }
                    is SharedContent.Image -> {
                        val localUri = withContext(Dispatchers.IO) {
                            ImageUtils.copySharedImageToAppStorage(context, shared.uri)
                        } ?: throw IllegalStateException("无法读取分享的图片")
                        viewModel.createNoteFromShare(
                            context = context,
                            title = "分享的图片",
                            content = "",
                            imageUris = listOf(localUri)
                        )
                    }
                }
            }
            busy = false
            result.onSuccess { id -> onOpenNote(id) }
                .onFailure { e -> context.toastLong("保存失败：${e.message ?: "未知错误"}") }
        }
    }

    fun appendToJournal() {
        val text = (content as? SharedContent.Text)?.text ?: return
        if (busy) return
        scope.launch {
            busy = true
            val result = runCatching { viewModel.appendToDailyJournal(context, text) }
            busy = false
            result.onSuccess {
                context.toastShort("已追加到今日日记")
                onClose()
            }.onFailure { e ->
                context.toastLong("追加失败：${e.message ?: "未知错误"}")
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("分享到清笺") },
                navigationIcon = {
                    IconButton(onClick = onClose) {
                        Icon(Icons.Filled.Close, contentDescription = "关闭")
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
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                when (val shared = content) {
                    is SharedContent.Text -> {
                        Column(modifier = Modifier.padding(16.dp)) {
                            Text(
                                text = "文本内容",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = shared.text,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 16,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    is SharedContent.Image -> {
                        Column {
                            AsyncImage(
                                model = shared.uri,
                                contentDescription = "分享的图片",
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(240.dp)
                            )
                            Text(
                                text = "图片将被保存到本地并新建一条图文笔记",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(12.dp)
                            )
                        }
                    }
                }
            }

            Button(
                onClick = { createNote() },
                enabled = !busy,
                modifier = Modifier.fillMaxWidth()
            ) {
                if (busy) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(16.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onPrimary
                    )
                    Spacer(Modifier.size(8.dp))
                } else {
                    Icon(
                        Icons.Filled.Edit,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                }
                Text("新建笔记")
            }

            if (content is SharedContent.Text) {
                OutlinedButton(
                    onClick = { appendToJournal() },
                    enabled = !busy,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Icon(
                        Icons.Filled.Today,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(Modifier.size(8.dp))
                    Text("追加到今日日记")
                }
            }

            Text(
                text = "提示：图片会先复制到应用私有目录，分享来源的临时权限失效后仍可正常显示。",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
