package com.example.notes.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.notes.ui.graph.GraphNode
import com.example.notes.ui.graph.NoteGraph
import com.example.notes.ui.viewmodel.NotesViewModel
import kotlinx.coroutines.delay
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * v12: 全库笔记关系图谱。
 *
 * - 节点 = 笔记 (大小按连接数)
 * - 边   = 正文里的 `[[双链]]`
 * - 布局 = 简化 Fruchterman-Reingold 力导向 (斥力 + 边引力 + 向心力)
 * - 点击节点跳转笔记
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GraphScreen(
    viewModel: NotesViewModel,
    onBack: () -> Unit,
    onOpenNote: (Long) -> Unit
) {
    val graph by viewModel.noteGraph.collectAsState()
    val positions = remember { mutableStateMapOf<Long, Offset>() }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var layoutVersion by remember { mutableStateOf(0) }

    LaunchedEffect(graph, canvasSize, layoutVersion) {
        positions.clear()
        if (graph.nodes.isEmpty() || canvasSize.width <= 0 || canvasSize.height <= 0) return@LaunchedEffect
        runForceLayout(graph, canvasSize) { updated ->
            positions.clear()
            positions.putAll(updated)
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("关系图谱") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                actions = {
                    IconButton(
                        onClick = { layoutVersion++ },
                        enabled = graph.nodes.isNotEmpty()
                    ) {
                        Icon(Icons.Filled.Refresh, contentDescription = "重新布局")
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
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant
                )
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "${graph.nodes.size} 条笔记 · ${graph.edges.size} 条双链",
                        style = MaterialTheme.typography.titleSmall,
                        fontWeight = FontWeight.SemiBold
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "节点大小 = 连接数 · 在笔记正文输入 [[标题]] 即可建立链接 · 点击节点跳转",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (graph.nodes.isNotEmpty() && graph.edges.isEmpty()) {
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = "还没有双链。试试在某条笔记里写 [[另一条笔记的标题]]。",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                }
            }

            Box(modifier = Modifier.fillMaxSize()) {
                if (graph.nodes.isEmpty()) {
                    Text(
                        text = "暂无笔记",
                        modifier = Modifier.align(Alignment.Center),
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                } else if (positions.isEmpty()) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center))
                }
                GraphCanvas(
                    graph = graph,
                    positions = positions,
                    onCanvasSize = { canvasSize = it },
                    onOpenNote = onOpenNote
                )
            }
        }
    }
}

@Composable
private fun GraphCanvas(
    graph: NoteGraph,
    positions: Map<Long, Offset>,
    onCanvasSize: (IntSize) -> Unit,
    onOpenNote: (Long) -> Unit
) {
    val density = LocalDensity.current
    val primary = MaterialTheme.colorScheme.primary
    val edgeColor = MaterialTheme.colorScheme.outlineVariant
    val labelColor = MaterialTheme.colorScheme.onSurface.toArgb()
    val tapSlop = with(density) { 22.dp.toPx() }

    Canvas(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { onCanvasSize(it) }
            .pointerInput(graph, tapSlop) {
                detectTapGestures { tap ->
                    val hit = graph.nodes.mapNotNull { node ->
                        positions[node.id]?.let { point ->
                            node to (point - tap).getDistance()
                        }
                    }.minByOrNull { it.second }
                    if (hit != null) {
                        val radius = with(density) { nodeRadiusDp(hit.first).dp.toPx() }
                        if (hit.second <= radius + tapSlop) onOpenNote(hit.first.id)
                    }
                }
            }
    ) {
        val radiusById = graph.nodes.associate { it.id to nodeRadiusDp(it).dp.toPx() }
        val labelTextSize = 10.sp.toPx()
        val labelGap = 13.dp.toPx()

        graph.edges.forEach { edge ->
            val from = positions[edge.from] ?: return@forEach
            val to = positions[edge.to] ?: return@forEach
            drawLine(
                color = edgeColor,
                start = from,
                end = to,
                strokeWidth = 1.2.dp.toPx()
            )
        }

        graph.nodes.forEach { node ->
            val point = positions[node.id] ?: return@forEach
            val radius = radiusById[node.id] ?: return@forEach
            val fill = node.categoryColor?.let { Color(it) } ?: primary
            drawCircle(color = fill.copy(alpha = 0.85f), radius = radius, center = point)
            drawCircle(
                color = Color.White.copy(alpha = 0.9f),
                radius = radius * 0.35f,
                center = point
            )
        }

        drawIntoCanvas { canvas ->
            val paint = android.graphics.Paint().apply {
                isAntiAlias = true
                textAlign = android.graphics.Paint.Align.CENTER
                color = labelColor
                textSize = labelTextSize
            }
            graph.nodes.forEach { node ->
                val point = positions[node.id] ?: return@forEach
                if (graph.nodes.size > 60 && node.degree == 0) return@forEach
                val radius = radiusById[node.id] ?: return@forEach
                val title = truncateTitle(node.title, 10)
                canvas.nativeCanvas.drawText(
                    title,
                    point.x,
                    point.y + radius + labelGap,
                    paint
                )
            }
        }
    }
}

