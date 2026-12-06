package com.example.notes.ui.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp

/**
 * 一条 Markdown 清单项 `- [ ] 文本` / `- [x] 文本`。
 *
 * [start]/[end] 是该行在整篇正文中的字符区间, 点击勾选时据此替换原文,
 * 这样即使在大型笔记里也能精确定位, 不会误改相同文字的其他行。
 */
data class ChecklistItem(
    val index: Int,
    val checked: Boolean,
    val text: String,
    val start: Int,
    val end: Int
)

private val CHECKLIST_REGEX = Regex("""^\s{0,8}[-*+]\s+\[([ xX])]\s+(.*)""")

/** 解析正文中所有 Markdown 清单行 (按出现顺序) */
fun parseChecklist(content: String): List<ChecklistItem> {
    if (content.isEmpty()) return emptyList()
    val result = mutableListOf<ChecklistItem>()
    var offset = 0
    content.split('\n').forEach { line ->
        val match = CHECKLIST_REGEX.matchEntire(line)
        if (match != null) {
            result.add(
                ChecklistItem(
                    index = result.size,
                    checked = match.groupValues[1].equals("x", ignoreCase = true),
                    text = match.groupValues[2].trim(),
                    start = offset,
                    end = offset + line.length
                )
            )
        }
        offset += line.length + 1
    }
    return result
}

/**
 * 切换第 [itemIndex] 条清单的勾选状态。
 * @return (新正文, 新光标位置); 越界或解析失败时返回 null
 */
fun toggleChecklistAt(content: String, itemIndex: Int): Pair<String, Int>? {
    val item = parseChecklist(content).getOrNull(itemIndex) ?: return null
    val line = content.substring(item.start, item.end)
    val newLine = if (item.checked) {
        line.replaceFirst(Regex("""\[[xX]]"""), "[ ]")
    } else {
        line.replaceFirst(Regex("""\[ ]"""), "[x]")
    }
    if (newLine == line) return null
    val newText = content.substring(0, item.start) + newLine + content.substring(item.end)
    return newText to (item.start + newLine.length)
}

/** 只读的清单渲染块, 点击整行或复选框都能切换 */
@Composable
fun ChecklistBlock(
    items: List<ChecklistItem>,
    onToggle: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        items.forEach { item ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onToggle(item.index) }
                    .padding(horizontal = 2.dp, vertical = 1.dp)
            ) {
                Checkbox(
                    checked = item.checked,
                    onCheckedChange = { onToggle(item.index) }
                )
                Text(
                    text = item.text.ifBlank { "（空）" },
                    style = MaterialTheme.typography.bodyLarge,
                    color = if (item.checked) {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    textDecoration = if (item.checked) TextDecoration.LineThrough else null,
                    modifier = Modifier.padding(end = 8.dp)
                )
            }
        }
    }
}
