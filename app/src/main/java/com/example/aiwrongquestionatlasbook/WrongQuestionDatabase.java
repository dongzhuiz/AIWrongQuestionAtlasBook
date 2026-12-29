package com.example.aiwrongquestionatlasbook;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteOpenHelper;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonParseException;

import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 错题本、知识点图谱和拍照草稿的本地 SQLite 数据库。
 *
 * <p>表结构（版本 5）：</p>
 * <pre>
 * knowledge_points(
 *   _id, name, subject, parent_id, description, created_at, updated_at,
 *   UNIQUE(name, subject)
 * )
 *
 * wrong_questions(
 *   _id, subject, content, knowledge_point_id, image_path, wrong_answer,
 *   correct_answer, explanation, ocr_text, ai_status, ai_model,
 *   ai_confidence, created_at, mastery, mastery_updated_at
 * )
 *
 * question_knowledge(
 *   question_id, knowledge_point_id, is_primary, source, confidence
 * )
 *
 * question_drafts(
 *   _id, image_path, subject, question_text, wrong_answer, correct_answer,
 *   explanation, status, ai_error, review_state, created_at, updated_at
 * )
 * </pre>
 *
 * <p>v3 的 {@code wrong_questions.knowledge_point_id} 在 v4 中保留为“主知识点缓存”，
 * 真正的多知识点关系存放在 {@code question_knowledge}。保存、删除、合并时两者会同步。</p>
 */
public class WrongQuestionDatabase extends SQLiteOpenHelper {

    private static final String DB_NAME = "wrong_question.db";
    private static final int DB_VERSION = 5;
    private static final Gson GSON = new Gson();

    private static final String TABLE = "wrong_questions";
    private static final String TABLE_LEGACY = "wrong_questions_legacy";
    private static final String TABLE_KNOWLEDGE = "knowledge_points";
    private static final String TABLE_QUESTION_KNOWLEDGE = "question_knowledge";
    private static final String TABLE_DRAFT = "question_drafts";

    private static final String INDEX_CREATED_AT = "idx_wrong_questions_created_at";
    private static final String INDEX_KNOWLEDGE_ID = "idx_wrong_questions_knowledge_id";
    private static final String INDEX_KNOWLEDGE_SUBJECT = "idx_knowledge_points_subject";
    private static final String INDEX_QK_KNOWLEDGE = "idx_question_knowledge_kp";
    private static final String INDEX_AI_STATUS = "idx_wrong_questions_ai_status";
    private static final String INDEX_KNOWLEDGE_PARENT = "idx_knowledge_points_parent";

    /** 图谱排序：掌握程度最低的排在最前。 */
    public static final int SORT_WEAKEST = 0;
    /** 图谱排序：关联错题最多的排在最前。 */
    public static final int SORT_MOST_QUESTIONS = 1;
    /** 图谱排序：最近有录题或标记动作的排在最前。 */
    public static final int SORT_RECENT = 2;
    /** 图谱排序：按名称排序。 */
    public static final int SORT_NAME = 3;

    /** 重命名成功。 */
    public static final int RENAME_OK = 1;
    /** 知识点不存在或新名称为空。 */
    public static final int RENAME_NOT_FOUND = 0;
    /** 同一学科下已存在同名知识点，需要由界面询问是否合并。 */
    public static final int RENAME_DUPLICATE = -1;

    /** 设置父节点成功。 */
    public static final int PARENT_OK = 1;
    /** 知识点不存在。 */
    public static final int PARENT_NOT_FOUND = 0;
    /** 父节点不合法：不存在、跨学科、指向自己或会超过两层。 */
    public static final int PARENT_INVALID = -1;
    /** 该知识点下已有子知识点，不能再设置父节点（最多两层）。 */
    public static final int PARENT_HAS_CHILDREN = -2;

    private static final String SELECT_QUESTION =
            "SELECT q._id, q.subject, q.content, q.knowledge_point_id, "
                    + "kp.name AS knowledge_point_name, q.created_at, "
                    + "q.mastery, q.mastery_updated_at, q.image_path, "
                    + "q.wrong_answer, q.correct_answer, q.explanation, "
                    + "q.ocr_text, q.ai_status, q.ai_model, q.ai_confidence "
                    + "FROM " + TABLE + " q "
                    + "LEFT JOIN " + TABLE_KNOWLEDGE + " kp "
                    + "ON q.knowledge_point_id = kp._id ";

    private static volatile WrongQuestionDatabase instance;

    public static WrongQuestionDatabase getInstance(@NonNull Context context) {
        if (instance == null) {
            synchronized (WrongQuestionDatabase.class) {
                if (instance == null) {
                    instance = new WrongQuestionDatabase(context.getApplicationContext());
                }
            }
        }
        return instance;
    }

    private WrongQuestionDatabase(Context context) {
        super(context, DB_NAME, null, DB_VERSION);
    }

    @Override
    public void onConfigure(SQLiteDatabase db) {
        super.onConfigure(db);
        // 外键保证关联表、错题和知识点之间不出现悬空引用。
        db.setForeignKeyConstraintsEnabled(true);
    }

    @Override
    public void onCreate(SQLiteDatabase db) {
        createKnowledgePointTableV4(db);
        createQuestionTableV4(db);
        createQuestionKnowledgeTable(db);
        createDraftTable(db);
        createIndexesV4(db);
    }

    @Override
    public void onUpgrade(SQLiteDatabase db, int oldVersion, int newVersion) {
        if (oldVersion < 2) {
            // v1 只有“已复习 / 未复习”，升级时重建表并把已复习映射为完全掌握，
            // 未复习映射为待评估，保证旧数据不丢失。
            db.execSQL("ALTER TABLE " + TABLE + " RENAME TO " + TABLE_LEGACY);
            createQuestionTableV2(db);
            db.execSQL("INSERT INTO " + TABLE
                    + " (_id, subject, content, knowledge_point, created_at, "
                    + "mastery, mastery_updated_at) "
                    + "SELECT _id, subject, content, knowledge_point, created_at, "
                    + "CASE WHEN reviewed = 1 THEN " + WrongQuestion.MASTERY_FULL
                    + " ELSE " + WrongQuestion.MASTERY_UNASSESSED + " END, "
                    + "reviewed_at FROM " + TABLE_LEGACY);
            db.execSQL("DROP TABLE " + TABLE_LEGACY);
            db.execSQL("CREATE INDEX " + INDEX_CREATED_AT
                    + " ON " + TABLE + "(created_at)");
        }
        if (oldVersion < 3) {
            migrateToV3(db);
        }
        if (oldVersion < 4) {
            migrateToV4(db);
        } else if (oldVersion < 5) {
            // 更早版本在 migrateToV4 中直接创建最新版草稿表。
            db.execSQL("ALTER TABLE " + TABLE_DRAFT
                    + " ADD COLUMN review_state TEXT NOT NULL DEFAULT '{}'");
        }
    }

    // ---------------- 建表 ----------------

