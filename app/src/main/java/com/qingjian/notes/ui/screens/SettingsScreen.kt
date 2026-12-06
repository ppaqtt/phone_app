package com.qingjian.notes.ui.screens

import android.content.Context
import android.content.Intent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Cloud
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudSync
import androidx.compose.material.icons.filled.CloudUpload
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.DeleteSweep
import androidx.compose.material.icons.filled.Feedback
import androidx.compose.material.icons.filled.FileOpen
import androidx.compose.material.icons.filled.Fingerprint
import androidx.compose.material.icons.filled.Gavel
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.OpenInBrowser
import androidx.compose.material.icons.filled.PrivacyTip
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.qingjian.notes.BuildConfig
import com.qingjian.notes.NotesApplication
import com.qingjian.notes.R
import com.qingjian.notes.data.DEFAULT_COLOR
import com.qingjian.notes.ui.theme.ColorTheme
import com.qingjian.notes.ui.theme.DarkMode
import com.qingjian.notes.ui.theme.FontScale
import com.qingjian.notes.ui.theme.ScreenOrientation
import com.qingjian.notes.ui.theme.rememberThemePreference
import com.qingjian.notes.ui.viewmodel.NotesViewModel
import com.qingjian.notes.util.AppLockStore
import com.qingjian.notes.util.AppUpdateChecker
import com.qingjian.notes.util.BiometricHelper
import com.qingjian.notes.util.ChangelogData
import com.qingjian.notes.util.DocumentImporter
import com.qingjian.notes.util.NoUpdateDialog
import com.qingjian.notes.util.SyncConfig
import com.qingjian.notes.util.UpdateAvailableDialog
import com.qingjian.notes.util.WebDavSyncManager
import com.qingjian.notes.util.toastLong
import com.qingjian.notes.util.toastShort
import com.qingjian.notes.work.SyncWorker
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private const val FEEDBACK_URL =
    "https://docs.qq.com/form/page/DVk56eEJwc3diVUVZ"

/** P102: 官方QQ群链接 */
private const val QQ_GROUP_URL =
    "https://qm.qq.com/q/rbxVPtqTD"

/** 官方QQ群号 (用于 mqqapi:// 唤起手Q加群卡片) */
private const val QQ_GROUP_UIN = "859392473"

