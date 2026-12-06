package com.example.notes.util

import com.example.notes.data.FlashcardEntity
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * SM-2 (SuperMemo 2) 复习调度。
 *
 * 评分 quality 0..5, UI 只暴露 4 档:
 * - 忘记 = 1  (q < 3, 重置连续答对次数)
 * - 困难 = 3
 * - 良好 = 4
 * - 简单 = 5
 *
 * 公式:
 *   EF' = EF + (0.1 - (5 - q) * (0.08 + (5 - q) * 0.02)), 最低 1.3
 *   q < 3  : repetitions = 0, interval = 1 天
 *   q >= 3 : repetitions += 1
 *            repetitions == 1 → 1 天
 *            repetitions == 2 → 6 天
 *            否则 → round(interval * EF')
 */
object SpacedRepetition {

    const val QUALITY_AGAIN = 1
    const val QUALITY_HARD = 3
    const val QUALITY_GOOD = 4
    const val QUALITY_EASY = 5

    private const val DAY_MS = 24L * 60 * 60 * 1000
    private const val MIN_EASE_FACTOR = 1.3

    fun review(
        card: FlashcardEntity,
        quality: Int,
        now: Long = System.currentTimeMillis()
    ): FlashcardEntity {
        val q = quality.coerceIn(0, 5)
        val delta = 5 - q
        val newEase = max(
            MIN_EASE_FACTOR,
            card.easeFactor + (0.1 - delta * (0.08 + delta * 0.02))
        )

        val newRepetitions: Int
        val newInterval: Int
        if (q < 3) {
            newRepetitions = 0
            newInterval = 1
        } else {
            newRepetitions = card.repetitions + 1
            newInterval = when (newRepetitions) {
                1 -> 1
                2 -> 6
                else -> (card.intervalDays.coerceAtLeast(1) * newEase).roundToInt()
            }.coerceAtLeast(1)
        }

        return card.copy(
            easeFactor = newEase,
            intervalDays = newInterval,
            repetitions = newRepetitions,
            dueAt = now + newInterval * DAY_MS,
            lastReviewedAt = now,
            updatedAt = now
        )
    }
}