private fun nodeRadiusDp(node: GraphNode): Float =
    9f + min(node.degree, 8) * 1.7f

private fun truncateTitle(title: String, maxChars: Int): String =
    if (title.length <= maxChars) title else title.take(maxChars - 1) + "…"

/**
 * 简化力导向布局。为控制长文库开销:
 * - 节点越多迭代越少;
 * - 每 3 轮向 UI 发布一次, 形成平滑动画。
 */
private suspend fun runForceLayout(
    graph: NoteGraph,
    size: IntSize,
    publish: (Map<Long, Offset>) -> Unit
) {
    val nodes = graph.nodes
    if (nodes.isEmpty()) return
    val width = size.width.toFloat()
    val height = size.height.toFloat()
    val center = Offset(width / 2f, height / 2f)
    val margin = 36f
    val area = max(1f, (width - margin * 2) * (height - margin * 2))
    val k = sqrt(area / nodes.size)

    val positions = HashMap<Long, Offset>(nodes.size * 2)
    nodes.forEachIndexed { index, node ->
        val angle = 2.0 * Math.PI * index / nodes.size
        val radius = min(width, height) * 0.34f
        positions[node.id] = Offset(
            center.x + (kotlin.math.cos(angle) * radius).toFloat(),
            center.y + (kotlin.math.sin(angle) * radius).toFloat()
        )
    }

    val iterations = when {
        nodes.size <= 30 -> 220
        nodes.size <= 80 -> 140
        nodes.size <= 150 -> 80
        else -> 45
    }
    var temperature = min(width, height) / 6f

    repeat(iterations) { iteration ->
        val displacement = HashMap<Long, Offset>(nodes.size * 2)
        nodes.forEach { displacement[it.id] = Offset.Zero }

        for (i in nodes.indices) {
            for (j in i + 1 until nodes.size) {
                val a = nodes[i]
                val b = nodes[j]
                val pa = positions.getValue(a.id)
                val pb = positions.getValue(b.id)
                var dx = pa.x - pb.x
                var dy = pa.y - pb.y
                var distance = sqrt(dx * dx + dy * dy)
                if (distance < 0.01f) {
                    dx = 0.01f
                    dy = 0.01f
                    distance = 0.014f
                }
                val force = k * k / distance
                val ux = dx / distance
                val uy = dy / distance
                displacement[a.id] = displacement.getValue(a.id) + Offset(ux * force, uy * force)
                displacement[b.id] = displacement.getValue(b.id) - Offset(ux * force, uy * force)
            }
        }

        graph.edges.forEach { edge ->
            val pa = positions[edge.from] ?: return@forEach
            val pb = positions[edge.to] ?: return@forEach
            var dx = pa.x - pb.x
            var dy = pa.y - pb.y
            var distance = sqrt(dx * dx + dy * dy)
            if (distance < 0.01f) {
                dx = 0.01f
                dy = 0.01f
                distance = 0.014f
            }
            val force = distance * distance / k
            val ux = dx / distance
            val uy = dy / distance
            displacement[edge.from] = displacement.getValue(edge.from) - Offset(ux * force, uy * force)
            displacement[edge.to] = displacement.getValue(edge.to) + Offset(ux * force, uy * force)
        }

        nodes.forEach { node ->
            val point = positions.getValue(node.id)
            displacement[node.id] = displacement.getValue(node.id) +
                Offset((center.x - point.x) * 0.02f, (center.y - point.y) * 0.02f)
        }

        nodes.forEach { node ->
            val point = positions.getValue(node.id)
            val delta = displacement.getValue(node.id)
            val length = sqrt(delta.x * delta.x + delta.y * delta.y)
            if (length > 0.001f) {
                val limited = min(length, temperature)
                val next = point + Offset(
                    delta.x / length * limited,
                    delta.y / length * limited
                )
                positions[node.id] = Offset(
                    next.x.coerceIn(margin, width - margin),
                    next.y.coerceIn(margin, height - margin)
                )
            }
        }

        temperature = max(1f, temperature * 0.965f)
        if (iteration % 3 == 0) {
            publish(HashMap(positions))
            delay(16L)
        }
    }
    publish(HashMap(positions))
}
