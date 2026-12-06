package com.example.notes.data

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * 记忆闪卡。
 *
 * 由笔记内容生成 (front = 问题 / 提示, back = 答案 / 释义),
 * 使用 SM-2 算法按 [dueAt] 调度复习。
 *
 * 与笔记是弱关联: 笔记被永久删除时 note_id 置 NULL (卡片保留, 仍可复习);
 * 这样不会因为删一条笔记连带丢掉用户积累的记忆曲线。
 */
@Entity(
    tableName = "flashcards",
    foreignKeys = [ForeignKey(
        entity = NoteEntity::class,
        parentColumns = ["id"],
        childColumns = ["note_id"],
        onDelete = ForeignKey.SET_NULL
    )],
    indices = [Index("note_id"), Index("due_at")]
)
data class FlashcardEntity(
    @PrimaryKey(autoGenerate = true)
    val id: Long = 0L,

    @ColumnInfo(name = "note_id")
    val noteId: Long? = null,

    /** 卡片正面: 问题 / 关键词 */
    @ColumnInfo(name = "front")
    val front: String,

    /** 卡片背面: 答案 / 释义 */
    @ColumnInfo(name = "back")
    val back: String,

    /** SM-2 难度因子 (ease factor), 最低 1.3 */
    @ColumnInfo(name = "ease_factor", defaultValue = "2.5")
    val easeFactor: Double = 2.5,

    /** 当前复习间隔 (天) */
    @ColumnInfo(name = "interval_days", defaultValue = "0")
    val intervalDays: Int = 0,

    /** 连续答对次数 */
    @ColumnInfo(name = "repetitions", defaultValue = "0")
    val repetitions: Int = 0,

    /** 下次到期时间 (epoch millis) */
    @ColumnInfo(name = "due_at")
    val dueAt: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "last_reviewed_at")
    val lastReviewedAt: Long? = null,

    @ColumnInfo(name = "created_at")
    val createdAt: Long = System.currentTimeMillis(),

    @ColumnInfo(name = "updated_at")
    val updatedAt: Long = System.currentTimeMillis()
)
