package com.example.notes.util

/** 一张待生成的闪卡草稿 (尚未入库) */
data class FlashcardDraft(
    val front: String,
    val back: String
)

/**
 * 从笔记正文中启发式抽取问答卡。
 *
 * 不引入模型, 只用排版规律:
 * 1) 空行分段 / Markdown 标题分块;
 * 2) 多行块: 首行作问题, 其余作答案;
 * 3) 单行块: 优先按 "：" / ":" / " - " 切成 "概念 → 解释";
 * 4) 都没有时, 用前 24 字作提示, 整句作答案;
 * 5) 过滤过短/纯符号的块, 按 front+back 去重, 最多 [maxCards] 张。
 */
object FlashcardGenerator {

    fun generate(
        title: String,
        content: String,
        maxCards: Int = 20
    ): List<FlashcardDraft> {
        if (content.isBlank()) return emptyList()

        val blocks = splitIntoBlocks(content)
        val result = LinkedHashMap<String, FlashcardDraft>()
        val fallbackTitle = title.trim()

        for (block in blocks) {
            val cleaned = block.map { cleanLine(it) }.filter { it.isNotBlank() }
            if (cleaned.isEmpty()) continue

            var front: String
            var back: String
            if (cleaned.size >= 2) {
                front = cleaned.first()
                back = cleaned.drop(1).joinToString(" ")
            } else {
                val single = cleaned.first()
                val pair = splitSingleLine(single)
                if (pair != null) {
                    front = pair.first
                    back = pair.second
                } else {
                    if (single.length < 12) continue
                    front = if (fallbackTitle.isNotBlank() && result.isEmpty()) {
                        fallbackTitle
                    } else {
                        single.take(24).trimEnd() + "…"
                    }
                    back = single
                }
            }

            front = front.trim().take(80)
            back = back.trim().take(500)
            if (front.length < 2 || back.length < 2) continue
            if (front == back) continue
            val key = "$front\u0000$back"
            if (result.containsKey(key)) continue
            result[key] = FlashcardDraft(front, back)
            if (result.size >= maxCards) break
        }
        return result.values.toList()
    }

    /** 按空行分块; 遇到 Markdown 标题 (「#」开头) 时也开启新块 */
    private fun splitIntoBlocks(content: String): List<List<String>> {
        val blocks = mutableListOf<List<String>>()
        var current = mutableListOf<String>()
        fun flush() {
            if (current.isNotEmpty()) {
                blocks.add(current)
                current = mutableListOf()
            }
        }
        content.lines().forEach { line ->
            val trimmed = line.trim()
            val isHeading = trimmed.startsWith("#")
            if (trimmed.isEmpty()) {
                flush()
            } else if (isHeading && current.isNotEmpty()) {
                flush()
                current.add(line)
            } else {
                current.add(line)
            }
        }
        flush()
        return blocks
    }

    private fun cleanLine(raw: String): String {
        var line = raw.trim()
        line = line.replace(Regex("^#{1,6}\\s*"), "")
        line = line.replace(Regex("^[-*+]\\s+\\[[ xX]\\]\\s*"), "")
        line = line.replace(Regex("^[-*+]\\s+"), "")
        line = line.replace(Regex("^>\\s*"), "")
        line = line.replace(Regex("[*_`]{1,3}"), "")
        return line.trim()
    }

    private fun splitSingleLine(line: String): Pair<String, String>? {
        val separators = listOf("：", ":", " - ", " — ", "—")
        for (sep in separators) {
            val index = line.indexOf(sep)
            if (index in 2 until line.length - 2) {
                val front = line.substring(0, index).trim()
                val back = line.substring(index + sep.length).trim()
                if (front.isNotBlank() && back.isNotBlank()) return front to back
            }
        }
        return null
    }
}