/** 内部法律页面枚举 (用于本地切换 AboutLegalScreen) */
private enum class LegalPage { PRIVACY, TERMS }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    viewModel: NotesViewModel,
    onBack: () -> Unit,
    onNoteImported: (Long) -> Unit
) {
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var showUpdateDialog by remember { mutableStateOf(false) }
    var showNoUpdateTip by remember { mutableStateOf(false) }
    var isChecking by remember { mutableStateOf(false) }
    var lastCheckResult by remember { mutableStateOf<AppUpdateChecker.UpdateCheckResult?>(null) }

    // 文档导入 (PDF / DOCX / 文本)
    var isImporting by remember { mutableStateOf(false) }
    val importDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: android.net.Uri? ->
        if (uri != null) {
            isImporting = true
            scope.launch {
                val result = runCatching {
                    val document = DocumentImporter.import(context, uri)
                    viewModel.saveNote(
                        context = context,
                        id = 0L,
                        title = document.title,
                        content = document.content,
                        categoryId = null,
                        tags = emptyList(),
                        isPinned = false,
                        color = DEFAULT_COLOR
                    ) to document
                }
                isImporting = false
                result.onSuccess { (noteId, document) ->
                    context.toastLong("已导入《${document.title}》(${document.content.length} 字)")
                    onNoteImported(noteId)
                }.onFailure {
                    context.toastLong("导入失败: ${it.message}")
                }
            }
        }
    }

    // 法律页面本地切换 (隐私政策 / 使用条款)
    var legalPage by remember { mutableStateOf<LegalPage?>(null) }

    // F1: 备份相关
    var showImportConfirm by remember { mutableStateOf(false) }
    var pendingImportUri by remember { mutableStateOf<android.net.Uri?>(null) }
    val snackbarHostState = remember { SnackbarHostState() }
    val backupState by viewModel.backupState.collectAsState()

    // F1: 把备份结果以 Toast / Snackbar 形式反馈
    LaunchedEffect(backupState) {
        when (val s = backupState) {
            is NotesViewModel.BackupState.Success -> {
                snackbarHostState.showSnackbar(s.message)
                viewModel.consumeBackupState()
            }
            is NotesViewModel.BackupState.Error -> {
                context.toastLong(s.message)
                viewModel.consumeBackupState()
            }
            else -> Unit
        }
    }

    // F1: SAF - 创建文档 (导出) — 用户选好目标文件后回调
    val createDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri ->
        if (uri != null) {
            viewModel.exportBackup(context, uri, BuildConfig.VERSION_NAME)
        }
    }

    // 高价值/低工作量: 一键导出全部笔记为 Markdown ZIP
    val createZipLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val result = viewModel.exportAllNotesAsZip(context, uri)
                snackbarHostState.showSnackbar("已导出 $result 条笔记")
            }
        }
    }

    // F1: SAF - 打开文档 (导入) — 用户选好源文件后先弹确认对话框
    val openDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            pendingImportUri = uri
            showImportConfirm = true
        }
    }

    // === 静态站导出 ===
    val categories by viewModel.categories.collectAsState()
    var showSiteCategoryPicker by remember { mutableStateOf(false) }
    var pendingSiteCategoryId by remember { mutableStateOf<Long?>(null) }
    var pendingSiteTitle by remember { mutableStateOf("我的笔记") }
    val createSiteLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/zip")
    ) { uri ->
        if (uri != null) {
            scope.launch {
                val title = pendingSiteTitle
                runCatching {
                    viewModel.exportStaticSite(context, uri, pendingSiteCategoryId, title)
                }.onSuccess { count ->
                    snackbarHostState.showSnackbar("静态站已导出: $count 篇笔记 (ZIP)")
                }.onFailure { e ->
                    context.toastLong("导出失败: ${e.message ?: "未知错误"}")
                }
            }
        }
    }

    if (legalPage != null) {
        val (title, rawResId) = when (legalPage) {
            LegalPage.PRIVACY -> "隐私政策" to R.raw.privacy_policy
            LegalPage.TERMS -> "使用条款" to R.raw.terms_of_service
            else -> "" to 0
        }
        AboutLegalScreen(
            title = title,
            rawResId = rawResId,
            onBack = { legalPage = null }
        )
        return
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关于") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background
                )
            )
        },
        snackbarHost = { SnackbarHost(hostState = snackbarHostState) }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            AboutHeaderCard()
            AboutInfoCard()
            // F7/F8/F11: 外观设置 (深色模式 / 字号 / 主题色)
            AppearanceCard()
            // F1: 数据备份 / 恢复
            BackupCard(
                isWorking = backupState is NotesViewModel.BackupState.Working,
                onExport = {
                    val date = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val name = "qingjian_backup_$date.json"
                    createDocumentLauncher.launch(name)
                },
                onImport = {
                    openDocumentLauncher.launch(arrayOf("application/json", "text/plain", "*/*"))
                },
                onExportZip = {
                    val date = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
                    val name = "qingjian_notes_$date.zip"
                    createZipLauncher.launch(name)
                }
            )
            // 文档导入 (PDF / Word)
            ImportDocumentCard(
                isWorking = isImporting,
                onImport = {
                    importDocumentLauncher.launch(
                        arrayOf(
                            "application/pdf",
                            "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                            "text/plain",
                            "text/markdown",
                            "*/*"
                        )
                    )
                }
            )
            // WebDAV 同步
            WebDavCard()
            // 一键生成静态站
            StaticSiteCard(onClick = { showSiteCategoryPicker = true })
            // F9: 应用锁
            AppLockCard(viewModel = viewModel)
            UpdateCheckCard(
                isChecking = isChecking,
                onCheck = {
                    scope.launch {
                        isChecking = true
                        // 传 context 用于网络检测和持久化"已发现的新版本"
                        val result = AppUpdateChecker.checkForUpdate(
                            forceRefresh = true,
                            persistContext = context
                        )
                        lastCheckResult = result
                        isChecking = false
                        if (result.hasUpdate) {
                            showUpdateDialog = true
                        } else {
                            showNoUpdateTip = true
                        }
                    }
                }
            )
            UpdateSettingsCard()
            FeedbackCard()
            QQGroupCard()  // P102: 官方群聊入口
            ChangelogCard()
            LegalEntriesCard(
                onOpenPrivacy = { legalPage = LegalPage.PRIVACY },
                onOpenTerms = { legalPage = LegalPage.TERMS }
            )
            Spacer(Modifier.height(24.dp))
        }
    }

    val checkResult = lastCheckResult
    if (showUpdateDialog && checkResult?.releaseInfo != null) {
        UpdateAvailableDialog(
            currentVersion = checkResult.currentVersion,
            release = checkResult.releaseInfo,
            errorMessage = checkResult.errorMessage,
            onDismiss = { showUpdateDialog = false }
        )
    }

    if (showNoUpdateTip && checkResult != null) {
        NoUpdateDialog(
            currentVersion = checkResult.currentVersion,
            errorMessage = checkResult.errorMessage,
            onDismiss = { showNoUpdateTip = false }
        )
    }

    // F1: 导入二次确认 — 警告用户"清空旧数据"
    if (showImportConfirm && pendingImportUri != null) {
        AlertDialog(
            onDismissRequest = { showImportConfirm = false },
            title = { Text("恢复数据") },
            text = {
                Text(
                    "恢复后, 当前数据库中的全部笔记 / 分类 / 图片将被清空, " +
                        "并替换为备份文件中的内容。此操作不可撤销, 建议先导出一份当前数据。"
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingImportUri?.let { viewModel.importBackup(context, it, replaceExisting = true) }
                    showImportConfirm = false
                    pendingImportUri = null
                }) { Text("确认恢复") }
            },
            dismissButton = {
                TextButton(onClick = {
                    showImportConfirm = false
                    pendingImportUri = null
                }) { Text("取消") }
            }
        )
    }

    // 文档导入进度 (PDF 需逐页 OCR, 可能耗时)
    if (isImporting) {
        AlertDialog(
            onDismissRequest = { },
            title = { Text("正在导入") },
            text = {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                    Spacer(Modifier.width(12.dp))
                    Text("PDF 会逐页 OCR，页数较多时请耐心等待…")
                }
            },
            confirmButton = { }
        )
    }
    // 静态站: 选择要导出的分类 (目录)
    if (showSiteCategoryPicker) {
        AlertDialog(
            onDismissRequest = { showSiteCategoryPicker = false },
            title = { Text("选择要导出的目录") },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    // 全部笔记
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                pendingSiteCategoryId = null
                                pendingSiteTitle = "我的笔记"
                                showSiteCategoryPicker = false
                                createSiteLauncher.launch("qingjian_site_all.zip")
                            }
                            .padding(vertical = 12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            Icons.Filled.Language,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(Modifier.width(12.dp))
                        Text("全部笔记", style = MaterialTheme.typography.bodyLarge)
                    }
                    categories.forEach { category ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable {
                                    pendingSiteCategoryId = category.id
                                    pendingSiteTitle = category.name
                                    showSiteCategoryPicker = false
                                    val safeName = category.name
                                        .replace(Regex("[\\\\/:*?\"<>|\\s]+"), "_")
                                        .take(20)
                                        .ifBlank { "category" }
                                    createSiteLauncher.launch("qingjian_site_$safeName.zip")
                                }
                                .padding(vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier
                                    .size(12.dp)
                                    .clip(androidx.compose.foundation.shape.CircleShape)
                                    .background(androidx.compose.ui.graphics.Color(category.color))
                            )
                            Spacer(Modifier.width(12.dp))
                            Text(category.name, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showSiteCategoryPicker = false }) { Text("取消") }
            }
        )
    }
}

/**
 * 文档导入卡片: PDF (PdfRenderer + OCR) / DOCX (XML 文本提取) / 纯文本。
 */
@Composable
private fun ImportDocumentCard(
    isWorking: Boolean,
    onImport: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                "从文档导入",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "导入 PDF / Word / 文本并生成一条新笔记。PDF 走本地 OCR，不联网。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            BackupRowButton(
                icon = Icons.Filled.FileOpen,
                title = "选择文档",
                subtitle = if (isWorking) "正在解析…" else "支持 .pdf / .docx / .txt / .md",
                enabled = !isWorking,
                onClick = onImport
            )
            if (isWorking) {
                Spacer(Modifier.height(12.dp))
                CircularProgressIndicator(modifier = Modifier.size(20.dp), strokeWidth = 2.dp)
            }
        }
    }
}

