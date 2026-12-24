package app.mynote.data

import android.content.Context
import net.zetetic.database.sqlcipher.SQLiteDatabase
import net.zetetic.database.sqlcipher.SQLiteOpenHelper

/**
 * 基于 SQLCipher 的加密本地数据库。
 * 升级采用显式迁移，禁止在失败时删库重建。
 */
class MyNoteDatabase(
    context: Context,
    passphrase: ByteArray,
) : SQLiteOpenHelper(
    context.applicationContext,
    DB_NAME,
    passphrase,
    null,
    DB_VERSION,
    0,
    null,
    null,
    false,
) {
    init {
        // 确保 SQLCipher 原生库已加载
        System.loadLibrary("sqlcipher")
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE folders (
                id TEXT PRIMARY KEY NOT NULL,
                parent_id TEXT,
                name TEXT NOT NULL,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                deleted_at INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_folders_parent ON folders(parent_id, deleted_at)")

        db.execSQL(
            """
            CREATE TABLE notes (
                id TEXT PRIMARY KEY NOT NULL,
                folder_id TEXT,
                title TEXT NOT NULL,
                document_version INTEGER NOT NULL,
                document_json TEXT NOT NULL,
                display_title TEXT NOT NULL,
                summary TEXT NOT NULL,
                plain_text TEXT NOT NULL,
                revision INTEGER NOT NULL,
                pinned INTEGER NOT NULL DEFAULT 0,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                deleted_at INTEGER
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_notes_folder ON notes(folder_id, deleted_at)")
        db.execSQL("CREATE INDEX idx_notes_updated ON notes(deleted_at, pinned DESC, updated_at DESC)")

        db.execSQL(
            """
            CREATE TABLE attachments (
                id TEXT PRIMARY KEY NOT NULL,
                kind TEXT NOT NULL,
                original_name TEXT NOT NULL,
                mime_type TEXT NOT NULL,
                byte_size INTEGER NOT NULL,
                sha256 TEXT NOT NULL,
                width INTEGER NOT NULL DEFAULT 0,
                height INTEGER NOT NULL DEFAULT 0,
                duration_ms INTEGER NOT NULL DEFAULT 0,
                storage_name TEXT NOT NULL UNIQUE,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE note_attachments (
                note_id TEXT NOT NULL,
                attachment_id TEXT NOT NULL,
                ref_count INTEGER NOT NULL DEFAULT 1,
                PRIMARY KEY (note_id, attachment_id),
                FOREIGN KEY (note_id) REFERENCES notes(id) ON DELETE CASCADE,
                FOREIGN KEY (attachment_id) REFERENCES attachments(id) ON DELETE RESTRICT
            )
            """.trimIndent(),
        )
        db.execSQL("CREATE INDEX idx_note_attachments_att ON note_attachments(attachment_id)")

        db.execSQL(
            """
            CREATE TABLE import_records (
                source_id TEXT NOT NULL,
                source_digest TEXT NOT NULL,
                target_id TEXT NOT NULL,
                target_digest TEXT NOT NULL,
                imported_at INTEGER NOT NULL,
                PRIMARY KEY (source_id, source_digest)
            )
            """.trimIndent(),
        )

        db.execSQL(
            """
            CREATE TABLE pending_file_ops (
                storage_name TEXT PRIMARY KEY NOT NULL,
                op_kind TEXT NOT NULL,
                created_at INTEGER NOT NULL
            )
            """.trimIndent(),
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // 显式迁移入口；首版 v1 暂无历史版本。后续变更必须在此处按版本号逐级迁移并补充测试。
        if (oldVersion < newVersion) {
            throw IllegalStateException("未知数据库升级路径：$oldVersion -> $newVersion")
        }
    }

    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException("不支持数据库降级：$oldVersion -> $newVersion")
    }

    companion object {
        const val DB_NAME = "mynote_encrypted.db"
        const val DB_VERSION = 1
    }
}
