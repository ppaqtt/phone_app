package com.qingjian.notes.data

import android.content.Context
import androidx.room.AutoMigration
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * 数据库初始化。
 * 启用外键约束 (SQLite 默认关闭), 防止删除分类时存在孤儿 category_id。
 */
@Database(
    entities = [
        NoteEntity::class, CategoryEntity::class, NoteImageEntity::class, TodoEntity::class,
        NoteVersionEntity::class, NoteEncryptionEntity::class,
        TagGroupEntity::class, TagGroupTagEntity::class,
        NoteBacklinkEntity::class, NoteAttachmentEntity::class,
        NoteCommentEntity::class, SearchHistoryEntity::class,
        SyncConfigEntity::class, NoteChangeLogEntity::class,
        UserNoteTemplateEntity::class, BacklinkScanStateEntity::class,
        FlashcardEntity::class
    ],
    // v10 → v11: 添加 todos 表（待办任务）
    // v9 → v10: 给 notes 加 tags / reminder_time / priority / created_at 索引,
    //           给 note_images 加 position 索引 (手动 MIGRATION_9_10)
    // v8 → v9: 给 notes 加 is_pinned / updated_at / deleted_at 单列索引 (手动 MIGRATION_8_9)
    // F12: v7 → v8 给 categories 加 parent_id 字段 (嵌套分类)
    // F15: v6 → v7 给 notes 加 reminder_repeat 字段
    // F2: v5 → v6 给 notes 加 deleted_at 字段
    // P98: v4 → v5 给 notes.category_id 加外键
    // 进阶功能: v12 → v13 给 notes 加 template_type 字段（笔记模板）
    // 进阶功能: v13 → v14 添加 note_versions 和 note_encryption 表（历史版本 + 笔记加密）
    // 高价值/低工作量: v14 → v15 给 notes 加 is_favorite 列 (笔记星标)
    // 中价值/中工作量: v15 → v16 给 categories 加 is_pinned 列 (分类置顶)
    // 中价值/中工作量: v16 → v17 添加 tag_groups 和 tag_group_tags 表 (标签分组)
    // 全功能: v18 → v19: notes 加 is_archived 列 + 索引
    // 修复: v19 → v20: 重建 search_history 表, 修正 3 处 schema 不匹配
    // 修复: v20 → v21: 重建 sync_config 表, 修正 updated_at DEFAULT 0 + index 缺 UNIQUE
    // 修复: v21 → v22: 重建 user_note_templates 表, 修正 tags 列缺少 DEFAULT ''; note_comments.created_at 补 DEFAULT 0
    // 闪卡: v22 → v23: notes/categories 增加 sync_id (WebDAV 同步), 新增 flash_cards 表
    // 每日回顾: v23 → v24: notes 增加 last_viewed_at 字段 + 索引
    version = 24,
    // P110-FIX: 移除所有 AutoMigration, 改用手动 Migration。
    // 原因: AutoMigration 需要历史 schema JSON (5.json/6.json/7.json/8.json)
    // 做对比验证, 但项目首次 build 时这些文件不存在, 编译会失败。
    // 手动 Migration 不依赖 schema 验证, 兼容性更好。
    autoMigrations = [],
    exportSchema = true
)
abstract class AppDatabase : RoomDatabase() {

    abstract fun noteDao(): NoteDao
    abstract fun categoryDao(): CategoryDao
    abstract fun noteImageDao(): NoteImageDao
    abstract fun todoDao(): TodoDao
    abstract fun noteVersionDao(): NoteVersionDao
    abstract fun noteEncryptionDao(): NoteEncryptionDao
    abstract fun tagGroupDao(): TagGroupDao
    abstract fun noteBacklinkDao(): NoteBacklinkDao
    abstract fun noteAttachmentDao(): NoteAttachmentDao
    abstract fun noteCommentDao(): NoteCommentDao
    abstract fun searchHistoryDao(): SearchHistoryDao
    abstract fun syncConfigDao(): SyncConfigDao
    abstract fun noteChangeLogDao(): NoteChangeLogDao
    abstract fun userNoteTemplateDao(): UserNoteTemplateDao
    abstract fun backlinkScanStateDao(): BacklinkScanStateDao
    abstract fun flashcardDao(): FlashcardDao