    /** v3 的知识点表，仅用于旧版本迁移。 */
    private static void createKnowledgePointTableV3(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_KNOWLEDGE + " ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "name TEXT NOT NULL, "
                + "subject TEXT NOT NULL, "
                + "created_at INTEGER NOT NULL, "
                + "updated_at INTEGER NOT NULL DEFAULT 0, "
                + "UNIQUE(name, subject))");
    }

    /** v4 的知识点表：增加父子层级和说明。 */
    private static void createKnowledgePointTableV4(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_KNOWLEDGE + " ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "name TEXT NOT NULL, "
                + "subject TEXT NOT NULL, "
                + "parent_id INTEGER, "
                + "description TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL, "
                + "updated_at INTEGER NOT NULL DEFAULT 0, "
                + "UNIQUE(name, subject))");
    }

    /** v2 的错题表：知识点还是自由文本，仅用于旧版本迁移。 */
    private static void createQuestionTableV2(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "subject TEXT NOT NULL, "
                + "content TEXT NOT NULL, "
                + "knowledge_point TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL, "
                + "mastery INTEGER NOT NULL DEFAULT " + WrongQuestion.MASTERY_UNASSESSED + ", "
                + "mastery_updated_at INTEGER NOT NULL DEFAULT 0)");
    }

    /** v3 的错题表：知识点改为外键。 */
    private static void createQuestionTableV3(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "subject TEXT NOT NULL, "
                + "content TEXT NOT NULL, "
                + "knowledge_point_id INTEGER, "
                + "created_at INTEGER NOT NULL, "
                + "mastery INTEGER NOT NULL DEFAULT " + WrongQuestion.MASTERY_UNASSESSED + ", "
                + "mastery_updated_at INTEGER NOT NULL DEFAULT 0, "
                + "FOREIGN KEY(knowledge_point_id) REFERENCES " + TABLE_KNOWLEDGE
                + "(_id) ON DELETE SET NULL)");
    }

    /** v4 的错题表：图片、答案、解析和 AI 元数据。 */
    private static void createQuestionTableV4(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE + " ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "subject TEXT NOT NULL, "
                + "content TEXT NOT NULL, "
                + "knowledge_point_id INTEGER, "
                + "image_path TEXT NOT NULL DEFAULT '', "
                + "wrong_answer TEXT NOT NULL DEFAULT '', "
                + "correct_answer TEXT NOT NULL DEFAULT '', "
                + "explanation TEXT NOT NULL DEFAULT '', "
                + "ocr_text TEXT NOT NULL DEFAULT '', "
                + "ai_status INTEGER NOT NULL DEFAULT 0, "
                + "ai_model TEXT NOT NULL DEFAULT '', "
                + "ai_confidence REAL NOT NULL DEFAULT 0, "
                + "created_at INTEGER NOT NULL, "
                + "mastery INTEGER NOT NULL DEFAULT " + WrongQuestion.MASTERY_UNASSESSED + ", "
                + "mastery_updated_at INTEGER NOT NULL DEFAULT 0, "
                + "FOREIGN KEY(knowledge_point_id) REFERENCES " + TABLE_KNOWLEDGE
                + "(_id) ON DELETE SET NULL)");
    }

    private static void createQuestionKnowledgeTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_QUESTION_KNOWLEDGE + " ("
                + "question_id INTEGER NOT NULL, "
                + "knowledge_point_id INTEGER NOT NULL, "
                + "is_primary INTEGER NOT NULL DEFAULT 0, "
                + "source INTEGER NOT NULL DEFAULT 0, "
                + "confidence REAL NOT NULL DEFAULT 1.0, "
                + "PRIMARY KEY (question_id, knowledge_point_id), "
                + "FOREIGN KEY(question_id) REFERENCES " + TABLE
                + "(_id) ON DELETE CASCADE, "
                + "FOREIGN KEY(knowledge_point_id) REFERENCES " + TABLE_KNOWLEDGE
                + "(_id) ON DELETE CASCADE)");
    }

    private static void createDraftTable(SQLiteDatabase db) {
        db.execSQL("CREATE TABLE " + TABLE_DRAFT + " ("
                + "_id INTEGER PRIMARY KEY AUTOINCREMENT, "
                + "image_path TEXT NOT NULL, "
                + "subject TEXT NOT NULL, "
                + "question_text TEXT NOT NULL DEFAULT '', "
                + "wrong_answer TEXT NOT NULL DEFAULT '', "
                + "correct_answer TEXT NOT NULL DEFAULT '', "
                + "explanation TEXT NOT NULL DEFAULT '', "
                + "status INTEGER NOT NULL DEFAULT 0, "
                + "review_state TEXT NOT NULL DEFAULT '{}', "
                + "ai_error TEXT NOT NULL DEFAULT '', "
                + "created_at INTEGER NOT NULL, "
                + "updated_at INTEGER NOT NULL)");
    }

    private static void createIndexesV3(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX " + INDEX_CREATED_AT
                + " ON " + TABLE + "(created_at)");
        db.execSQL("CREATE INDEX " + INDEX_KNOWLEDGE_ID
                + " ON " + TABLE + "(knowledge_point_id)");
        db.execSQL("CREATE INDEX " + INDEX_KNOWLEDGE_SUBJECT
                + " ON " + TABLE_KNOWLEDGE + "(subject)");
    }

    private static void createIndexesV4(SQLiteDatabase db) {
        db.execSQL("CREATE INDEX IF NOT EXISTS " + INDEX_CREATED_AT
                + " ON " + TABLE + "(created_at)");
        db.execSQL("CREATE INDEX IF NOT EXISTS " + INDEX_KNOWLEDGE_ID
                + " ON " + TABLE + "(knowledge_point_id)");
        db.execSQL("CREATE INDEX IF NOT EXISTS " + INDEX_KNOWLEDGE_SUBJECT
                + " ON " + TABLE_KNOWLEDGE + "(subject)");
        db.execSQL("CREATE INDEX IF NOT EXISTS " + INDEX_QK_KNOWLEDGE
                + " ON " + TABLE_QUESTION_KNOWLEDGE + "(knowledge_point_id)");
        db.execSQL("CREATE INDEX IF NOT EXISTS " + INDEX_AI_STATUS
                + " ON " + TABLE + "(ai_status)");
        db.execSQL("CREATE INDEX IF NOT EXISTS " + INDEX_KNOWLEDGE_PARENT
                + " ON " + TABLE_KNOWLEDGE + "(parent_id)");
    }

    /**
     * v2 → v3：把自由文本知识点升级为独立表，并回填错题的外键。
     */
    private static void migrateToV3(SQLiteDatabase db) {
        createKnowledgePointTableV3(db);
        long now = System.currentTimeMillis();
        db.execSQL("INSERT INTO " + TABLE_KNOWLEDGE
                + " (name, subject, created_at, updated_at) "
                + "SELECT TRIM(knowledge_point), subject, " + now + ", " + now
                + " FROM " + TABLE
                + " WHERE TRIM(knowledge_point) <> '' "
                + "GROUP BY TRIM(knowledge_point), subject");

        db.execSQL("ALTER TABLE " + TABLE + " RENAME TO " + TABLE_LEGACY);
        createQuestionTableV3(db);
        db.execSQL("INSERT INTO " + TABLE
                + " (_id, subject, content, knowledge_point_id, created_at, "
                + "mastery, mastery_updated_at) "
                + "SELECT q._id, q.subject, q.content, kp._id, q.created_at, "
                + "q.mastery, q.mastery_updated_at "
                + "FROM " + TABLE_LEGACY + " q "
                + "LEFT JOIN " + TABLE_KNOWLEDGE + " kp "
                + "ON kp.name = TRIM(q.knowledge_point) AND kp.subject = q.subject");
        db.execSQL("DROP TABLE " + TABLE_LEGACY);
        createIndexesV3(db);
    }

    /**
     * v3 → v4：增加图片/答案/AI 字段、知识点层级、多对多关联表和草稿表。
     */
    private static void migrateToV4(SQLiteDatabase db) {
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN image_path TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN wrong_answer TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN correct_answer TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN explanation TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN ocr_text TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN ai_status INTEGER NOT NULL DEFAULT 0");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN ai_model TEXT NOT NULL DEFAULT ''");
        db.execSQL("ALTER TABLE " + TABLE + " ADD COLUMN ai_confidence REAL NOT NULL DEFAULT 0");

        db.execSQL("ALTER TABLE " + TABLE_KNOWLEDGE + " ADD COLUMN parent_id INTEGER");
        db.execSQL("ALTER TABLE " + TABLE_KNOWLEDGE
                + " ADD COLUMN description TEXT NOT NULL DEFAULT ''");

        createQuestionKnowledgeTable(db);
        createDraftTable(db);

        // 旧版一道题只挂一个知识点，把它复制成主链接。
        db.execSQL("INSERT INTO " + TABLE_QUESTION_KNOWLEDGE
                + " (question_id, knowledge_point_id, is_primary, source, confidence) "
                + "SELECT _id, knowledge_point_id, 1, 0, 1.0 FROM " + TABLE
                + " WHERE knowledge_point_id IS NOT NULL");

        createIndexesV4(db);
    }

    // ---------------- 错题增删改查 ----------------

    /**
     * 插入一道错题：先按（学科, 知识点名称）查找或创建知识点，再写入错题和主链接。
     */
    public long insert(@NonNull WrongQuestion question) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            long knowledgeId = findOrCreateKnowledgePoint(
                    db, question.subject, question.knowledgePoint);

            ContentValues values = new ContentValues();
            values.put("subject", question.subject);
            values.put("content", question.content);
            if (knowledgeId > 0) {
                values.put("knowledge_point_id", knowledgeId);
            } else {
                values.putNull("knowledge_point_id");
            }
            values.put("image_path", safe(question.imagePath));
            values.put("wrong_answer", safe(question.wrongAnswer));
            values.put("correct_answer", safe(question.correctAnswer));
            values.put("explanation", safe(question.explanation));
            values.put("ocr_text", safe(question.ocrText));
            values.put("ai_status", question.aiStatus);
            values.put("ai_model", safe(question.aiModel));
            values.put("ai_confidence", question.aiConfidence);
            values.put("created_at", question.createdAt);
            values.put("mastery", question.mastery);
            values.put("mastery_updated_at", question.masteryUpdatedAt);

            long id = db.insert(TABLE, null, values);
            if (id > 0) {
                if (knowledgeId > 0) {
                    insertLink(db, id, knowledgeId, true,
                            KnowledgePointLink.SOURCE_USER, 1.0f);
                }
                question.knowledgePointId = knowledgeId;
                db.setTransactionSuccessful();
            }
            return id;
        } finally {
            db.endTransaction();
        }
    }

    /** 查询全部错题，最新录入的排在最前面。 */
    @NonNull
    public List<WrongQuestion> getAll() {
        return queryQuestions(
                SELECT_QUESTION + "ORDER BY q.created_at DESC, q._id DESC", null);
    }

    /** 固定本轮顺序。未评估和薄弱题优先，当天评过的题排在后面。 */
    public long[] reviewQueue(String subject, int limit) {
        String sql = "SELECT _id FROM " + TABLE + " WHERE mastery < ?"
                + (subject.isEmpty() ? "" : " AND subject = ?")
                + " ORDER BY CASE WHEN mastery_updated_at >= ? THEN 1 ELSE 0 END,"
                + " mastery, mastery_updated_at, _id LIMIT ?";
        List<String> args = new ArrayList<>();
        args.add(String.valueOf(WrongQuestion.MASTERY_FULL));
        if (!subject.isEmpty()) {
            args.add(subject);
        }
        args.add(String.valueOf(todayRange()[0]));
        args.add(String.valueOf(limit));
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args.toArray(new String[0]))) {
            long[] ids = new long[cursor.getCount()];
            while (cursor.moveToNext()) {
                ids[cursor.getPosition()] = cursor.getLong(0);
            }
            return ids;
        }
    }

    /** 按主键查询一道错题；不存在时返回 null。 */
    @Nullable
    public WrongQuestion getById(long id) {
        List<WrongQuestion> questions = queryQuestions(
                SELECT_QUESTION + "WHERE q._id = ?",
                new String[]{String.valueOf(id)});
        return questions.isEmpty() ? null : questions.get(0);
    }

    /**
     * 查询某个知识点下的错题；id 为 0 时返回“未归类”的错题。
     * 多知识点关系以 question_knowledge 为准。
     */
    @NonNull
    public List<WrongQuestion> getQuestionsByKnowledgePoint(long knowledgePointId) {
        if (knowledgePointId > 0) {
            return queryQuestions(
                    SELECT_QUESTION
                            + "WHERE q._id IN (SELECT question_id FROM "
                            + TABLE_QUESTION_KNOWLEDGE
                            + " WHERE knowledge_point_id = ?) "
                            + "ORDER BY q.created_at DESC, q._id DESC",
                    new String[]{String.valueOf(knowledgePointId)});
        }
        return queryQuestions(
                SELECT_QUESTION
                        + "WHERE NOT EXISTS (SELECT 1 FROM "
                        + TABLE_QUESTION_KNOWLEDGE
                        + " qk WHERE qk.question_id = q._id) "
                        + "ORDER BY q.created_at DESC, q._id DESC",
                null);
    }

    @NonNull
    private List<WrongQuestion> queryQuestions(String sql, @Nullable String[] args) {
        List<WrongQuestion> questions = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            while (cursor.moveToNext()) {
                questions.add(readQuestion(cursor));
            }
        }
        return questions;
    }

    private static WrongQuestion readQuestion(@NonNull Cursor cursor) {
        int knowledgeIdIndex = cursor.getColumnIndexOrThrow("knowledge_point_id");
        long knowledgeId = cursor.isNull(knowledgeIdIndex)
                ? 0L : cursor.getLong(knowledgeIdIndex);
        String knowledgeName = cursor.getString(
                cursor.getColumnIndexOrThrow("knowledge_point_name"));

        return new WrongQuestion(
                cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                cursor.getString(cursor.getColumnIndexOrThrow("subject")),
                cursor.getString(cursor.getColumnIndexOrThrow("content")),
                knowledgeId,
                knowledgeName == null ? "" : knowledgeName,
                cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                cursor.getInt(cursor.getColumnIndexOrThrow("mastery")),
                cursor.getLong(cursor.getColumnIndexOrThrow("mastery_updated_at")),
                cursor.getString(cursor.getColumnIndexOrThrow("image_path")),
                cursor.getString(cursor.getColumnIndexOrThrow("wrong_answer")),
                cursor.getString(cursor.getColumnIndexOrThrow("correct_answer")),
                cursor.getString(cursor.getColumnIndexOrThrow("explanation")),
                cursor.getString(cursor.getColumnIndexOrThrow("ocr_text")),
                cursor.getInt(cursor.getColumnIndexOrThrow("ai_status")),
                cursor.getString(cursor.getColumnIndexOrThrow("ai_model")),
                cursor.getFloat(cursor.getColumnIndexOrThrow("ai_confidence")));
    }

    /** 删除指定错题及其知识点关联；图片由调用方通过 ImageStore 删除。 */
    public boolean delete(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            db.delete(TABLE_QUESTION_KNOWLEDGE, "question_id = ?",
                    new String[]{String.valueOf(id)});
            int rows = db.delete(TABLE, "_id = ?", new String[]{String.valueOf(id)});
            db.setTransactionSuccessful();
            return rows > 0;
        } finally {
            db.endTransaction();
        }
    }

    /**
     * 更新掌握程度，并刷新所有关联知识点的 updated_at，让图谱的“最近更新”排序
     * 能反映真实的复习动作。
     */
    public boolean setMastery(long id, int mastery) {
        SQLiteDatabase db = getWritableDatabase();
        long now = System.currentTimeMillis();
        db.beginTransaction();
        try {
            ContentValues values = new ContentValues();
            values.put("mastery", mastery);
            values.put("mastery_updated_at", now);
            int rows = db.update(
                    TABLE, values, "_id = ?", new String[]{String.valueOf(id)});

            if (rows > 0) {
                db.execSQL("UPDATE " + TABLE_KNOWLEDGE + " SET updated_at = ? "
                                + "WHERE _id IN (SELECT knowledge_point_id FROM "
                                + TABLE_QUESTION_KNOWLEDGE + " WHERE question_id = ?)",
                        new Object[]{now, id});
                // 兼容尚未写入关联表的旧数据
                db.execSQL("UPDATE " + TABLE_KNOWLEDGE + " SET updated_at = ? "
                                + "WHERE _id = (SELECT knowledge_point_id FROM " + TABLE
                                + " WHERE _id = ?)",
                        new Object[]{now, id});
            }
            db.setTransactionSuccessful();
            return rows > 0;
        } finally {
            db.endTransaction();
        }
    }

    // ---------------- 统计 ----------------

    /** 汇总统计数据，首页 / 错题本 / 设置共用。 */
    @NonNull
    public Stats getStats() {
        SQLiteDatabase db = getReadableDatabase();
        long[] today = todayRange();

        int total = count(db, "SELECT COUNT(*) FROM " + TABLE, null);
        int assessedToday = count(db,
                "SELECT COUNT(*) FROM " + TABLE
                        + " WHERE mastery >= ? AND mastery_updated_at >= ? AND mastery_updated_at < ?",
                new String[]{
                        String.valueOf(WrongQuestion.MASTERY_NONE),
                        String.valueOf(today[0]),
                        String.valueOf(today[1])});
        int knowledgePoints = count(db,
                "SELECT COUNT(*) FROM " + TABLE_KNOWLEDGE, null);

        int mastered = 0;
        int partial = 0;
        int basic = 0;
        int none = 0;
        try (Cursor cursor = db.rawQuery(
                "SELECT mastery, COUNT(*) FROM " + TABLE + " GROUP BY mastery", null)) {
            while (cursor.moveToNext()) {
                int mastery = cursor.getInt(0);
                int count = cursor.getInt(1);
                switch (mastery) {
                    case WrongQuestion.MASTERY_FULL:
                        mastered = count;
                        break;
                    case WrongQuestion.MASTERY_PARTIAL:
                        partial = count;
                        break;
                    case WrongQuestion.MASTERY_BASIC:
                        basic = count;
                        break;
                    case WrongQuestion.MASTERY_NONE:
                        none = count;
                        break;
                    default:
                        break;
                }
            }
        }

        return new Stats(total, mastered, partial, basic, none,
                assessedToday, knowledgePoints);
    }

    private static int count(SQLiteDatabase db, String sql, @Nullable String[] args) {
        try (Cursor cursor = db.rawQuery(sql, args)) {
            return cursor.moveToFirst() ? cursor.getInt(0) : 0;
        }
    }

    /** [今天 00:00, 明天 00:00) 的毫秒区间。 */
    private static long[] todayRange() {
        Calendar calendar = Calendar.getInstance();
        calendar.set(Calendar.HOUR_OF_DAY, 0);
        calendar.set(Calendar.MINUTE, 0);
        calendar.set(Calendar.SECOND, 0);
        calendar.set(Calendar.MILLISECOND, 0);
        long start = calendar.getTimeInMillis();
        calendar.add(Calendar.DAY_OF_YEAR, 1);
        long end = calendar.getTimeInMillis();
        return new long[]{start, end};
    }

    // ---------------- 知识点图谱 ----------------

    /**
     * 查询知识点及其统计信息。统计以 question_knowledge 为准，支持一题多知识点。
     */
    @NonNull
    public List<KnowledgePoint> getKnowledgePoints(@Nullable String subject,
                                                   @Nullable String keyword,
                                                   int sortMode) {
        String sql = "SELECT kp._id, kp.name, kp.subject, kp.parent_id, "
                + "kp.description, kp.created_at, kp.updated_at, "
                + "COUNT(q._id) AS question_count, "
                + "COALESCE(SUM(CASE WHEN q.mastery = " + WrongQuestion.MASTERY_FULL
                + " THEN 1 ELSE 0 END), 0) AS mastered_count, "
                + "COALESCE(SUM(CASE q.mastery "
                + "WHEN " + WrongQuestion.MASTERY_FULL + " THEN 100 "
                + "WHEN " + WrongQuestion.MASTERY_PARTIAL + " THEN 70 "
                + "WHEN " + WrongQuestion.MASTERY_BASIC + " THEN 30 "
                + "ELSE 0 END), 0) AS score_sum "
                + "FROM " + TABLE_KNOWLEDGE + " kp "
                + "LEFT JOIN " + TABLE_QUESTION_KNOWLEDGE + " qk "
                + "ON qk.knowledge_point_id = kp._id "
                + "LEFT JOIN " + TABLE + " q ON q._id = qk.question_id ";

        List<String> args = new ArrayList<>();
        boolean hasSubject = subject != null && !subject.trim().isEmpty();
        boolean hasKeyword = keyword != null && !keyword.trim().isEmpty();
        if (hasSubject || hasKeyword) {
            sql += "WHERE ";
            if (hasSubject) {
                sql += "kp.subject = ? ";
                args.add(subject);
            }
            if (hasKeyword) {
                if (hasSubject) {
                    sql += "AND ";
                }
                sql += "kp.name LIKE ? ESCAPE '\\' ";
                args.add("%" + escapeLike(keyword.trim()) + "%");
            }
        }
        sql += "GROUP BY kp._id, kp.name, kp.subject, kp.parent_id, "
                + "kp.description, kp.created_at, kp.updated_at";

        List<KnowledgePoint> points = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                sql, args.toArray(new String[0]))) {
            while (cursor.moveToNext()) {
                int parentIndex = cursor.getColumnIndexOrThrow("parent_id");
                long parentId = cursor.isNull(parentIndex) ? 0L : cursor.getLong(parentIndex);
                points.add(new KnowledgePoint(
                        cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                        cursor.getString(cursor.getColumnIndexOrThrow("name")),
                        cursor.getString(cursor.getColumnIndexOrThrow("subject")),
                        parentId,
                        cursor.getString(cursor.getColumnIndexOrThrow("description")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                        cursor.getLong(cursor.getColumnIndexOrThrow("updated_at")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("question_count")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("mastered_count")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("score_sum"))));
            }
        }

        sortKnowledgePoints(points, sortMode);
        return points;
    }

    /** 图谱排序在 Java 层完成，SQL 只负责聚合与筛选，避免拼接 ORDER BY。 */
    private static void sortKnowledgePoints(List<KnowledgePoint> points, int sortMode) {
        switch (sortMode) {
            case SORT_MOST_QUESTIONS:
                Collections.sort(points, (a, b) -> {
                    int byCount = Integer.compare(b.questionCount, a.questionCount);
                    if (byCount != 0) {
                        return byCount;
                    }
                    int byProgress = Integer.compare(a.progressPercent(), b.progressPercent());
                    return byProgress != 0 ? byProgress : a.name.compareTo(b.name);
                });
                break;
            case SORT_RECENT:
                Collections.sort(points, (a, b) -> {
                    int byUpdated = Long.compare(b.updatedAt, a.updatedAt);
                    if (byUpdated != 0) {
                        return byUpdated;
                    }
                    int byCreated = Long.compare(b.createdAt, a.createdAt);
                    return byCreated != 0 ? byCreated : a.name.compareTo(b.name);
                });
                break;
            case SORT_NAME:
                Collections.sort(points, (a, b) -> a.name.compareTo(b.name));
                break;
            case SORT_WEAKEST:
            default:
                Collections.sort(points, (a, b) -> {
                    if (a.isEmpty() && !b.isEmpty()) {
                        return 1;
                    }
                    if (b.isEmpty() && !a.isEmpty()) {
                        return -1;
                    }
                    int byProgress = Integer.compare(a.progressPercent(), b.progressPercent());
                    if (byProgress != 0) {
                        return byProgress;
                    }
                    int byCount = Integer.compare(b.questionCount, a.questionCount);
                    return byCount != 0 ? byCount : a.name.compareTo(b.name);
                });
                break;
        }
    }

    /** 知识点总数（不受筛选影响，用于区分“没有数据”和“没有匹配结果”）。 */
    public int countKnowledgePoints() {
        return count(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_KNOWLEDGE, null);
    }

    /** 尚未关联任何知识点的错题数量。 */
    public int countUnclassifiedQuestions() {
        return count(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE + " q WHERE NOT EXISTS "
                        + "(SELECT 1 FROM " + TABLE_QUESTION_KNOWLEDGE
                        + " qk WHERE qk.question_id = q._id)", null);
    }

    /** 按（学科, 名称）查找知识点主键；不存在时返回 -1。 */
    public long findKnowledgePointId(@NonNull String subject, @NonNull String name) {
        return findKnowledgePointId(getReadableDatabase(), subject, name == null ? "" : name.trim());
    }

    private static long findKnowledgePointId(SQLiteDatabase db, String subject, String name) {
        try (Cursor cursor = db.query(TABLE_KNOWLEDGE, new String[]{"_id"},
                "subject = ? AND name = ?", new String[]{subject, name},
                null, null, null)) {
            return cursor.moveToFirst() ? cursor.getLong(0) : -1L;
        }
    }

    /**
     * 查找或创建知识点。名称为空时不建节点，返回 0（错题保持未归类）。
     */
    private static long findOrCreateKnowledgePoint(SQLiteDatabase db,
                                                   String subject, @Nullable String name) {
        String trimmed = name == null ? "" : name.trim();
        if (trimmed.isEmpty()) {
            return 0L;
        }

        long existing = findKnowledgePointId(db, subject, trimmed);
        if (existing > 0) {
            return existing;
        }

        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("name", trimmed);
        values.put("subject", subject);
        values.put("created_at", now);
        values.put("updated_at", now);

        long id = db.insertWithOnConflict(TABLE_KNOWLEDGE, null, values,
                SQLiteDatabase.CONFLICT_IGNORE);
        return id > 0 ? id : findKnowledgePointId(db, subject, trimmed);
    }

    /**
     * 手动新增知识点，返回新行主键；名称已存在或参数非法时返回 -1。
     */
    public long addKnowledgePoint(@NonNull String name, @NonNull String subject) {
        return addKnowledgePoint(name, subject, 0L);
    }

    /**
     * 手动新增知识点并指定父节点（0 表示顶级节点）。
     * 父节点必须存在、属于同一学科且本身是顶级节点（最多两层）。
     */
    public long addKnowledgePoint(@NonNull String name, @NonNull String subject,
                                  long parentId) {
        String trimmed = name.trim();
        String trimmedSubject = subject.trim();
        if (trimmed.isEmpty() || trimmedSubject.isEmpty()) {
            return -1L;
        }
        if (findKnowledgePointId(trimmedSubject, trimmed) > 0) {
            return -1L;
        }
        SQLiteDatabase db = getWritableDatabase();
        if (parentId > 0 && !isValidParent(db, 0L, trimmedSubject, parentId)) {
            return -1L;
        }

        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("name", trimmed);
        values.put("subject", trimmedSubject);
        if (parentId > 0) {
            values.put("parent_id", parentId);
        } else {
            values.putNull("parent_id");
        }
        values.put("created_at", now);
        values.put("updated_at", now);
        return db.insertWithOnConflict(TABLE_KNOWLEDGE, null, values,
                SQLiteDatabase.CONFLICT_IGNORE);
    }

    /** 父节点是否合法：存在、同学科、不是自己、本身没有父节点（最多两层）。 */
    private static boolean isValidParent(SQLiteDatabase db, long childId,
                                         String subject, long parentId) {
        if (parentId <= 0 || parentId == childId) {
            return false;
        }
        try (Cursor cursor = db.query(TABLE_KNOWLEDGE,
                new String[]{"subject", "parent_id"}, "_id = ?",
                new String[]{String.valueOf(parentId)}, null, null, null)) {
            if (!cursor.moveToFirst()) {
                return false;
            }
            if (!subject.equals(cursor.getString(0))) {
                return false;
            }
            int parentIndex = cursor.getColumnIndexOrThrow("parent_id");
            return cursor.isNull(parentIndex) || cursor.getLong(parentIndex) <= 0;
        }
    }

    /** 查询知识点（含父节点信息），不存在时返回 null。 */
    @Nullable
    public KnowledgePointLink getKnowledgePointLink(long id) {
        if (id <= 0) {
            return null;
        }
        String sql = "SELECT kp._id, kp.name, kp.subject, kp.parent_id, "
                + "p.name AS parent_name "
                + "FROM " + TABLE_KNOWLEDGE + " kp "
                + "LEFT JOIN " + TABLE_KNOWLEDGE + " p ON p._id = kp.parent_id "
                + "WHERE kp._id = ?";
        try (Cursor cursor = getReadableDatabase().rawQuery(
                sql, new String[]{String.valueOf(id)})) {
            if (!cursor.moveToFirst()) {
                return null;
            }
            int parentIndex = cursor.getColumnIndexOrThrow("parent_id");
            long parentId = cursor.isNull(parentIndex) ? 0L : cursor.getLong(parentIndex);
            String parentName = cursor.getString(cursor.getColumnIndexOrThrow("parent_name"));
            return new KnowledgePointLink(
                    cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                    cursor.getString(cursor.getColumnIndexOrThrow("name")),
                    cursor.getString(cursor.getColumnIndexOrThrow("subject")),
                    false, KnowledgePointLink.SOURCE_USER, 1.0f,
                    parentId, parentName);
        }
    }

    /** 子知识点数量。 */
    public int countChildren(long id) {
        return count(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_KNOWLEDGE + " WHERE parent_id = ?",
                new String[]{String.valueOf(id)});
    }

    /**
     * 设置或清除知识点的父节点（parentId=0 表示移到未分组）。
     * 规则：父节点存在、同学科、不是自己、父节点本身是顶级节点；已有子节点的知识点不能再设父节点。
     */
    public int setKnowledgePointParent(long id, long parentId) {
        SQLiteDatabase db = getWritableDatabase();
        String subject = null;
        try (Cursor cursor = db.query(TABLE_KNOWLEDGE, new String[]{"subject"},
                "_id = ?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                subject = cursor.getString(0);
            }
        }
        if (subject == null) {
            return PARENT_NOT_FOUND;
        }
        if (parentId <= 0) {
            ContentValues clear = new ContentValues();
            clear.putNull("parent_id");
            clear.put("updated_at", System.currentTimeMillis());
            return db.update(TABLE_KNOWLEDGE, clear,
                    "_id = ?", new String[]{String.valueOf(id)}) > 0
                    ? PARENT_OK : PARENT_NOT_FOUND;
        }
        if (countChildren(id) > 0) {
            return PARENT_HAS_CHILDREN;
        }
        if (!isValidParent(db, id, subject, parentId)) {
            return PARENT_INVALID;
        }
        ContentValues values = new ContentValues();
        values.put("parent_id", parentId);
        values.put("updated_at", System.currentTimeMillis());
        return db.update(TABLE_KNOWLEDGE, values,
                "_id = ?", new String[]{String.valueOf(id)}) > 0
                ? PARENT_OK : PARENT_NOT_FOUND;
    }

    /** 一组知识点（父 + 子）去重后的错题聚合统计。 */
    public static final class Aggregate {
        public final int questionCount;
        public final int masteredCount;
        private final int scoreSum;

        Aggregate(int questionCount, int masteredCount, int scoreSum) {
            this.questionCount = questionCount;
            this.masteredCount = masteredCount;
            this.scoreSum = scoreSum;
        }

        public int progressPercent() {
            return questionCount == 0 ? 0 : Math.round(scoreSum / (float) questionCount);
        }

        public int scoreSum() {
            return scoreSum;
        }
    }

    /** 聚合一组知识点下的去重错题（同一道题同时挂父和子只算一次）。 */
    @NonNull
    public Aggregate getAggregateStats(@NonNull List<Long> knowledgePointIds) {
        if (knowledgePointIds.isEmpty()) {
            return new Aggregate(0, 0, 0);
        }
        StringBuilder placeholders = new StringBuilder();
        String[] args = new String[knowledgePointIds.size()];
        for (int i = 0; i < knowledgePointIds.size(); i++) {
            if (i > 0) {
                placeholders.append(',');
            }
            placeholders.append('?');
            args[i] = String.valueOf(knowledgePointIds.get(i));
        }
        String sql = "SELECT COUNT(*) AS cnt, "
                + "COALESCE(SUM(CASE WHEN mastery = " + WrongQuestion.MASTERY_FULL
                + " THEN 1 ELSE 0 END), 0) AS mastered, "
                + "COALESCE(SUM(CASE mastery "
                + "WHEN " + WrongQuestion.MASTERY_FULL + " THEN 100 "
                + "WHEN " + WrongQuestion.MASTERY_PARTIAL + " THEN 70 "
                + "WHEN " + WrongQuestion.MASTERY_BASIC + " THEN 30 "
                + "ELSE 0 END), 0) AS score_sum "
                + "FROM (SELECT DISTINCT q._id, q.mastery FROM " + TABLE + " q "
                + "JOIN " + TABLE_QUESTION_KNOWLEDGE + " qk ON qk.question_id = q._id "
                + "WHERE qk.knowledge_point_id IN (" + placeholders + "))";
        try (Cursor cursor = getReadableDatabase().rawQuery(sql, args)) {
            if (cursor.moveToFirst()) {
                return new Aggregate(cursor.getInt(0), cursor.getInt(1), cursor.getInt(2));
            }
        }
        return new Aggregate(0, 0, 0);
    }

    /**
     * 重命名知识点。
     *
     * @return {@link #RENAME_OK}、{@link #RENAME_NOT_FOUND} 或 {@link #RENAME_DUPLICATE}
     */
    public int renameKnowledgePoint(long id, @NonNull String newName) {
        String trimmed = newName.trim();
        if (trimmed.isEmpty()) {
            return RENAME_NOT_FOUND;
        }

        SQLiteDatabase db = getWritableDatabase();
        String subject = null;
        try (Cursor cursor = db.query(TABLE_KNOWLEDGE, new String[]{"subject"},
                "_id = ?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                subject = cursor.getString(0);
            }
        }
        if (subject == null) {
            return RENAME_NOT_FOUND;
        }

        long duplicate = findKnowledgePointId(db, subject, trimmed);
        if (duplicate > 0 && duplicate != id) {
            return RENAME_DUPLICATE;
        }

        ContentValues values = new ContentValues();
        values.put("name", trimmed);
        values.put("updated_at", System.currentTimeMillis());
        int rows = db.update(TABLE_KNOWLEDGE, values,
                "_id = ?", new String[]{String.valueOf(id)});
        return rows > 0 ? RENAME_OK : RENAME_NOT_FOUND;
    }

    /**
     * 把 source 知识点下的错题全部转到 target，再删除 source。
     * 同时维护 question_knowledge 和 wrong_questions.knowledge_point_id 主缓存。
     */
    public boolean mergeKnowledgePoints(long sourceId, long targetId) {
        if (sourceId <= 0 || targetId <= 0 || sourceId == targetId) {
            return false;
        }

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            List<Long> affectedQuestions = new ArrayList<>();
            try (Cursor cursor = db.rawQuery(
                    "SELECT DISTINCT question_id FROM " + TABLE_QUESTION_KNOWLEDGE
                            + " WHERE knowledge_point_id = ?",
                    new String[]{String.valueOf(sourceId)})) {
                while (cursor.moveToNext()) {
                    affectedQuestions.add(cursor.getLong(0));
                }
            }

            db.execSQL("INSERT OR IGNORE INTO " + TABLE_QUESTION_KNOWLEDGE
                            + " (question_id, knowledge_point_id, is_primary, source, confidence) "
                            + "SELECT question_id, ?, is_primary, source, confidence FROM "
                            + TABLE_QUESTION_KNOWLEDGE + " WHERE knowledge_point_id = ?",
                    new Object[]{targetId, sourceId});
            db.delete(TABLE_QUESTION_KNOWLEDGE, "knowledge_point_id = ?",
                    new String[]{String.valueOf(sourceId)});

            ContentValues move = new ContentValues();
            move.put("knowledge_point_id", targetId);
            db.update(TABLE, move, "knowledge_point_id = ?",
                    new String[]{String.valueOf(sourceId)});

            for (long questionId : affectedQuestions) {
                normalizePrimary(db, questionId, targetId);
            }

            // 层级处理：source 的子节点改挂到 target；target 本身有父节点时，子节点转为未分组，
            // 避免出现三层链。
            long targetParent = parentIdOf(db, targetId);
            if (targetParent > 0) {
                db.execSQL("UPDATE " + TABLE_KNOWLEDGE
                                + " SET parent_id = NULL WHERE parent_id = ?",
                        new Object[]{sourceId});
            } else {
                db.execSQL("UPDATE " + TABLE_KNOWLEDGE
                                + " SET parent_id = ? WHERE parent_id = ?",
                        new Object[]{targetId, sourceId});
            }

            int rows = db.delete(TABLE_KNOWLEDGE, "_id = ?",
                    new String[]{String.valueOf(sourceId)});

            ContentValues touch = new ContentValues();
            touch.put("updated_at", System.currentTimeMillis());
            db.update(TABLE_KNOWLEDGE, touch, "_id = ?",
                    new String[]{String.valueOf(targetId)});

            db.setTransactionSuccessful();
            return rows > 0;
        } finally {
            db.endTransaction();
        }
    }

    /** 读取知识点的 parent_id；不存在或没有父节点时返回 0。 */
    private static long parentIdOf(SQLiteDatabase db, long id) {
        try (Cursor cursor = db.query(TABLE_KNOWLEDGE, new String[]{"parent_id"},
                "_id = ?", new String[]{String.valueOf(id)}, null, null, null)) {
            if (cursor.moveToFirst()) {
                int index = cursor.getColumnIndexOrThrow("parent_id");
                return cursor.isNull(index) ? 0L : cursor.getLong(index);
            }
        }
        return 0L;
    }

    /** 保证一道题有且只有一条主链接，并同步旧的主知识点缓存。 */
    private static void normalizePrimary(SQLiteDatabase db, long questionId,
                                         long preferredKnowledgeId) {
        db.execSQL("UPDATE " + TABLE_QUESTION_KNOWLEDGE
                        + " SET is_primary = 0 WHERE question_id = ?",
                new Object[]{questionId});
        db.execSQL("UPDATE " + TABLE_QUESTION_KNOWLEDGE
                        + " SET is_primary = 1 WHERE question_id = ? AND knowledge_point_id = ("
                        + "SELECT knowledge_point_id FROM " + TABLE_QUESTION_KNOWLEDGE
                        + " WHERE question_id = ? "
                        + "ORDER BY (knowledge_point_id = ?) DESC, knowledge_point_id LIMIT 1)",
                new Object[]{questionId, questionId, preferredKnowledgeId});
        db.execSQL("UPDATE " + TABLE + " SET knowledge_point_id = ("
                        + "SELECT knowledge_point_id FROM " + TABLE_QUESTION_KNOWLEDGE
                        + " WHERE question_id = ? AND is_primary = 1 LIMIT 1) WHERE _id = ?",
                new Object[]{questionId, questionId});
    }

    /**
     * 删除知识点：删掉关联，但保留错题；如果错题还有别的知识点，重新选一个主知识点。
     */
    public boolean deleteKnowledgePoint(long id) {
        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            List<Long> affectedQuestions = new ArrayList<>();
            try (Cursor cursor = db.rawQuery(
                    "SELECT DISTINCT question_id FROM " + TABLE_QUESTION_KNOWLEDGE
                            + " WHERE knowledge_point_id = ?",
                    new String[]{String.valueOf(id)})) {
                while (cursor.moveToNext()) {
                    affectedQuestions.add(cursor.getLong(0));
                }
            }

            ContentValues values = new ContentValues();
            values.putNull("knowledge_point_id");
            db.update(TABLE, values, "knowledge_point_id = ?",
                    new String[]{String.valueOf(id)});
            db.delete(TABLE_QUESTION_KNOWLEDGE, "knowledge_point_id = ?",
                    new String[]{String.valueOf(id)});
            // 被删节点的子节点回到“未分组”，不随父节点一起消失
            db.execSQL("UPDATE " + TABLE_KNOWLEDGE
                            + " SET parent_id = NULL WHERE parent_id = ?",
                    new Object[]{id});
            int rows = db.delete(TABLE_KNOWLEDGE, "_id = ?",
                    new String[]{String.valueOf(id)});

            for (long questionId : affectedQuestions) {
                normalizePrimary(db, questionId, 0);
            }

            db.setTransactionSuccessful();
            return rows > 0;
        } finally {
            db.endTransaction();
        }
    }

    /** 查询一道错题的全部知识点链接（含主知识点和名称）。 */
    @NonNull
    public List<KnowledgePointLink> getKnowledgePointsForQuestion(long questionId) {
        List<KnowledgePointLink> links = new ArrayList<>();
        String sql = "SELECT kp._id, kp.name, kp.subject, qk.is_primary, "
                + "qk.source, qk.confidence "
                + "FROM " + TABLE_QUESTION_KNOWLEDGE + " qk "
                + "JOIN " + TABLE_KNOWLEDGE + " kp ON kp._id = qk.knowledge_point_id "
                + "WHERE qk.question_id = ? "
                + "ORDER BY qk.is_primary DESC, kp.name";
        try (Cursor cursor = getReadableDatabase().rawQuery(
                sql, new String[]{String.valueOf(questionId)})) {
            while (cursor.moveToNext()) {
                links.add(new KnowledgePointLink(
                        cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                        cursor.getString(cursor.getColumnIndexOrThrow("name")),
                        cursor.getString(cursor.getColumnIndexOrThrow("subject")),
                        cursor.getInt(cursor.getColumnIndexOrThrow("is_primary")) == 1,
                        cursor.getInt(cursor.getColumnIndexOrThrow("source")),
                        cursor.getFloat(cursor.getColumnIndexOrThrow("confidence"))));
            }
        }
        return links;
    }

    /** 某个学科下所有知识点，用于确认页选择和 AI 候选列表（带父节点信息）。 */
    @NonNull
    public List<KnowledgePointLink> getKnowledgePointLinks(@NonNull String subject) {
        List<KnowledgePointLink> links = new ArrayList<>();
        String sql = "SELECT kp._id, kp.name, kp.subject, kp.parent_id, p.name AS parent_name "
                + "FROM " + TABLE_KNOWLEDGE + " kp "
                + "LEFT JOIN " + TABLE_KNOWLEDGE + " p ON p._id = kp.parent_id "
                + "WHERE kp.subject = ? ORDER BY kp.name";
        try (Cursor cursor = getReadableDatabase().rawQuery(
                sql, new String[]{subject})) {
            while (cursor.moveToNext()) {
                int parentIndex = cursor.getColumnIndexOrThrow("parent_id");
                long parentId = cursor.isNull(parentIndex) ? 0L : cursor.getLong(parentIndex);
                String parentName = cursor.getString(cursor.getColumnIndexOrThrow("parent_name"));
                links.add(new KnowledgePointLink(
                        cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                        cursor.getString(cursor.getColumnIndexOrThrow("name")),
                        cursor.getString(cursor.getColumnIndexOrThrow("subject")),
                        false,
                        KnowledgePointLink.SOURCE_USER,
                        1.0f,
                        parentId,
                        parentName));
            }
        }
        return links;
    }

    /** 某个学科下已有知识点的名称与父节点，用于提示“父节点：xxx”。 */
    @NonNull
    public List<KnowledgePointLink> getKnowledgePointLinks() {
        List<KnowledgePointLink> links = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().rawQuery(
                "SELECT kp._id, kp.name, kp.subject, kp.parent_id, p.name AS parent_name "
                        + "FROM " + TABLE_KNOWLEDGE + " kp "
                        + "LEFT JOIN " + TABLE_KNOWLEDGE + " p ON p._id = kp.parent_id "
                        + "ORDER BY kp.subject, kp.name", null)) {
            while (cursor.moveToNext()) {
                int parentIndex = cursor.getColumnIndexOrThrow("parent_id");
                long parentId = cursor.isNull(parentIndex) ? 0L : cursor.getLong(parentIndex);
                String parentName = cursor.getString(cursor.getColumnIndexOrThrow("parent_name"));
                links.add(new KnowledgePointLink(
                        cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                        cursor.getString(cursor.getColumnIndexOrThrow("name")),
                        cursor.getString(cursor.getColumnIndexOrThrow("subject")),
                        false,
                        KnowledgePointLink.SOURCE_USER,
                        1.0f,
                        parentId,
                        parentName));
            }
        }
        return links;
    }

    /** 某个学科下所有知识点名称，传给第二步归类。 */
    @NonNull
    public List<String> getKnowledgePointNames(@NonNull String subject) {
        List<String> names = new ArrayList<>();
        for (KnowledgePointLink link : getKnowledgePointLinks(subject)) {
            names.add(link.name);
        }
        return names;
    }

    /** 某个学科下已有知识点的层级：知识点名称 → 父知识点名称（顶级节点不在表中）。 */
    @NonNull
    public Map<String, String> getKnowledgePointParents(@NonNull String subject) {
        Map<String, String> parents = new LinkedHashMap<>();
        for (KnowledgePointLink link : getKnowledgePointLinks(subject)) {
            if (link.parentId > 0 && !link.parentName.isEmpty()) {
                parents.put(link.name, link.parentName);
            }
        }
        return parents;
    }

    /** 某个学科下可选的父知识点（顶级节点），按名称排序。 */
    @NonNull
    public List<KnowledgePointLink> getTopLevelKnowledgePointLinks(@NonNull String subject) {
        List<KnowledgePointLink> result = new ArrayList<>();
        for (KnowledgePointLink link : getKnowledgePointLinks(subject)) {
            if (link.parentId <= 0) {
                result.add(link);
            }
        }
        return result;
    }

    // ---------------- 拍照草稿 ----------------

    /** 新建草稿，返回草稿主键。 */
    public long saveDraft(@NonNull QuestionDraft draft) {
        long now = System.currentTimeMillis();
        ContentValues values = new ContentValues();
        values.put("image_path", safe(draft.imagePath));
        values.put("subject", safe(draft.subject));
        values.put("question_text", safe(draft.questionText));
        values.put("wrong_answer", safe(draft.wrongAnswer));
        values.put("correct_answer", safe(draft.correctAnswer));
        values.put("explanation", safe(draft.explanation));
        values.put("status", draft.status);
        values.put("ai_error", safe(draft.aiError));
        values.put("review_state", GSON.toJson(draft.review));
        values.put("created_at", draft.createdAt > 0 ? draft.createdAt : now);
        values.put("updated_at", now);
        long id = getWritableDatabase().insert(TABLE_DRAFT, null, values);
        draft.id = id;
        return id;
    }

    /** 更新草稿内容与状态。 */
    public boolean updateDraft(@NonNull QuestionDraft draft) {
        ContentValues values = new ContentValues();
        values.put("subject", safe(draft.subject));
        values.put("question_text", safe(draft.questionText));
        values.put("wrong_answer", safe(draft.wrongAnswer));
        values.put("correct_answer", safe(draft.correctAnswer));
        values.put("explanation", safe(draft.explanation));
        values.put("status", draft.status);
        values.put("ai_error", safe(draft.aiError));
        values.put("review_state", GSON.toJson(draft.review));
        values.put("updated_at", System.currentTimeMillis());
        return getWritableDatabase().update(TABLE_DRAFT, values,
                "_id = ?", new String[]{String.valueOf(draft.id)}) > 0;
    }

    /** 只更新状态和错误信息。 */
    public boolean updateDraftStatus(long id, int status, @Nullable String error) {
        ContentValues values = new ContentValues();
        values.put("status", status);
        values.put("ai_error", safe(error));
        values.put("updated_at", System.currentTimeMillis());
        return getWritableDatabase().update(TABLE_DRAFT, values,
                "_id = ?", new String[]{String.valueOf(id)}) > 0;
    }

    @Nullable
    public QuestionDraft getDraft(long id) {
        return queryDraft(getReadableDatabase(), id);
    }

    @Nullable
    private static QuestionDraft queryDraft(SQLiteDatabase db, long id) {
        try (Cursor cursor = db.query(TABLE_DRAFT, null, "_id = ?",
                new String[]{String.valueOf(id)}, null, null, null)) {
            return cursor.moveToFirst() ? readDraft(cursor) : null;
        }
    }

    @NonNull
    public List<QuestionDraft> getDrafts() {
        List<QuestionDraft> drafts = new ArrayList<>();
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_DRAFT, null, null, null, null, null, "updated_at DESC")) {
            while (cursor.moveToNext()) {
                drafts.add(readDraft(cursor));
            }
        }
        return drafts;
    }

    @Nullable
    public QuestionDraft getLatestDraft() {
        try (Cursor cursor = getReadableDatabase().query(
                TABLE_DRAFT, null, null, null, null, null,
                "updated_at DESC", "1")) {
            return cursor.moveToFirst() ? readDraft(cursor) : null;
        }
    }

    public int countDrafts() {
        return count(getReadableDatabase(),
                "SELECT COUNT(*) FROM " + TABLE_DRAFT, null);
    }

    public boolean deleteDraft(long id) {
        return getWritableDatabase().delete(TABLE_DRAFT, "_id = ?",
                new String[]{String.valueOf(id)}) > 0;
    }

    private static QuestionDraft readDraft(@NonNull Cursor cursor) {
        QuestionDraft draft = new QuestionDraft(
                cursor.getLong(cursor.getColumnIndexOrThrow("_id")),
                cursor.getString(cursor.getColumnIndexOrThrow("image_path")),
                cursor.getString(cursor.getColumnIndexOrThrow("subject")),
                cursor.getString(cursor.getColumnIndexOrThrow("question_text")),
                cursor.getString(cursor.getColumnIndexOrThrow("wrong_answer")),
                cursor.getString(cursor.getColumnIndexOrThrow("correct_answer")),
                cursor.getString(cursor.getColumnIndexOrThrow("explanation")),
                cursor.getInt(cursor.getColumnIndexOrThrow("status")),
                cursor.getString(cursor.getColumnIndexOrThrow("ai_error")),
                cursor.getLong(cursor.getColumnIndexOrThrow("created_at")),
                cursor.getLong(cursor.getColumnIndexOrThrow("updated_at")));
        String json = cursor.getString(cursor.getColumnIndexOrThrow("review_state"));
        try {
            QuestionDraft.ReviewState state = GSON.fromJson(json, QuestionDraft.ReviewState.class);
            if (state != null && state.selected != null && state.suggestions != null) {
                draft.review = state;
            }
        } catch (JsonParseException invalid) {
            // 保留原有题干、图片和答案，允许用户重新归类。
        }
        return draft;
    }

    /**
     * 把草稿转成正式错题：错题 + 多知识点关联 + 主知识点缓存，最后删除草稿。
     * 任意一步失败都会回滚，草稿和图片保留。
     */
    public long saveQuestionFromDraft(long draftId, @NonNull ReviewForm form) {
        if (!form.isValid()) {
            return -1L;
        }

        SQLiteDatabase db = getWritableDatabase();
        db.beginTransaction();
        try {
            QuestionDraft draft = queryDraft(db, draftId);
            if (draft == null) {
                return -1L;
            }

            long now = System.currentTimeMillis();
            ContentValues values = new ContentValues();
            values.put("subject", form.subject);
            values.put("content", form.content.trim());
            values.putNull("knowledge_point_id");
            values.put("image_path", safe(draft.imagePath));
            values.put("wrong_answer", safe(form.wrongAnswer));
            values.put("correct_answer", safe(form.correctAnswer));
            values.put("explanation", safe(form.explanation));
            values.put("ocr_text", safe(form.ocrText));
            values.put("ai_status", form.aiStatus);
            values.put("ai_model", safe(form.aiModel));
            values.put("ai_confidence", form.aiConfidence);
            values.put("created_at", now);
            values.put("mastery", WrongQuestion.MASTERY_UNASSESSED);
            values.put("mastery_updated_at", 0L);

            long questionId = db.insert(TABLE, null, values);
            if (questionId <= 0) {
                return -1L;
            }

            List<KnowledgePointLink> links = form.knowledgePoints == null
                    ? Collections.emptyList() : form.knowledgePoints;
            Map<Long, KnowledgePointLink> resolved = new LinkedHashMap<>();
            long primaryId = 0;
            for (KnowledgePointLink link : links) {
                if (link == null) {
                    continue;
                }
                long pointId = resolveDraftPoint(db, form.subject, link);
                if (pointId <= 0) {
                    return -1L;
                }
                resolved.putIfAbsent(pointId, link);
                if (primaryId == 0 && link.primary) {
                    primaryId = pointId;
                }
            }
            if (primaryId == 0 && !resolved.isEmpty()) {
                primaryId = resolved.keySet().iterator().next();
            }
            for (Map.Entry<Long, KnowledgePointLink> entry : resolved.entrySet()) {
                KnowledgePointLink link = entry.getValue();
                if (!insertLink(db, questionId, entry.getKey(), entry.getKey() == primaryId,
                        link.source, link.confidence)) {
                    return -1L;
                }
            }

            ContentValues primary = new ContentValues();
            if (primaryId > 0) {
                primary.put("knowledge_point_id", primaryId);
            } else {
                primary.putNull("knowledge_point_id");
            }
            if (db.update(TABLE, primary, "_id = ?", new String[]{String.valueOf(questionId)}) != 1
                    || db.delete(TABLE_DRAFT, "_id = ?", new String[]{String.valueOf(draftId)}) != 1) {
                return -1L;
            }
            db.setTransactionSuccessful();
            return questionId;
        } finally {
            db.endTransaction();
        }
    }

    /** 在保存错题的同一事务中解析暂存节点，失败时由调用方回滚。 */
    private long resolveDraftPoint(SQLiteDatabase db, String subject, KnowledgePointLink link) {
        long id = link.knowledgePointId > 0 ? link.knowledgePointId
                : findOrCreateKnowledgePoint(db, subject, link.name);
        KnowledgePointLink current = getKnowledgePointLink(id);
        if (current == null || !subject.equals(current.subject)) {
            return -1;
        }
        if (link.parentName.isEmpty() || current.parentId > 0) {
            return id;
        }
        long parentId = link.parentId > 0 ? link.parentId
                : findOrCreateKnowledgePoint(db, subject, link.parentName);
        if (parentId <= 0 || setKnowledgePointParent(id, parentId) != PARENT_OK) {
            return -1;
        }
        return id;
    }

    private static boolean insertLink(SQLiteDatabase db, long questionId,
                                   long knowledgePointId, boolean primary,
                                   int source, float confidence) {
        ContentValues values = new ContentValues();
        values.put("question_id", questionId);
        values.put("knowledge_point_id", knowledgePointId);
        values.put("is_primary", primary ? 1 : 0);
        values.put("source", source);
        values.put("confidence", confidence);
        return db.insertWithOnConflict(TABLE_QUESTION_KNOWLEDGE, null, values,
                SQLiteDatabase.CONFLICT_IGNORE) > 0;
    }

    /** 转义 LIKE 中的通配符，避免用户输入的 % 或 _ 被当成通配符。 */
    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\")
                .replace("%", "\\%")
                .replace("_", "\\_");
    }

    private static String safe(@Nullable String value) {
        return value == null ? "" : value;
    }

    /** 统计结果快照。 */
    public static class Stats {
        public final int total;
        public final int mastered;
        public final int partial;
        public final int basic;
        public final int none;
        public final int assessedToday;
        /** 知识图谱中的知识点数量。 */
        public final int knowledgePoints;

        Stats(int total, int mastered, int partial, int basic, int none,
              int assessedToday, int knowledgePoints) {
            this.total = total;
            this.mastered = mastered;
            this.partial = partial;
            this.basic = basic;
            this.none = none;
            this.assessedToday = assessedToday;
            this.knowledgePoints = knowledgePoints;
        }

        /** 已标记过掌握程度的题目数。 */
        public int assessed() {
            return mastered + partial + basic + none;
        }

        /** 尚未标记掌握程度的题目数。 */
        public int unassessed() {
            return Math.max(0, total - assessed());
        }

        /** 尚未完全掌握的题目数（包含未评估）。 */
        public int notMastered() {
            return Math.max(0, total - mastered);
        }

        /**
         * 综合巩固进度：按每道题的掌握程度加权后取平均。
         * 完全掌握 100%、略有不懂 70%、基本不懂 30%、完全不懂 / 未评估 0%。
         */
        public int progressPercent() {
            if (total == 0) {
                return 0;
            }
            int points = mastered * WrongQuestion.masteryScore(WrongQuestion.MASTERY_FULL)
                    + partial * WrongQuestion.masteryScore(WrongQuestion.MASTERY_PARTIAL)
                    + basic * WrongQuestion.masteryScore(WrongQuestion.MASTERY_BASIC);
            return Math.round(points / (float) total);
        }
    }
}