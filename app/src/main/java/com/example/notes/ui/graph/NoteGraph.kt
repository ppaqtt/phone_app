package com.example.notes.ui.graph

import com.example.notes.data.NoteWithCategory
import java.util.Locale

/** v12: 全库关系图谱的数据模型 */
data class GraphNode(
    val id: Long,
    val title: String,
    /** 入度 + 出度, 用于决定节点大小 */
    val degree: Int,
    /** 分类色, null = 未分类 (使用主题色) */
    val categoryColor: Int?
)

data class GraphEdge(val from: Long, val to: Long)

data class NoteGraph(
    val nodes: List<GraphNode> = emptyList(),
    val edges: List<GraphEdge> = emptyList()
)

/**
 * 解析笔记正文里的双链语法, 构建全库网络。
 *
 * 支持:
 * - `[[笔记标题]]`
 * - `[[笔记标题|显示别名]]` (取 `|` 前的标题)
 * - `[[id:123]]` (直接按笔记 id 链接)
 *
 * 标题匹配大小写不敏感、忽略首尾空白; 目标不存在时忽略 (不生成悬空边)。
 */
object NoteGraphBuilder {

    private val LINK_REGEX = Regex("\\[\\[([^\\[\\]\\n]{1,160})\\]\\]")

    fun build(notes: List<NoteWithCategory>): NoteGraph {
        if (notes.isEmpty()) return NoteGraph()

        val byTitle = HashMap<String, Long>(notes.size)
        notes.forEach { nwc ->
            val key = normalize(nwc.note.title)
            if (key.isNotEmpty() && !byTitle.containsKey(key)) {
                byTitle[key] = nwc.note.id
            }
        }
        val validIds = notes.mapTo(HashSet<Long>(notes.size)) { it.note.id }

        val edgeKeys = HashSet<Long>()
        val edges = ArrayList<GraphEdge>()
        for (nwc in notes) {
            val sourceId = nwc.note.id
            for (match in LINK_REGEX.findAll(nwc.note.content)) {
                val raw = match.groupValues[1]
                    .substringBefore('|')
                    .substringBefore('#')
                    .trim()
                if (raw.isEmpty()) continue
                val targetId = if (raw.startsWith("id:", ignoreCase = true)) {
                    raw.substring(3).trim().toLongOrNull()
                } else {
                    byTitle[normalize(raw)]
                }
                if (targetId == null || targetId == sourceId || !validIds.contains(targetId)) {
                    continue
                }
                // 同一条有向边只保留一次; 双向链接 (A→B 与 B→A) 允许同时存在
                val key = sourceId * 1_000_003L + targetId
                if (edgeKeys.add(key)) {
                    edges.add(GraphEdge(sourceId, targetId))
                }
            }
        }

        val degree = HashMap<Long, Int>(notes.size)
        edges.forEach { edge ->
            degree[edge.from] = (degree[edge.from] ?: 0) + 1
            degree[edge.to] = (degree[edge.to] ?: 0) + 1
        }

        val nodes = notes.map { nwc ->
            val title = nwc.note.title.ifBlank {
                nwc.note.content.lineSequence().firstOrNull().orEmpty().trim().take(30)
            }.ifBlank { "无标题" }
            GraphNode(
                id = nwc.note.id,
                title = title,
                degree = degree[nwc.note.id] ?: 0,
                categoryColor = nwc.category?.color
            )
        }
        return NoteGraph(nodes = nodes, edges = edges)
    }

    private fun normalize(value: String): String =
        value.trim().lowercase(Locale.ROOT)
}