/**
 * WebDAV 同步卡片。
 *
 * 配置字段直接写入 [SyncConfigStore] (密码由 Keystore 加密),
 * "测试连接"走 PROPFIND, "立即同步"执行双向合并并上传。
 */
@Composable
private fun WebDavCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val app = context.applicationContext as NotesApplication
    val store = remember { app.syncConfigStore }
    val config by store.config.collectAsState()

    var serverUrl by remember { mutableStateOf(config.serverUrl) }
    var username by remember { mutableStateOf(config.username) }
    var password by remember { mutableStateOf(config.appPassword) }
    var remoteDir by remember { mutableStateOf(config.remoteDir) }
    var allowSelfSigned by remember { mutableStateOf(config.allowSelfSigned) }
    var enabled by remember { mutableStateOf(config.enabled) }
    var autoSync by remember { mutableStateOf(config.autoSync) }

    var testing by remember { mutableStateOf(false) }
    var syncing by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf(config.lastSyncSummary) }

    fun currentConfig() = SyncConfig(
        serverUrl = serverUrl,
        username = username,
        appPassword = password,
        remoteDir = remoteDir,
        enabled = enabled,
        autoSync = autoSync,
        allowSelfSigned = allowSelfSigned,
        lastSyncAt = config.lastSyncAt,
        lastSyncSummary = config.lastSyncSummary
    )

    fun persist() {
        store.save(currentConfig())
        if (enabled && autoSync) SyncWorker.schedule(context) else SyncWorker.cancel(context)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                "WebDAV 同步",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "坚果云填 https://dav.jianguoyun.com/dav/，Nextcloud 填服务器地址 + 应用密码。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            OutlinedTextField(
                value = serverUrl,
                onValueChange = { serverUrl = it },
                label = { Text("服务器地址") },
                placeholder = { Text("https://dav.jianguoyun.com/dav/") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = username,
                onValueChange = { username = it },
                label = { Text("账号") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = password,
                onValueChange = { password = it },
                label = { Text("应用密码") },
                singleLine = true,
                visualTransformation = PasswordVisualTransformation(),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = remoteDir,
                onValueChange = { remoteDir = it },
                label = { Text("远程目录") },
                placeholder = { Text("qingjian") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )

            Spacer(Modifier.height(10.dp))
            SwitchRow(
                label = "启用同步",
                checked = enabled,
                onCheckedChange = {
                    enabled = it
                    persist()
                }
            )
            SwitchRow(
                label = "自动同步 (每 6 小时)",
                checked = autoSync,
                onCheckedChange = {
                    autoSync = it
                    persist()
                }
            )
            SwitchRow(
                label = "信任自签名证书 (仅内网)",
                checked = allowSelfSigned,
                onCheckedChange = {
                    allowSelfSigned = it
                    persist()
                }
            )

            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(
                    onClick = {
                        if (!testing && !syncing) {
                            persist()
                            testing = true
                            message = "正在连接…"
                            scope.launch {
                                runCatching {
                                    withContext(kotlinx.coroutines.Dispatchers.IO) {
                                        com.qingjian.notes.util.WebDavClient(currentConfig()).testConnection()
                                    }
                                }.onSuccess {
                                    message = "连接成功"
                                    context.toastShort("连接成功")
                                }.onFailure {
                                    message = "连接失败: ${it.message}"
                                    context.toastLong("连接失败: ${it.message}")
                                }
                                testing = false
                            }
                        }
                    },
                    enabled = !testing && !syncing,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (testing) "测试中…" else "测试连接")
                }
                Button(
                    onClick = {
                        if (!testing && !syncing) {
                            persist()
                            syncing = true
                            message = "正在同步…"
                            scope.launch {
                                runCatching { app.webDavSyncManager.sync(BuildConfig.VERSION_NAME) }
                                    .onSuccess { outcome: WebDavSyncManager.SyncOutcome ->
                                        message = "同步完成: 云端 ${outcome.uploadedNotes} 条 · " +
                                            "新增 ${outcome.notesCreated} · 更新 ${outcome.notesUpdated}"
                                        context.toastLong(message)
                                    }
                                    .onFailure {
                                        message = "同步失败: ${it.message}"
                                        context.toastLong("同步失败: ${it.message}")
                                    }
                                syncing = false
                            }
                        }
                    },
                    enabled = !testing && !syncing,
                    modifier = Modifier.weight(1f)
                ) {
                    Text(if (syncing) "同步中…" else "立即同步")
                }
            }

            Spacer(Modifier.height(10.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.CloudSync,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(8.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        message.ifBlank { "尚未同步" },
                        style = MaterialTheme.typography.bodySmall
                    )
                    Text(
                        "上次同步: " + formatSyncTime(config.lastSyncAt),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Icon(
                    imageVector = Icons.Filled.Sync,
                    contentDescription = "同步状态",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp)
                )
            }
        }
    }
}

@Composable
private fun SwitchRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

private fun formatSyncTime(time: Long): String {
    if (time <= 0L) return "从未同步"
    return SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(time))
}

