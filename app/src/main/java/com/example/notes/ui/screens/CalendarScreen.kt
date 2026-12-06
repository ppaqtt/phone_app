package com.example.notes.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.ChevronLeft
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.notes.data.NoteWithCategory
import com.example.notes.ui.viewmodel.NotesViewModel
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/**
 * 笔记日历 + 每日回顾。
 *
 * - 月历按笔记的 [com.example.notes.data.NoteEntity.createdAt] 聚合;
 * - 当天笔记越多, 日期底色越深 (热力);
 * - 点击日期在下方列出当天笔记, 直接进入编辑。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CalendarScreen(
    viewModel: NotesViewModel,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit
) {
    val notes by viewModel.allNotes.collectAsState()

    val today = remember { Calendar.getInstance() }
    var displayYear by remember { mutableStateOf(today.get(Calendar.YEAR)) }
    var displayMonth by remember { mutableStateOf(today.get(Calendar.MONTH)) }
    var selectedDay by remember { mutableStateOf<Int?>(today.get(Calendar.DAY_OF_MONTH)) }

    val notesByDay = remember(notes, displayYear, displayMonth) {
        notes.groupBy { nwc ->
            val c = Calendar.getInstance().apply { timeInMillis = nwc.note.createdAt }
            if (c.get(Calendar.YEAR) == displayYear && c.get(Calendar.MONTH) == displayMonth) {
                c.get(Calendar.DAY_OF_MONTH)
            } else {
                -1
            }
        }.filterKeys { it > 0 }
    }
    val monthTotal = notesByDay.values.sumOf { it.size }
    val selectedNotes = selectedDay?.let { notesByDay[it] }.orEmpty()
        .sortedByDescending { it.note.createdAt }

    fun moveMonth(delta: Int) {
        val c = Calendar.getInstance().apply {
            set(displayYear, displayMonth, 1)
            add(Calendar.MONTH, delta)
        }
        displayYear = c.get(Calendar.YEAR)
        displayMonth = c.get(Calendar.MONTH)
        selectedDay = null
    }

    fun jumpToToday() {
        displayYear = today.get(Calendar.YEAR)
        displayMonth = today.get(Calendar.MONTH)
        selectedDay = today.get(Calendar.DAY_OF_MONTH)
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("日历回顾") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    TextButton(onClick = { jumpToToday() }) { Text("今天") }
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
            // 月份切换
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                IconButton(onClick = { moveMonth(-1) }) {
                    Icon(Icons.Filled.ChevronLeft, contentDescription = "上个月")
                }
                Text(
                    text = "${displayYear}年${displayMonth + 1}月",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold
                )
                IconButton(onClick = { moveMonth(1) }) {
                    Icon(Icons.Filled.ChevronRight, contentDescription = "下个月")
                }
                Spacer(Modifier.weight(1f))
                Text(
                    text = "本月 $monthTotal 条",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            MonthGrid(
                year = displayYear,
                month = displayMonth,
                notesByDay = notesByDay,
                selectedDay = selectedDay,
                today = today,
                onSelectDay = { selectedDay = it }
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 8.dp)
                    .height(0.5.dp)
                    .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.3f))
            )

            Text(
                text = if (selectedDay == null) {
                    "选择一天查看当天笔记"
                } else {
                    "${displayMonth + 1}月${selectedDay}日 · ${selectedNotes.size} 条"
                },
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)
            )

            if (selectedNotes.isEmpty()) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = if (selectedDay == null) "点击上方日期" else "这一天还没有笔记",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f),
                    contentPadding = androidx.compose.foundation.layout.PaddingValues(
                        bottom = 24.dp
                    ),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    items(selectedNotes, key = { it.note.id }) { nwc ->
                        DayNoteRow(nwc = nwc, onClick = { onOpenNote(nwc.note.id) })
                    }
                }
            }
        }
    }
}

@Composable
private fun MonthGrid(
    year: Int,
    month: Int,
    notesByDay: Map<Int, List<NoteWithCategory>>,
    selectedDay: Int?,
    today: Calendar,
    onSelectDay: (Int) -> Unit
) {
    val firstCal = remember(year, month) {
        Calendar.getInstance().apply {
            set(year, month, 1, 0, 0, 0)
            set(Calendar.MILLISECOND, 0)
        }
    }
    val weekStart = remember { Calendar.getInstance().firstDayOfWeek }
    val leading = (firstCal.get(Calendar.DAY_OF_WEEK) - weekStart + 7) % 7
    val daysInMonth = firstCal.getActualMaximum(Calendar.DAY_OF_MONTH)
    val cells = remember(leading, daysInMonth) {
        val raw = ArrayList<Int?>(42)
        repeat(leading) { raw.add(null) }
        for (d in 1..daysInMonth) raw.add(d)
        while (raw.size % 7 != 0) raw.add(null)
        raw
    }
    val labelBase = listOf("日", "一", "二", "三", "四", "五", "六")

    Column(modifier = Modifier.padding(horizontal = 12.dp)) {
        Row(modifier = Modifier.fillMaxWidth()) {
            for (i in 0 until 7) {
                val dow = ((weekStart - 1 + i) % 7) + 1
                Text(
                    text = labelBase[dow - 1],
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center
                )
            }
        }
        Spacer(Modifier.height(4.dp))
        cells.chunked(7).forEach { week ->
            Row(modifier = Modifier.fillMaxWidth()) {
                week.forEach { day ->
                    if (day == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val count = notesByDay[day]?.size ?: 0
                        val isSelected = selectedDay == day
                        val isToday = today.get(Calendar.YEAR) == year &&
                            today.get(Calendar.MONTH) == month &&
                            today.get(Calendar.DAY_OF_MONTH) == day
                        DayCell(
                            day = day,
                            count = count,
                            selected = isSelected,
                            isToday = isToday,
                            onClick = { onSelectDay(day) },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DayCell(
    day: Int,
    count: Int,
    selected: Boolean,
    isToday: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val heat = if (count == 0) {
        androidx.compose.ui.graphics.Color.Transparent
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.10f + (count.coerceAtMost(4) * 0.10f))
    }
    Column(
        modifier = modifier
            .aspectRatio(1f)
            .padding(2.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(heat)
            .then(
                if (selected) {
                    Modifier.border(2.dp, MaterialTheme.colorScheme.primary, RoundedCornerShape(10.dp))
                } else if (isToday) {
                    Modifier.border(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.4f), RoundedCornerShape(10.dp))
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = day.toString(),
            style = MaterialTheme.typography.bodyMedium,
            color = if (selected || isToday) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface
            },
            fontWeight = if (selected || isToday) FontWeight.SemiBold else FontWeight.Normal
        )
        if (count > 0) {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                repeat(count.coerceAtMost(3)) {
                    Box(
                        modifier = Modifier
                            .size(3.dp)
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.primary)
                    )
                }
            }
        }
    }
}

@Composable
private fun DayNoteRow(nwc: NoteWithCategory, onClick: () -> Unit) {
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    Surface(
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = nwc.note.title.ifBlank { "无标题" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                val preview = nwc.note.content.lineSequence().firstOrNull { it.isNotBlank() }.orEmpty()
                if (preview.isNotBlank()) {
                    Text(
                        text = preview,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
            Text(
                text = timeFmt.format(Date(nwc.note.createdAt)),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
    }
}