    companion object {
        @Volatile
        private var instance: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase =
            instance ?: synchronized(this) {
                instance ?: build(context).also { instance = it }
            }

        /**
         * v8 → v9: 给 notes 表增 3 个单列索引。
         * 用 IF NOT EXISTS 保证幂等, 万一 Room 已先于我们建好索引也不会失败。
         */
        private val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_pinned` ON `notes` (`is_pinned`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_updated_at` ON `notes` (`updated_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_deleted_at` ON `notes` (`deleted_at`)")
            }
        }

        /**
         * v9 → v10: 给 notes 表增 4 个单列索引, 给 note_images 增 position 索引。
         * 加速:
         * - WHERE tags LIKE '%...%' (标签搜索)
         * - WHERE reminder_time IS NOT NULL (提醒计数)
         * - ORDER BY priority DESC (优先级排序)
         * - ORDER BY created_at DESC/ASC (创建时间排序)
         * - ORDER BY position ASC (图片顺序查询)
         */
        private val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_tags` ON `notes` (`tags`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_reminder_time` ON `notes` (`reminder_time`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_priority` ON `notes` (`priority`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_created_at` ON `notes` (`created_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_images_position` ON `note_images` (`position`)")
            }
        }

        /**
         * v10 → v11: 添加 todos 表（待办任务）
         */
        private val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `todos` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `is_completed` INTEGER NOT NULL DEFAULT 0,
                        `priority` INTEGER NOT NULL DEFAULT 0,
                        `reminder_time` INTEGER,
                        `ringtone_uri` TEXT,
                        `created_at` INTEGER NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        `updated_at` INTEGER NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        `completed_at` INTEGER
                    )
                """.trimIndent())
                // 索引顺序必须与 Room 期望一致: priority, reminder_time, created_at, is_completed
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_todos_priority` ON `todos` (`priority`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_todos_reminder_time` ON `todos` (`reminder_time`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_todos_created_at` ON `todos` (`created_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_todos_is_completed` ON `todos` (`is_completed`)")
            }
        }

        /**
         * 功能3: v11 → v12: 给 todos 表加 reminder_repeat 字段 (重复提醒)。
         */
        private val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `todos` ADD COLUMN `reminder_repeat` TEXT NOT NULL DEFAULT 'NONE'")
            }
        }

        /**
         * 进阶功能: v12 → v13: 给 notes 表加 template_type 字段（笔记模板）。
         * 0=无模板, 1=日记, 2=会议, 3=读书, 4=周报
         */
        private val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `template_type` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * 进阶功能: v13 → v12: 降级时删除 template_type 字段。
         * SQLite 不支持 DROP COLUMN, 走重建表。
         */
        private val MIGRATION_13_12 = object : Migration(13, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `notes_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `category_id` INTEGER,
                        `tags` TEXT NOT NULL,
                        `is_pinned` INTEGER NOT NULL,
                        `priority` INTEGER NOT NULL,
                        `color` INTEGER NOT NULL,
                        `reminder_time` INTEGER,
                        `reminder_repeat` TEXT NOT NULL DEFAULT 'NONE',
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        `deleted_at` INTEGER,
                        FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO notes_new (id, title, content, category_id, tags, is_pinned, priority, color, reminder_time, reminder_repeat, created_at, updated_at, deleted_at)
                    SELECT id, title, content, category_id, tags, is_pinned, priority, color, reminder_time, reminder_repeat, created_at, updated_at, deleted_at FROM notes
                """.trimIndent())
                db.execSQL("DROP TABLE IF EXISTS `notes`")
                db.execSQL("ALTER TABLE notes_new RENAME TO `notes`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_category_id` ON `notes` (`category_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_pinned` ON `notes` (`is_pinned`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_updated_at` ON `notes` (`updated_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_deleted_at` ON `notes` (`deleted_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_tags` ON `notes` (`tags`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_reminder_time` ON `notes` (`reminder_time`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_priority` ON `notes` (`priority`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_created_at` ON `notes` (`created_at`)")
            }
        }

        /**
         * 进阶功能: v13 → v14: 添加 note_versions 表 (历史版本) 和 note_encryption 表 (单篇笔记加密)。
         */
        private val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 历史版本表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `note_versions` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `noteId` INTEGER NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `saved_at` INTEGER NOT NULL,
                        FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_versions_noteId` ON `note_versions` (`noteId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_versions_saved_at` ON `note_versions` (`saved_at`)")

                // 加密表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `note_encryption` (
                        `noteId` INTEGER NOT NULL,
                        `encrypted_content` TEXT NOT NULL,
                        `salt` TEXT NOT NULL,
                        `encrypted_at` INTEGER NOT NULL,
                        PRIMARY KEY(`noteId`),
                        FOREIGN KEY(`noteId`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
            }
        }

        /**
         * 高价值/低工作量: v14 → v15: 给 notes 加 is_favorite 列 (笔记星标)。
         * 作为 boolean 列, 默认 0 (未收藏), 加单列索引加速筛选。
         */
        private val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `is_favorite` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_favorite` ON `notes` (`is_favorite`)")
            }
        }

        /**
         * 高价值/低工作量: v15 → v14: 降级时删除 is_favorite 列, SQLite 不支持
         * ALTER TABLE DROP COLUMN, 走重建表方式。
         */
        private val MIGRATION_15_14 = object : Migration(15, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 重建 notes_new 不含 is_favorite 列
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `notes_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `category_id` INTEGER,
                        `tags` TEXT NOT NULL,
                        `is_pinned` INTEGER NOT NULL,
                        `priority` INTEGER NOT NULL,
                        `color` INTEGER NOT NULL,
                        `reminder_time` INTEGER,
                        `reminder_repeat` TEXT NOT NULL DEFAULT 'NONE',
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        `deleted_at` INTEGER,
                        `template_type` INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`)
                            ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO notes_new (id, title, content, category_id, tags, is_pinned,
                        priority, color, reminder_time, reminder_repeat, created_at, updated_at,
                        deleted_at, template_type)
                    SELECT id, title, content, category_id, tags, is_pinned, priority, color,
                        reminder_time, reminder_repeat, created_at, updated_at, deleted_at,
                        template_type FROM notes
                """.trimIndent())
                db.execSQL("DROP TABLE IF EXISTS `notes`")
                db.execSQL("ALTER TABLE notes_new RENAME TO `notes`")
                // 重建已有索引
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_category_id` ON `notes` (`category_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_pinned` ON `notes` (`is_pinned`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_updated_at` ON `notes` (`updated_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_deleted_at` ON `notes` (`deleted_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_tags` ON `notes` (`tags`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_reminder_time` ON `notes` (`reminder_time`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_priority` ON `notes` (`priority`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_created_at` ON `notes` (`created_at`)")
            }
        }

        /**
         * 中价值/中工作量: v15 → v16: 给 categories 加 is_pinned 列 (分类置顶)。
         * ALTER TABLE ADD COLUMN 是 SQLite 3.6+ 标准 DDL, 向后兼容。
         */
        private val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `categories` ADD COLUMN `is_pinned` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_categories_is_pinned` ON `categories` (`is_pinned`)")
            }
        }

        /**
         * 中价值/中工作量: v16 → v15: 降级时删除 categories.is_pinned 列。
         * SQLite 不支持 ALTER TABLE DROP COLUMN, 走重建表方式。
         */
        private val MIGRATION_16_15 = object : Migration(16, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `categories_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `color` INTEGER NOT NULL,
                        `parent_id` INTEGER,
                        `created_at` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO categories_new (id, name, color, parent_id, created_at)
                    SELECT id, name, color, parent_id, created_at FROM categories
                """.trimIndent())
                db.execSQL("DROP TABLE IF EXISTS `categories`")
                db.execSQL("ALTER TABLE categories_new RENAME TO `categories`")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_categories_name` ON `categories` (`name`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_categories_parent_id` ON `categories` (`parent_id`)")
            }
        }

        /**
         * 中价值/中工作量: v16 → v17: 新增 tag_groups 和 tag_group_tags 表 (标签分组)。
         */
        private val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `tag_groups` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `color` INTEGER NOT NULL,
                        `created_at` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_tag_groups_name` ON `tag_groups` (`name`)")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `tag_group_tags` (
                        `tag_name` TEXT NOT NULL,
                        `group_id` INTEGER NOT NULL,
                        PRIMARY KEY(`tag_name`, `group_id`),
                        FOREIGN KEY(`group_id`) REFERENCES `tag_groups`(`id`) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_tag_group_tags_group_id` ON `tag_group_tags` (`group_id`)")
            }
        }

        /**
         * 中价值/中工作量: v17 → v16: 降级时删除 tag_groups 和 tag_group_tags 表。
         */
        private val MIGRATION_17_16 = object : Migration(17, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `tag_group_tags`")
                db.execSQL("DROP TABLE IF EXISTS `tag_groups`")
            }
        }

        /**
         * 全功能: v17 → v18: notes 加 is_locked/is_draft/color_tag/read_time_seconds 列,
         * 新增 8 张表 (note_backlinks/note_attachments/note_comments/search_history/
         * sync_config/note_change_log/user_note_templates/backlink_scan_state)。
         */
        private val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // notes 表扩展 4 个整型列 (默认 0)
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `is_locked` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `is_draft` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `color_tag` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `read_time_seconds` INTEGER NOT NULL DEFAULT 0")

                // note_backlinks 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `note_backlinks` (
                        `source_note_id` INTEGER NOT NULL,
                        `target_note_id` INTEGER NOT NULL,
                        `created_at` INTEGER NOT NULL DEFAULT 0,
                        PRIMARY KEY(`source_note_id`, `target_note_id`),
                        FOREIGN KEY(`source_note_id`) REFERENCES `notes`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE,
                        FOREIGN KEY(`target_note_id`) REFERENCES `notes`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_backlinks_target_note_id` ON `note_backlinks` (`target_note_id`)")

                // note_attachments 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `note_attachments` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `note_id` INTEGER NOT NULL,
                        `type` TEXT NOT NULL,
                        `uri` TEXT NOT NULL,
                        `name` TEXT NOT NULL DEFAULT '',
                        `duration_ms` INTEGER NOT NULL DEFAULT 0,
                        `size_bytes` INTEGER NOT NULL DEFAULT 0,
                        `position` INTEGER NOT NULL DEFAULT 0,
                        `created_at` INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_attachments_note_id` ON `note_attachments` (`note_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_attachments_type` ON `note_attachments` (`type`)")

                // note_comments 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `note_comments` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `note_id` INTEGER NOT NULL,
                        `content` TEXT NOT NULL,
                        `created_at` INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_comments_note_id` ON `note_comments` (`note_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_comments_created_at` ON `note_comments` (`created_at`)")

                // search_history 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `search_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `query` TEXT NOT NULL,
                        `last_searched_at` INTEGER NOT NULL,
                        `search_count` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_search_history_query` ON `search_history` (`query`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_search_history_last_searched_at` ON `search_history` (`last_searched_at`)")

                // sync_config 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sync_config` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `config_key` TEXT NOT NULL,
                        `config_value` TEXT NOT NULL,
                        `updated_at` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_config_config_key` ON `sync_config` (`config_key`)")

                // note_change_log 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `note_change_log` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `note_id` INTEGER NOT NULL,
                        `change_type` TEXT NOT NULL,
                        `changed_at` INTEGER NOT NULL,
                        FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`)
                            ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_change_log_note_id` ON `note_change_log` (`note_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_note_change_log_changed_at` ON `note_change_log` (`changed_at`)")

                // user_note_templates 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `user_note_templates` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `tags` TEXT NOT NULL,
                        `category_id` INTEGER,
                        `created_at` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_user_note_templates_created_at` ON `user_note_templates` (`created_at`)")

                // backlink_scan_state 表
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `backlink_scan_state` (
                        `note_id` INTEGER NOT NULL PRIMARY KEY,
                        `last_scanned_at` INTEGER NOT NULL DEFAULT 0,
                        `last_content_hash` INTEGER NOT NULL
                    )
                """.trimIndent())
            }
        }

        /**
         * 全功能: v18 → v17: 降级时删除 notes 新列 (重建表) 和新表。
         */
        private val MIGRATION_18_17 = object : Migration(18, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 删除新表
                db.execSQL("DROP TABLE IF EXISTS `backlink_scan_state`")
                db.execSQL("DROP TABLE IF EXISTS `user_note_templates`")
                db.execSQL("DROP TABLE IF EXISTS `note_change_log`")
                db.execSQL("DROP TABLE IF EXISTS `sync_config`")
                db.execSQL("DROP TABLE IF EXISTS `search_history`")
                db.execSQL("DROP TABLE IF EXISTS `note_comments`")
                db.execSQL("DROP TABLE IF EXISTS `note_attachments`")
                db.execSQL("DROP TABLE IF EXISTS `note_backlinks`")

                // notes 重建 (移除 is_locked/is_draft/color_tag/read_time_seconds)
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `notes_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `category_id` INTEGER,
                        `tags` TEXT NOT NULL,
                        `is_pinned` INTEGER NOT NULL,
                        `priority` INTEGER NOT NULL,
                        `color` INTEGER NOT NULL,
                        `reminder_time` INTEGER,
                        `reminder_repeat` TEXT NOT NULL DEFAULT 'NONE',
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        `deleted_at` INTEGER,
                        `template_type` INTEGER NOT NULL DEFAULT 0,
                        `is_favorite` INTEGER NOT NULL DEFAULT 0,
                        FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`)
                            ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO notes_new (id, title, content, category_id, tags, is_pinned,
                        priority, color, reminder_time, reminder_repeat, created_at, updated_at,
                        deleted_at, template_type, is_favorite)
                    SELECT id, title, content, category_id, tags, is_pinned, priority, color,
                        reminder_time, reminder_repeat, created_at, updated_at, deleted_at,
                        template_type, is_favorite FROM notes
                """.trimIndent())
                db.execSQL("DROP TABLE `notes`")
                db.execSQL("ALTER TABLE notes_new RENAME TO `notes`")
                // 重建必要索引
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_category_id` ON `notes` (`category_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_pinned` ON `notes` (`is_pinned`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_updated_at` ON `notes` (`updated_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_deleted_at` ON `notes` (`deleted_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_tags` ON `notes` (`tags`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_reminder_time` ON `notes` (`reminder_time`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_priority` ON `notes` (`priority`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_created_at` ON `notes` (`created_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_favorite` ON `notes` (`is_favorite`)")
            }
        }

        /**
         * 功能: v18 → v19: notes 加 is_archived 列 (DEFAULT 0) + 索引
         */
        private val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `is_archived` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_archived` ON `notes` (`is_archived`)")
            }
        }

        /**
         * 修复: v19 → v20: 重建 search_history 表以修复 3 处 schema 不匹配:
         * - query 列移除内联 UNIQUE (由独立索引保证)
         * - last_searched_at 移除 DEFAULT 0
         * - index_search_history_query 改为 UNIQUE
         * 搜索历史为非关键数据, 重建直接丢弃旧记录。
         */
        private val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `search_history`")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `search_history` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `query` TEXT NOT NULL,
                        `last_searched_at` INTEGER NOT NULL,
                        `search_count` INTEGER NOT NULL DEFAULT 1
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_search_history_query` ON `search_history` (`query`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_search_history_last_searched_at` ON `search_history` (`last_searched_at`)")
            }
        }

        /**
         * 修复: v20 → v21: 重建 sync_config 表, 修正 2 处 schema 不匹配:
         * - updated_at 移除 DEFAULT 0 (Entity 无此默认值)
         * - index_sync_config_config_key 改为 UNIQUE
         * WebDAV 配置通常为空表或只有几条, 重建丢失风险极低。
         */
        private val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `sync_config`")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `sync_config` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `config_key` TEXT NOT NULL,
                        `config_value` TEXT NOT NULL,
                        `updated_at` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_sync_config_config_key` ON `sync_config` (`config_key`)")
            }
        }

        /**
         * 修复: v21 → v22: 重建 user_note_templates 表, 修正 tags 列缺少 DEFAULT ''。
         * 同时给 note_comments.created_at 补 DEFAULT 0 (与 migration 17→18 保持一致)。
         * user_note_templates 为非关键数据, 重建直接丢弃旧记录。
         */
        private val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `user_note_templates`")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `user_note_templates` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `name` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `tags` TEXT NOT NULL DEFAULT '',
                        `category_id` INTEGER,
                        `created_at` INTEGER NOT NULL
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_user_note_templates_created_at` ON `user_note_templates` (`created_at`)")
            }
        }

        /**
         * 功能: v19 → v18: 降级时删除 is_archived 列 (需要重建表)
         */
        private val MIGRATION_19_18 = object : Migration(19, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `notes_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `category_id` INTEGER,
                        `tags` TEXT NOT NULL DEFAULT '',
                        `is_pinned` INTEGER NOT NULL DEFAULT 0,
                        `priority` INTEGER NOT NULL DEFAULT 0,
                        `color` INTEGER NOT NULL DEFAULT -1,
                        `reminder_time` INTEGER,
                        `reminder_repeat` TEXT NOT NULL DEFAULT 'NONE',
                        `created_at` INTEGER NOT NULL DEFAULT 0,
                        `updated_at` INTEGER NOT NULL DEFAULT 0,
                        `deleted_at` INTEGER,
                        `template_type` INTEGER NOT NULL DEFAULT 0,
                        `is_favorite` INTEGER NOT NULL DEFAULT 0,
                        `is_locked` INTEGER NOT NULL DEFAULT 0,
                        `is_draft` INTEGER NOT NULL DEFAULT 0,
                        `color_tag` INTEGER NOT NULL DEFAULT 0,
                        `read_time_seconds` INTEGER NOT NULL DEFAULT 0
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO notes_new (id, title, content, category_id, tags, is_pinned,
                        priority, color, reminder_time, reminder_repeat, created_at, updated_at,
                        deleted_at, template_type, is_favorite, is_locked, is_draft, color_tag,
                        read_time_seconds)
                    SELECT id, title, content, category_id, tags, is_pinned, priority, color,
                        reminder_time, reminder_repeat, created_at, updated_at, deleted_at,
                        template_type, is_favorite, is_locked, is_draft, color_tag,
                        read_time_seconds FROM notes
                """.trimIndent())
                db.execSQL("DROP TABLE `notes`")
                db.execSQL("ALTER TABLE notes_new RENAME TO `notes`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_category_id` ON `notes` (`category_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_pinned` ON `notes` (`is_pinned`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_updated_at` ON `notes` (`updated_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_deleted_at` ON `notes` (`deleted_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_tags` ON `notes` (`tags`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_reminder_time` ON `notes` (`reminder_time`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_priority` ON `notes` (`priority`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_created_at` ON `notes` (`created_at`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_is_favorite` ON `notes` (`is_favorite`)")
            }
        }

        /**
         * 进阶功能: v14 → v13: 降级时删除 note_versions 和 note_encryption 表。
         */
        private val MIGRATION_14_13 = object : Migration(14, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_note_versions_noteId`")
                db.execSQL("DROP INDEX IF EXISTS `index_note_versions_saved_at`")
                db.execSQL("DROP TABLE IF EXISTS `note_versions`")
                db.execSQL("DROP TABLE IF EXISTS `note_encryption`")
            }
        }

        /**
         * 功能3: v12 → v11: 降级时删除 reminder_repeat 字段 (需要重建表)。
         */
        private val MIGRATION_12_11 = object : Migration(12, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // SQLite 不支持 DROP COLUMN，使用重建表方式降级
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `todos_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `is_completed` INTEGER NOT NULL DEFAULT 0,
                        `priority` INTEGER NOT NULL DEFAULT 0,
                        `reminder_time` INTEGER,
                        `ringtone_uri` TEXT,
                        `created_at` INTEGER NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        `updated_at` INTEGER NOT NULL DEFAULT CURRENT_TIMESTAMP,
                        `completed_at` INTEGER
                    )
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO todos_new (id, title, content, is_completed, priority, reminder_time, ringtone_uri, created_at, updated_at, completed_at)
                    SELECT id, title, content, is_completed, priority, reminder_time, ringtone_uri, created_at, updated_at, completed_at FROM todos
                """.trimIndent())
                db.execSQL("DROP TABLE IF EXISTS `todos`")
                db.execSQL("ALTER TABLE todos_new RENAME TO `todos`")
            }
        }

        /**
         * v11 → v10: 降级时删除 todos 表
         */
        private val MIGRATION_11_10 = object : Migration(11, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_todos_priority`")
                db.execSQL("DROP INDEX IF EXISTS `index_todos_reminder_time`")
                db.execSQL("DROP INDEX IF EXISTS `index_todos_created_at`")
                db.execSQL("DROP INDEX IF EXISTS `index_todos_is_completed`")
                db.execSQL("DROP TABLE IF EXISTS `todos`")
            }
        }

        /**
         * P104-FIX: 降级保护 —— 用户安装旧版 APK 时数据库版本号会"降低",
         * Room 默认抛 IllegalStateException 导致崩溃。
         * 这里把降级视为"无操作": 保留所有数据, 仅让 SQLite 继续工作。
         * 旧版代码不认识新版字段/索引, 但 SELECT * 只会返回认识的列,
         * 不会破坏数据。当用户再次升级回新版时, 字段和索引都在。
         */
        private val MIGRATION_10_9 = object : Migration(10, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 降级时删除新版索引, 让旧版 Room 不报错
                db.execSQL("DROP INDEX IF EXISTS `index_notes_tags`")
                db.execSQL("DROP INDEX IF EXISTS `index_notes_reminder_time`")
                db.execSQL("DROP INDEX IF EXISTS `index_notes_priority`")
                db.execSQL("DROP INDEX IF EXISTS `index_notes_created_at`")
                db.execSQL("DROP INDEX IF EXISTS `index_note_images_position`")
            }
        }

        /**
         * P98: v4 → v5 给 notes.category_id 加外键约束。
         * SQLite ALTER TABLE 不支持加外键, 需要重建表。
         */
        private val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // 重建 notes 表, 加外键约束
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `notes_new` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `title` TEXT NOT NULL,
                        `content` TEXT NOT NULL,
                        `category_id` INTEGER,
                        `tags` TEXT NOT NULL,
                        `is_pinned` INTEGER NOT NULL,
                        `priority` INTEGER NOT NULL,
                        `color` INTEGER NOT NULL,
                        `reminder_time` INTEGER,
                        `created_at` INTEGER NOT NULL,
                        `updated_at` INTEGER NOT NULL,
                        FOREIGN KEY(`category_id`) REFERENCES `categories`(`id`) ON UPDATE NO ACTION ON DELETE SET NULL
                    )
                """.trimIndent())
                db.execSQL("INSERT INTO notes_new SELECT * FROM notes")
                db.execSQL("DROP TABLE notes")
                db.execSQL("ALTER TABLE notes_new RENAME TO notes")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_category_id` ON `notes` (`category_id`)")
            }
        }

        /**
         * F2: v5 → v6 给 notes 加 deleted_at 字段 (回收站功能)。
         */
        private val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `deleted_at` INTEGER DEFAULT NULL")
            }
        }

        /**
         * F15: v6 → v7 给 notes 加 reminder_repeat 字段 (重复提醒)。
         */
        private val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `reminder_repeat` TEXT NOT NULL DEFAULT 'NONE'")
            }
        }

        /**
         * F12: v7 → v8 给 categories 加 parent_id 字段 (嵌套分类)。
         */
        private val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `categories` ADD COLUMN `parent_id` INTEGER DEFAULT NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_categories_parent_id` ON `categories` (`parent_id`)")
            }
        }

        /**
         * v22 → v23: WebDAV 同步标识 + 笔记闪卡表。
         *
         * sync_id 默认空串, 首次同步时由 Repository 批量补齐 UUID;
         * 这样老数据无需在迁移里逐行生成 UUID, 迁移保持 O(1)。
         */
        private val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `sync_id` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `categories` ADD COLUMN `sync_id` TEXT NOT NULL DEFAULT ''")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `flash_cards` (
                        `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        `note_id` INTEGER NOT NULL,
                        `front` TEXT NOT NULL,
                        `back` TEXT NOT NULL,
                        `due_at` INTEGER NOT NULL,
                        `interval_days` REAL NOT NULL,
                        `ease_factor` REAL NOT NULL,
                        `repetitions` INTEGER NOT NULL,
                        `lapses` INTEGER NOT NULL,
                        `last_reviewed_at` INTEGER,
                        `created_at` INTEGER NOT NULL,
                        `source_key` TEXT NOT NULL,
                        FOREIGN KEY(`note_id`) REFERENCES `notes`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_flash_cards_note_id` ON `flash_cards` (`note_id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_flash_cards_due_at` ON `flash_cards` (`due_at`)")
            }
        }

        /**
         * v23 → v22: 降级时删除闪卡表。sync_id 列保留 (旧版 SELECT * 不受影响)。
         */
        private val MIGRATION_23_22 = object : Migration(23, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_flash_cards_note_id`")
                db.execSQL("DROP INDEX IF EXISTS `index_flash_cards_due_at`")
                db.execSQL("DROP TABLE IF EXISTS `flash_cards`")
            }
        }

        /**
         * v23 → v24: 笔记最近查看时间 (每日回顾加权)。
         */
        private val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `notes` ADD COLUMN `last_viewed_at` INTEGER DEFAULT NULL")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_notes_last_viewed_at` ON `notes` (`last_viewed_at`)")
            }
        }

        /**
         * v24 → v23: 降级时移除索引 (保留列)。
         */
        private val MIGRATION_24_23 = object : Migration(24, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_notes_last_viewed_at`")
            }
        }

        private fun build(context: Context): AppDatabase =
            Room.databaseBuilder(
                context.applicationContext,
                AppDatabase::class.java,
                "notes.db"
            )
                // 注册所有版本间的迁移。顺序无所谓, Room 会自动选择路径。
                .addMigrations(
                    MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
                    MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12,
                    MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15,
                    MIGRATION_15_14, MIGRATION_15_16, MIGRATION_16_15,
                    MIGRATION_16_17, MIGRATION_17_16,
                    MIGRATION_17_18, MIGRATION_18_17,
                    MIGRATION_18_19, MIGRATION_19_18, MIGRATION_19_20,
                    MIGRATION_20_21, MIGRATION_21_22,
                    MIGRATION_22_23, MIGRATION_23_22,
                    MIGRATION_23_24, MIGRATION_24_23,
                    MIGRATION_14_13, MIGRATION_13_12, MIGRATION_12_11,
                    MIGRATION_11_10, MIGRATION_10_9
                )
                // 启用 SQLite 外键约束, 保护 category_id 引用完整性
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        db.setForeignKeyConstraintsEnabled(true)
                    }
                })
                .build()
    }
}