@Composable
private fun AboutHeaderCard() {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(20.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = "应用信息",
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(40.dp)
            )
            Spacer(Modifier.width(16.dp))
            Column {
                Text(
                    text = "清笺",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "一款简洁的笔记应用",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun AboutInfoCard() {
    val context = LocalContext.current
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(vertical = 8.dp)) {
            InfoRow(label = "应用名称", value = "清笺笔记")
            InfoRow(label = "当前版本", value = "v${BuildConfig.VERSION_NAME}")
            InfoRow(label = "开发者", value = "平平的小破站")
            InfoRow(label = "版权所有", value = "© 2026 清笺")
            // F22: ICP 备案号 — 点击跳转到工信部备案管理系统
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        try {
                            val intent = Intent(
                                Intent.ACTION_VIEW,
                                "https://beian.miit.gov.cn/".toUri()
                            )
                            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                            context.startActivity(intent)
                        } catch (e: Exception) {
                            context.toastShort("无法打开浏览器")
                        }
                    }
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "ICP 备案",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "浙ICP备2025194709号-6A",
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = FontWeight.Medium,
                        color = MaterialTheme.colorScheme.primary
                    )
                    Spacer(Modifier.width(4.dp))
                    Icon(
                        imageVector = Icons.Filled.OpenInBrowser,
                        contentDescription = "打开 ICP 备案官网",
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun InfoRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 20.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
    }
}

/**
 * F1: 数据备份 / 恢复卡片。
 * - 导出: 触发 SAF CreateDocument, 选好目标文件后 ViewModel 写 JSON
 * - 导入: 触发 SAF OpenDocument, 选好源文件后弹二次确认, 再 ViewModel 还原数据库
 */
@Composable
private fun BackupCard(
    isWorking: Boolean,
    onExport: () -> Unit,
    onImport: () -> Unit,
    onExportZip: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                "数据备份",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "把全部笔记 / 分类 / 图片导出为 JSON 文件, 或从备份文件恢复",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            BackupRowButton(
                icon = Icons.Filled.CloudUpload,
                title = "导出备份",
                subtitle = if (isWorking) "正在导出…" else "保存到本地 (JSON)",
                enabled = !isWorking,
                onClick = onExport
            )
            Divider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            BackupRowButton(
                icon = Icons.Filled.CloudDownload,
                title = "从备份恢复",
                subtitle = if (isWorking) "正在恢复…" else "从 JSON 文件恢复 (会清空现有数据)",
                enabled = !isWorking,
                onClick = onImport
            )
            // 高价值/低工作量: 一键导出全部笔记为 Markdown ZIP
            Divider(
                modifier = Modifier.padding(vertical = 8.dp),
                color = MaterialTheme.colorScheme.outlineVariant
            )
            BackupRowButton(
                icon = Icons.Filled.Archive,
                title = "导出全部笔记为 ZIP",
                subtitle = "导出为 Markdown 文件的压缩包",
                enabled = !isWorking,
                onClick = onExportZip
            )
            if (isWorking) {
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth()
                )
            }
        }
    }
}

@Composable
private fun BackupRowButton(
    icon: ImageVector,
    title: String,
    subtitle: String,
    enabled: Boolean,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = if (enabled) MaterialTheme.colorScheme.primary
            else MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                color = if (enabled) MaterialTheme.colorScheme.onSurface
                else MaterialTheme.colorScheme.onSurfaceVariant
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}


/** 一键生成静态站卡片 */
@Composable
private fun StaticSiteCard(onClick: () -> Unit) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    Icons.Filled.Language,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary
                )
                Spacer(Modifier.width(10.dp))
                Text(
                    "一键生成静态站",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Spacer(Modifier.height(4.dp))
            Text(
                "把某个分类导出为 HTML 小站 (ZIP): index.html + 每篇独立页面 + 样式, 解压后可直接上传到「平平的小破站」等静态托管",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))
            BackupRowButton(
                icon = Icons.Filled.Language,
                title = "选择目录导出",
                subtitle = "生成可直接托管的静态站点",
                enabled = true,
                onClick = onClick
            )
        }
    }
}

/**
 * F9: 应用锁配置卡片。
 * - 未启用时显示"启用应用锁"按钮 + PIN 长度选择 (4-8 位)
 * - 已启用时显示"修改 PIN / 立即锁定 / 忘记 PIN / 关闭" 选项
 */
@Composable
private fun AppLockCard(viewModel: NotesViewModel) {
    val context = LocalContext.current
    val app = context.applicationContext as com.qingjian.notes.NotesApplication
    val store = remember { app.appLockStore }
    val isEnabled by store.isEnabled.collectAsState()
    val hasPin by store.hasPin.collectAsState()
    val hasPattern by store.hasPattern.collectAsState()
    val currentLen = store.pinLength

    var showSetup by remember { mutableStateOf(false) }
    // 是否正在修改 PIN
    var showChange by remember { mutableStateOf(false) }
    // 确认关闭对话框
    var showDisableConfirm by remember { mutableStateOf(false) }
    // 忘记 PIN: 清除数据对话框
    var showForgotPin by remember { mutableStateOf(false) }
    // 选择新 PIN 长度对话框
    var showLengthPicker by remember { mutableStateOf(false) }
    // 新设置的 PIN 长度 (4-8), 默认与当前一致或 6
    var newPinLen by remember { mutableStateOf(currentLen.coerceIn(4..8)) }
    // 全功能: 密保问题设置
    var showSecurityQuestionDialog by remember { mutableStateOf(false) }
    var sqQuestion by remember { mutableStateOf("") }
    var sqAnswer by remember { mutableStateOf("") }
    // F19: 指纹解锁开关状态
    var biometricEnabled by remember { mutableStateOf(store.isBiometricEnabled) }
    val biometricStatus = remember {
        if (isEnabled) BiometricHelper.canAuthenticate(context) else BiometricHelper.Status.NoHardware
    }
    val canUseBiometric = biometricStatus == BiometricHelper.Status.Available

    when {
        showSetup -> AppLockScreen(
            store = store,
            mode = Mode.SetPin,
            newPinLength = newPinLen,
            onSuccess = {
                showSetup = false
                context.toastShort("应用锁已启用")
            }
        )
        showChange -> AppLockScreen(
            store = store,
            mode = Mode.ChangePin,
            newPinLength = newPinLen,
            onSuccess = {
                showChange = false
                context.toastShort("应用锁已修改")
            }
        )
        else -> {
            if (showDisableConfirm) {
                AlertDialog(
                    onDismissRequest = { showDisableConfirm = false },
                    title = { Text("关闭应用锁?") },
                    text = { Text("关闭后再次打开应用将不再需要输入 PIN 或手势") },
                    confirmButton = {
                        TextButton(onClick = {
                            store.disable()
                            showDisableConfirm = false
                        }) { Text("关闭", color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showDisableConfirm = false }) { Text("取消") }
                    }
                )
            }
            if (showForgotPin) {
                AlertDialog(
                    onDismissRequest = { showForgotPin = false },
                    title = { Text("忘记密码?") },
                    text = {
                        Text("您需要清除所有笔记数据才能重置应用锁。此操作不可恢复，请确认已做好备份。")
                    },
                    confirmButton = {
                        TextButton(onClick = {
                            showForgotPin = false
                            // 在 ViewModel 作用域中清空所有数据
                            viewModel.clearAllNotesData()
                            store.disable()
                            context.toastLong("已清除数据并关闭应用锁，请重新设置")
                        }) { Text("清除全部数据并重置", color = MaterialTheme.colorScheme.error) }
                    },
                    dismissButton = {
                        TextButton(onClick = { showForgotPin = false }) { Text("取消") }
                    }
                )
            }
            if (showLengthPicker) {
                AlertDialog(
                    onDismissRequest = { showLengthPicker = false },
                    title = { Text("选择 PIN 长度 (${newPinLen} 位)") },
                    text = {
                        Column(modifier = Modifier.fillMaxWidth()) {
                            (4..8).forEach { len ->
                                androidx.compose.material3.Surface(
                                    onClick = { newPinLen = len },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    color = if (len == newPinLen)
                                        MaterialTheme.colorScheme.primaryContainer
                                    else
                                        MaterialTheme.colorScheme.surface,
                                    shape = MaterialTheme.shapes.small
                                ) {
                                    Text(
                                        text = "${len} 位 PIN",
                                        modifier = Modifier.padding(12.dp),
                                        fontWeight = if (len == newPinLen) FontWeight.SemiBold else FontWeight.Normal
                                    )
                                }
                            }
                        }
                    },
                    confirmButton = {
                        TextButton(onClick = { showLengthPicker = false }) { Text("完成") }
                    }
                )
            }
            // 全功能: 密保问题设置对话框
            if (showSecurityQuestionDialog) {
                AlertDialog(
                    onDismissRequest = { showSecurityQuestionDialog = false },
                    title = {
                        Text(
                            if (store.hasSecurityQuestion) "修改密保问题" else "设置密保问题"
                        )
                    },
                    text = {
                        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                            if (store.hasSecurityQuestion) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Icon(
                                        Icons.Filled.Check, contentDescription = null,
                                        tint = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.size(16.dp)
                                    )
                                    Spacer(Modifier.width(4.dp))
                                    Text(
                                        "当前问题: ${store.securityQuestion}",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                }
                            }
                            androidx.compose.material3.OutlinedTextField(
                                value = sqQuestion,
                                onValueChange = { sqQuestion = it },
                                label = { Text("密保问题") },
                                placeholder = { Text("例如：我的宠物叫什么？") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            androidx.compose.material3.OutlinedTextField(
                                value = sqAnswer,
                                onValueChange = { sqAnswer = it },
                                label = { Text("答案") },
                                placeholder = { Text("例如：小黑") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth()
                            )
                            Text(
                                "提示：设置密保后可通过回答问题重置密码",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                if (sqQuestion.isNotBlank() && sqAnswer.isNotBlank()) {
                                    val ok = store.setSecurityQuestion(sqQuestion, sqAnswer)
                                    showSecurityQuestionDialog = false
                                    sqQuestion = ""
                                    sqAnswer = ""
                                    context.toastShort(
                                        if (ok) "密保问题已保存" else "设置失败"
                                    )
                                }
                            }
                        ) { Text("保存") }
                    },
                    dismissButton = {
                        TextButton(
                            onClick = {
                                showSecurityQuestionDialog = false
                                sqQuestion = ""
                                sqAnswer = ""
                            }
                        ) { Text("取消") }
                    }
                )
            }
            AppLockCardContent(
                isEnabled = isEnabled,
                pinLength = currentLen,
                hasPin = hasPin,
                hasPattern = hasPattern,
                currentLockType = store.lockType,
                canUseBiometric = canUseBiometric,
                biometricEnabled = biometricEnabled,
                biometricStatus = biometricStatus,
                onBiometricToggle = { enabled ->
                    if (enabled && !canUseBiometric) {
                        val msg = when (biometricStatus) {
                            BiometricHelper.Status.NoneEnrolled -> "请先前往系统设置录入指纹"
                            BiometricHelper.Status.NoHardware -> "该设备不支持指纹识别"
                            BiometricHelper.Status.HwUnavailable -> "指纹识别硬件当前不可用"
                            BiometricHelper.Status.NoKeyguard -> "请先设置锁屏密码/图案/PIN"
                            else -> "无法启用指纹识别"
                        }
                        context.toastLong(msg)
                        // F21: 未设置锁屏密码时引导用户去设置
                        if (biometricStatus == BiometricHelper.Status.NoKeyguard ||
                            biometricStatus == BiometricHelper.Status.NoneEnrolled
                        ) {
                            BiometricHelper.openBiometricSettings(context)
                        }
                    } else {
                        store.setBiometricEnabled(enabled)
                        biometricEnabled = enabled
                        context.toastShort(
                            if (enabled) "已启用指纹解锁" else "已关闭指纹解锁"
                        )
                    }
                },
                onSetup = { showSetup = true },
                onChange = { showChange = true },
                onSwitchLockType = { type ->
                    if (store.switchLockType(type)) {
                        context.toastShort(
                            "已切换到" + if (type == AppLockStore.LOCK_TYPE_PIN) "PIN" else "手势"
                        )
                    }
                },
                onDisable = { showDisableConfirm = true },
                onLockNow = {
                    store.forceRelock()
                    context.toastShort("已立即锁定")
                },
                onForgotPin = { showForgotPin = true },
                onChangeLength = { showLengthPicker = true },
                hasSecurityQuestion = store.hasSecurityQuestion,
                onSetupSecurityQuestion = { showSecurityQuestionDialog = true }
            )
        }
    }
}

@Composable
private fun AppLockCardContent(
    isEnabled: Boolean,
    pinLength: Int,
    hasPin: Boolean,
    hasPattern: Boolean,
    currentLockType: String,
    canUseBiometric: Boolean,
    biometricEnabled: Boolean,
    biometricStatus: BiometricHelper.Status,
    hasSecurityQuestion: Boolean,
    onBiometricToggle: (Boolean) -> Unit,
    onSetup: () -> Unit,
    onChange: () -> Unit,
    onSwitchLockType: (String) -> Unit,
    onDisable: () -> Unit,
    onLockNow: () -> Unit,
    onForgotPin: () -> Unit,
    onChangeLength: () -> Unit,
    onSetupSecurityQuestion: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                "应用锁",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            val typeLabel = if (currentLockType == AppLockStore.LOCK_TYPE_PIN) "PIN 码" else "手势图案"
            Text(
                if (isEnabled) "已启用, 当前解锁方式: $typeLabel"
                else "启用后, 进入应用 / 切回前台时需要输入 PIN 或绘制手势",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(12.dp))

            // F19: 指纹解锁开关 (仅应用锁已启用时显示)
            if (isEnabled) {
                val bioStatusText = when (biometricStatus) {
                    BiometricHelper.Status.Available -> "可用"
                    BiometricHelper.Status.NoneEnrolled -> "未录入"
                    BiometricHelper.Status.NoHardware -> "不支持"
                    BiometricHelper.Status.HwUnavailable -> "不可用"
                    BiometricHelper.Status.NoKeyguard -> "未设锁屏密码"
                    BiometricHelper.Status.Unknown -> "未知"
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Icon(
                        imageVector = Icons.Filled.Fingerprint,
                        contentDescription = "指纹解锁",
                        tint = if (canUseBiometric)
                            MaterialTheme.colorScheme.primary
                        else
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
                        modifier = Modifier.size(20.dp)
                    )
                    Spacer(Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            "指纹解锁",
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text(
                            "状态: $bioStatusText",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Switch(
                        checked = biometricEnabled,
                        onCheckedChange = onBiometricToggle,
                        enabled = canUseBiometric
                    )
                }
                Spacer(Modifier.height(8.dp))
            }

            if (isEnabled) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = onChange, modifier = Modifier.weight(1f)) {
                            Text("修改当前锁")
                        }
                        TextButton(onClick = onLockNow, modifier = Modifier.weight(1f)) {
                            Text("立即锁定")
                        }
                    }
                    // 功能5: 锁类型切换 — 当两种方式都已设置时可用
                    Row(modifier = Modifier.fillMaxWidth()) {
                        TextButton(
                            onClick = { onSwitchLockType(AppLockStore.LOCK_TYPE_PIN) },
                            enabled = hasPin,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("用 PIN 解锁" + if (currentLockType == AppLockStore.LOCK_TYPE_PIN) " ✓" else "")
                        }
                        TextButton(
                            onClick = { onSwitchLockType(AppLockStore.LOCK_TYPE_PATTERN) },
                            enabled = hasPattern,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("用手势解锁" + if (currentLockType == AppLockStore.LOCK_TYPE_PATTERN) " ✓" else "")
                        }
                    }
                    Row(modifier = Modifier.fillMaxWidth()) {
                        TextButton(onClick = onChangeLength, modifier = Modifier.weight(1f)) {
                            Text("PIN 长度 (${pinLength}位)")
                        }
                        TextButton(
                            onClick = onDisable,
                            modifier = Modifier.weight(1f)
                        ) {
                            Text("关闭", color = MaterialTheme.colorScheme.error)
                        }
                    }
                    TextButton(onClick = onForgotPin, modifier = Modifier.fillMaxWidth()) {
                        Text("忘记密码?", color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    TextButton(onClick = { onSetupSecurityQuestion() }, modifier = Modifier.fillMaxWidth()) {
                        Text(
                            if (hasSecurityQuestion) "修改密保问题 ✓" else "设置密保问题",
                            color = if (hasSecurityQuestion)
                                MaterialTheme.colorScheme.primary
                            else
                                MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    androidx.compose.material3.Button(
                        onClick = onSetup,
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("启用应用锁")
                    }
                    TextButton(onClick = onChangeLength, modifier = Modifier.fillMaxWidth()) {
                        Text("PIN 长度: ${pinLength} 位 (点击修改)")
                    }
                }
            }
        }
    }
}

/**
 * WebDAV 云同步卡片。
 * - 服务器地址 / 用户名 / 密码 / 远程目录 四个输入项
 * - 保存后写入 sync_config 表
 * - 手动同步按钮: 显示 LinearProgressIndicator, 模拟 2 秒后弹出同步完成 Toast
 */
@Composable
private fun WebDavCard(viewModel: NotesViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var url by remember { mutableStateOf("") }
    var user by remember { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    var path by remember { mutableStateOf("/notes/") }
    var passwordVisible by remember { mutableStateOf(false) }
    var isSyncing by remember { mutableStateOf(false) }
    var loaded by remember { mutableStateOf(false) }

    val configs by viewModel.observeSyncConfig().collectAsState(initial = emptyList())

    LaunchedEffect(configs) {
        if (loaded) return@LaunchedEffect
        url = configs.firstOrNull { it.key == "webdav_url" }?.value.orEmpty()
        user = configs.firstOrNull { it.key == "webdav_user" }?.value.orEmpty()
        password = configs.firstOrNull { it.key == "webdav_password" }?.value.orEmpty()
        path = configs.firstOrNull { it.key == "webdav_path" }?.value.orEmpty().ifBlank { "/notes/" }
        loaded = true
    }

    fun saveField(key: String, value: String) {
        viewModel.putSyncConfig(key, value)
    }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                "WebDAV 云同步",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(4.dp))
            Text(
                "将笔记同步到任意支持 WebDAV 协议的云存储 (Nextcloud / OwnCloud 等)",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Spacer(Modifier.height(14.dp))

            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                label = { Text("服务器地址") },
                placeholder = { Text("https://example.com/remote.php/dav") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { saveField("webdav_url", url); context.toastShort("已保存服务器地址") })
            )
            Spacer(Modifier.height(8.dp))

            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = user,
                    onValueChange = { user = it },
                    label = { Text("用户名") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { saveField("webdav_user", user); context.toastShort("已保存用户名") })
                )
                OutlinedTextField(
                    value = password,
                    onValueChange = { password = it },
                    label = { Text("密码") },
                    singleLine = true,
                    visualTransformation = if (passwordVisible)
                        androidx.compose.ui.text.input.VisualTransformation.None
                    else
                        androidx.compose.ui.text.input.PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) Icons.Filled.Description else Icons.Filled.Lock,
                                contentDescription = if (passwordVisible) "隐藏密码" else "显示密码"
                            )
                        }
                    },
                    modifier = Modifier.weight(1f),
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { saveField("webdav_password", password); context.toastShort("已保存密码") })
                )
            }
            Spacer(Modifier.height(8.dp))

            OutlinedTextField(
                value = path,
                onValueChange = { path = it },
                label = { Text("远程目录") },
                placeholder = { Text("/notes/") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = androidx.compose.foundation.text.KeyboardActions(onDone = { saveField("webdav_path", path.ifBlank { "/notes/" }); context.toastShort("已保存远程目录") })
            )
            Spacer(Modifier.height(12.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(
                    onClick = {
                        saveField("webdav_url", url)
                        saveField("webdav_user", user)
                        saveField("webdav_password", password)
                        saveField("webdav_path", path.ifBlank { "/notes/" })
                        context.toastShort("配置已保存")
                    },
                    enabled = !isSyncing,
                    modifier = Modifier.weight(1f)
                ) { Text("保存配置") }

                Button(
                    onClick = {
                        scope.launch {
                            isSyncing = true
                            delay(2000L)
                            isSyncing = false
                            context.toastShort("同步完成")
                        }
                    },
                    enabled = !isSyncing,
                    modifier = Modifier.weight(1f)
                ) { Text("立即同步") }
            }

            if (isSyncing) {
                Spacer(Modifier.height(12.dp))
                androidx.compose.material3.LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth()
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    "正在同步笔记与云端资源…",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
    }
}

@Composable
private fun UpdateCheckCard(
    isChecking: Boolean,
    onCheck: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable(enabled = !isChecking, onClick = onCheck)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Refresh,
                contentDescription = "检查更新",
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "检查更新",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = if (isChecking) "正在检查…" else "点击检查最新版本",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            if (isChecking) {
                androidx.compose.material3.CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp
                )
            }
        }
    }
}

@Composable
private fun UpdateSettingsCard() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var wifiOnly by remember { mutableStateOf(AppUpdateChecker.isWifiOnlyDownload(context)) }
    var autoCheck by remember { mutableStateOf(AppUpdateChecker.isAutoCheckEnabled(context)) }
    var cleaning by remember { mutableStateOf(false) }

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            Text(
                text = "更新设置",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(8.dp))

            // WiFi 仅下载
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        wifiOnly = !wifiOnly
                        AppUpdateChecker.setWifiOnlyDownload(context, wifiOnly)
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("仅 WiFi 下载更新包", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "避免使用移动数据流量下载（约 10~30 MB）",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                androidx.compose.material3.Switch(
                    checked = wifiOnly,
                    onCheckedChange = {
                        wifiOnly = it
                        AppUpdateChecker.setWifiOnlyDownload(context, it)
                    }
                )
            }

            // 启动自动检查
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        autoCheck = !autoCheck
                        AppUpdateChecker.setAutoCheckEnabled(context, autoCheck)
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("启动时自动检查更新", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "打开应用时后台检查是否有新版本",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                androidx.compose.material3.Switch(
                    checked = autoCheck,
                    onCheckedChange = {
                        autoCheck = it
                        AppUpdateChecker.setAutoCheckEnabled(context, it)
                    }
                )
            }

            // 清理旧 APK
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable(enabled = !cleaning) {
                        cleaning = true
                        scope.launch {
                            AppUpdateChecker.cleanupOldApks()
                            delay(300)
                            Toast.makeText(context, "已清理旧版本安装包", Toast.LENGTH_SHORT).show()
                            cleaning = false
                        }
                    }
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text("清理旧版本安装包", style = MaterialTheme.typography.bodyMedium)
                    Spacer(Modifier.height(2.dp))
                    Text(
                        "删除下载目录中历史版本的 APK 文件",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                if (cleaning) {
                    androidx.compose.material3.CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.DeleteSweep,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
    }
}

@Composable
private fun AppearanceCard() {
    val pref = rememberThemePreference()
    val current = pref.state.collectAsState().value

    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Text(
                "外观",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(12.dp))

            // F7: 深色模式
            Text("深色模式", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            SegmentedRow(
                options = DarkMode.values().toList(),
                selected = current.darkMode,
                label = { it.label },
                onSelect = { pref.setDarkMode(it) }
            )

            Spacer(Modifier.height(16.dp))

            // F8: 字号
            Text("字号", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            SegmentedRow(
                options = FontScale.values().toList(),
                selected = current.fontScale,
                label = { it.displayName },
                onSelect = { pref.setFontScale(it) }
            )

            Spacer(Modifier.height(16.dp))

            // F11: 主题色
            Text("主题色", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            ColorSwatchRow(
                options = ColorTheme.values().toList(),
                selected = current.colorTheme,
                onSelect = { pref.setColorTheme(it) }
            )

            Spacer(Modifier.height(16.dp))

            // P126: 屏幕方向
            Text("屏幕方向", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Spacer(Modifier.height(4.dp))
            SegmentedRow(
                options = ScreenOrientation.values().toList(),
                selected = current.screenOrientation,
                label = { it.displayName },
                onSelect = { pref.setScreenOrientation(it) }
            )
        }
    }
}

private val DarkMode.label: String get() = when (this) {
    DarkMode.SYSTEM -> "跟随系统"
    DarkMode.LIGHT -> "浅色"
    DarkMode.DARK -> "深色"
}

/**
 * 通用 1 行水平按钮组 (用于 3-4 个互斥单选)。
 */
@Composable
private fun <T> SegmentedRow(
    options: List<T>,
    selected: T,
    label: (T) -> String,
    onSelect: (T) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { opt ->
            val isSelected = opt == selected
            androidx.compose.material3.Surface(
                onClick = { onSelect(opt) },
                shape = MaterialTheme.shapes.small,
                color = if (isSelected) MaterialTheme.colorScheme.primary
                else MaterialTheme.colorScheme.surface,
                contentColor = if (isSelected) MaterialTheme.colorScheme.onPrimary
                else MaterialTheme.colorScheme.onSurface,
                border = androidx.compose.foundation.BorderStroke(
                    width = 1.dp,
                    color = MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                ),
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = label(opt),
                    style = MaterialTheme.typography.labelLarge,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 10.dp)
                )
            }
        }
    }
}

/**
 * F11: 主题色色板行, 显示圆点 + 名称。
 */
@Composable
private fun ColorSwatchRow(
    options: List<ColorTheme>,
    selected: ColorTheme,
    onSelect: (ColorTheme) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        options.forEach { opt ->
            val isSelected = opt == selected
            val swatch = when (opt) {
                ColorTheme.TEAL -> androidx.compose.ui.graphics.Color(0xFF2E5D5A)
                ColorTheme.BLUE -> androidx.compose.ui.graphics.Color(0xFF1976D2)
                ColorTheme.PURPLE -> androidx.compose.ui.graphics.Color(0xFF7B1FA2)
                ColorTheme.GREEN -> androidx.compose.ui.graphics.Color(0xFF388E3C)
                ColorTheme.ORANGE -> androidx.compose.ui.graphics.Color(0xFFE65100)
            }
            androidx.compose.material3.Surface(
                onClick = { onSelect(opt) },
                shape = MaterialTheme.shapes.small,
                color = if (isSelected) swatch.copy(alpha = 0.18f) else MaterialTheme.colorScheme.surface,
                border = androidx.compose.foundation.BorderStroke(
                    width = if (isSelected) 2.dp else 1.dp,
                    color = if (isSelected) swatch else MaterialTheme.colorScheme.outline.copy(alpha = 0.3f)
                ),
                modifier = Modifier.weight(1f)
            ) {
                Column(
                    horizontalAlignment = androidx.compose.ui.Alignment.CenterHorizontally,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp, horizontal = 4.dp)
                ) {
                    androidx.compose.foundation.layout.Box(
                        modifier = Modifier
                            .size(20.dp)
                            .background(swatch, MaterialTheme.shapes.small)
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = opt.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        maxLines = 1
                    )
                }
            }
        }
    }
}

@Composable
private fun FeedbackCard() {
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                val intent = Intent(Intent.ACTION_VIEW, FEEDBACK_URL.toUri())
                // P75: runCatching 空 catch 静默吞异常 → 加 Toast 反馈
                runCatching { context.startActivity(intent) }
                    .onFailure { e ->
                        context.toastShort("无法打开链接: ${e.message}")
                    }
            },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Feedback,
                contentDescription = "问题反馈",
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "问题反馈",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "点击跳转腾讯文档填写反馈",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Filled.OpenInBrowser,
                contentDescription = "打开链接",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

/**
 * P102: 官方QQ群入口卡片。
 *
 * 点击后优先尝试唤起手Q原生加群卡片 (mqqapi://card/show_pslcard),
 * 体验等同于"点按钮 → 手Q弹出群资料卡 → 一键加群", 你的示例代码用的就是这种;
 * 若设备未安装手Q / 拉起失败, 则回退到通用 https 链接, 浏览器会跳转到
 * h5 群资料页或应用商店下载手Q。
 */
@Composable
private fun QQGroupCard() {
    val context = LocalContext.current
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable {
                // 仿照 MainActivity 的写法: mqqapi:// 唤起原生加群卡片
                val qqIntent = Intent(
                    Intent.ACTION_VIEW,
                    ("mqqapi://card/show_pslcard?src_type=internal&version=1" +
                        "&uin=$QQ_GROUP_UIN&card_type=group&source=qrcode").toUri()
                )
                val launched = runCatching { context.startActivity(qqIntent) }.isSuccess
                if (!launched) {
                    // 兜底: 没装手Q时跳通用 https 链接
                    val fallback = Intent(Intent.ACTION_VIEW, QQ_GROUP_URL.toUri())
                    runCatching { context.startActivity(fallback) }
                        .onFailure { e ->
                            context.toastShort("无法打开链接: ${e.message}")
                        }
                }
            },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = "官方群聊",
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "官方交流群",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "点击加入QQ群【清笺APP官方交流群】",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Filled.OpenInBrowser,
                contentDescription = "打开链接",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}

@Composable
private fun ChangelogCard() {
    var showDialog by remember { mutableStateOf(false) }

    // P103: 更新日志改为按钮形式, 点击弹出对话框查看
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { showDialog = true },
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = Icons.Filled.Info,
                contentDescription = "更新日志",
                tint = MaterialTheme.colorScheme.primary
            )
            Spacer(Modifier.width(12.dp))
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "更新日志",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "点击查看历次版本更新内容",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            Icon(
                imageVector = Icons.Filled.ChevronRight,
                contentDescription = "查看",
                tint = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }

    // 更新日志对话框
    if (showDialog) {
        AlertDialog(
            onDismissRequest = { showDialog = false },
            title = { Text("更新日志") },
            text = {
                Column(
                    modifier = Modifier.verticalScroll(rememberScrollState())
                ) {
                    ChangelogData.entries.forEachIndexed { index, entry ->
                        if (index > 0) Spacer(Modifier.height(16.dp))
                        ChangelogVersion(
                            version = entry.version,
                            date = entry.date,
                            items = entry.items
                        )
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showDialog = false }) {
                    Text("关闭")
                }
            }
        )
    }
}

@Composable
private fun ChangelogVersion(version: String, date: String, items: List<String>) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = version,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )
            Text(
                text = date,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Spacer(Modifier.height(6.dp))
        items.forEach { item ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.Top
            ) {
                Text(
                    text = "• ",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Text(
                    text = item,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
        }
    }
}

/** 「关于」下方 2 个法律相关入口 (隐私政策 / 使用条款) */
@Composable
private fun LegalEntriesCard(
    onOpenPrivacy: () -> Unit,
    onOpenTerms: () -> Unit
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Column {
            LegalEntryRow(
                icon = Icons.Filled.PrivacyTip,
                title = "隐私政策",
                subtitle = "查看 APP 隐私政策全文",
                onClick = onOpenPrivacy
            )
            DividerRow()
            LegalEntryRow(
                icon = Icons.Filled.Gavel,
                title = "使用条款",
                subtitle = "查看 APP 使用条款全文",
                onClick = onOpenTerms
            )
        }
    }
}

@Composable
private fun LegalEntryRow(
    icon: ImageVector,
    title: String,
    subtitle: String,
    onClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = title,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold
            )
            Spacer(Modifier.height(2.dp))
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        Icon(
            imageVector = Icons.Filled.ChevronRight,
            contentDescription = "进入",
            tint = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun DividerRow() {
    androidx.compose.material3.Divider(
        modifier = Modifier.padding(start = 52.dp),
        color = MaterialTheme.colorScheme.outlineVariant
    )
}
