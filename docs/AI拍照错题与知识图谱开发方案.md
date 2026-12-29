# AI 拍照错题与知识图谱开发方案

> 项目：AI 错题图谱本  
> 版本：v1.0  
> 日期：2026-12-21  
> 状态：方案已确认，待开发  
> 用途：后续开发、重构和 AI 会话继续时的唯一方案基线。改动方案时先更新本文档。

---

## 0. 一句话目标

把现在的“文字错题本 + 知识点卡片图谱”，升级成：

**拍照/选图 → 手动裁剪 → 通义千问 VL 识别文字 → 用户确认 → 再按已有知识点归类 → 用户确认 1~3 个知识点 → 保存 → 层级知识图谱（后续关系图）**。

核心原则：

1. **AI 只做建议，永远不自动入库。**
2. **API Key 只放本地代理，绝不进 APK。**
3. **先把数据链路做干净，再画关系图。**
4. **保留现有文字录入、错题本、四档掌握程度、卡片图谱等已上线功能。**

---

## 1. 当前代码基线

### 1.1 技术栈

- Android 原生 Java 11，`minSdk 28`，`compileSdk/targetSdk 37`。
- Material 3，固定 iOS 浅色视觉。
- 无网络层、无图片加载库、无相机/裁剪。
- 本地存储：SQLite（业务数据）+ SharedPreferences（偏好/草稿）+ 文件（缓存）。

### 1.2 现有数据库 v3

```sql
knowledge_points(
  _id        INTEGER PRIMARY KEY AUTOINCREMENT,
  name       TEXT NOT NULL,
  subject    TEXT NOT NULL,
  created_at INTEGER NOT NULL,
  updated_at INTEGER NOT NULL DEFAULT 0,
  UNIQUE(name, subject)
)

wrong_questions(
  _id                INTEGER PRIMARY KEY AUTOINCREMENT,
  subject            TEXT NOT NULL,
  content            TEXT NOT NULL,
  knowledge_point_id INTEGER,                 -- 外键，NULL 表示未归类
  created_at         INTEGER NOT NULL,
  mastery            INTEGER NOT NULL DEFAULT -1,
  mastery_updated_at INTEGER NOT NULL DEFAULT 0,
  FOREIGN KEY(knowledge_point_id)
      REFERENCES knowledge_points(_id) ON DELETE SET NULL
)
```

已实现：

- 文字录入错题；
- 错题本列表、四档掌握程度、综合巩固进度；
- 知识点图谱页：搜索、学科筛选、四种排序、新建/重命名/合并/删除；
- 首页统计、每日目标、学习提醒、专注计时；
- `WrongQuestionDatabase` v3 的 `onUpgrade` 迁移。

### 1.3 本次要补的缺口

| 缺口 | 影响 |
| --- | --- |
| 没有图片 | 无法拍照录题，题目只能手打 |
| 没有错误答案/正确答案/解析 | 错题本信息不完整 |
| 没有 AI | 知识点要用户手动填，重复节点多 |
| 一道题只能挂一个知识点 | 无法表达“二次函数 + 函数最值”这类交叉知识点 |
| 知识点没有父子层级 | 图谱只能平铺，不能形成“函数 → 二次函数”的结构 |
| 没有草稿表 | 拍照后退出、AI 失败会丢录入进度 |

---

## 2. 产品流程

```text
首页/错题本
  └─ 拍照录题
       ├─ 拍照（系统相机）
       └─ 从相册选择
            ↓
        手动裁剪（矩形框选）
            ↓
        保存本地草稿（图片 + 学科）
            ↓
   ┌──────── 第一步：识别文字 ────────┐
   │  POST /transcribe（Qwen-VL）      │
   │  返回：学科、题目、错误答案、      │
   │        正确答案、解析、置信度      │
   └──────────────┬────────────────────┘
                  ↓
        确认页 Step 1：用户修改文字/学科
                  ↓
   ┌──────── 第二步：归类 ────────────┐
   │  POST /classify（文本模型）       │
   │  输入：确认后的文字 + 该学科       │
   │        已有知识点列表              │
   │  返回：1~3 个知识点 + 父节点建议   │
   └──────────────┬────────────────────┘
                  ↓
        确认页 Step 2：接受/删除/换/新建知识点
                  ↓
        保存事务：错题 + 图片 + 多知识点 + AI 元数据
                  ↓
        层级列表 → 后续关系图
```

### 2.1 关键交互原则

- 图片先落盘，再调 AI；网络失败、退出页面、App 被杀都不丢草稿。
- 第一步的文字必须由用户确认，第二步才归类；OCR 错了不会污染知识点。
- 第二步只用文本模型，不用视觉模型，省成本。
- 知识点优先从已有节点里选；新建必须用户确认。
- 低置信度、模糊、缺答案等情况要显式提示，不静默猜测。
- 用户可以在设置里关闭 AI 上传；关闭后拍照仍可本地保存，手动填字段。

---

## 3. 已确认的产品决策

| 维度 | 结论 |
| --- | --- |
| AI 服务商 | 通义千问 VL（阿里云 DashScope） |
| 调用方式 | 本地小代理，Key 只放代理环境变量 |
| AI 流程 | 两步：先识别文字 → 用户确认 → 再归类 |
| 知识点数量 | 1~3 个，第一个为主知识点 |
| 知识点来源 | 优先已有；没有合适的才新建，用户确认 |
| 层级 | AI 建议父节点，用户确认 |
| 拍照 | 系统相机 + 手动矩形裁剪；默认上次学科，AI 可改 |
| 隐私 | 首次使用一次性同意 + 设置页可关 |
| 旧题 | 逐题 AI 建议，用户确认（新题流程跑通后做） |
| 图谱 | 先层级列表，数据干净后再上关系图 |
| 数据 | v4：图片/答案/解析/AI 字段 + 多对多关联表 |
| UI | 保留现有卡片图谱，新增拍照录入和确认页 |

### 3.1 暂不做

- 多页题目/整卷扫描（v1 只处理一张图一道题）。
- 自动写入 AI 结果（必须确认）。
- 云端账号、多端同步、云端备份。
- 力导向大图（等数据规范、节点数量稳定后再做）。
- 自动批改/自动判分（只提取答案和解析）。

---

## 4. 总体架构

```text
┌──────────────────────────── Android App (Java) ────────────────────────────┐
│  UI: Home / WrongBook / ReviewQuestion / CropPhoto / KnowledgeGraph       │
│  Repository: QuestionRepository（协调 DB、图片、AI）                       │
│  Media: ImageStore（拍照/相册/裁剪/压缩/缩略图/删除）                       │
│  AI: QuestionAnalyzer 接口                                                 │
│      ├─ HttpQuestionAnalyzer  ── OkHttp ──┐                                │
│      └─ FakeQuestionAnalyzer（离线/UI 调试）│                                │
│  DB: WrongQuestionDatabase v4（SQLite）     │                                │
└────────────────────────────────────────────┼───────────────────────────────┘
                                             │ HTTPS / 局域网 HTTP（调试）
                                             ▼
┌──────────────────────── 本地代理（Python FastAPI） ────────────────────────┐
│  POST /transcribe  ── 图片 ── Qwen-VL（视觉）                               │
│  POST /classify    ── 文字 + 已有知识点 ── 通义文本模型                     │
│  环境变量：DASHSCOPE_API_KEY；App Token；频率限制；不落盘图片              │
└────────────────────────────────────────────┬───────────────────────────────┘
                                             ▼
                                    阿里云 DashScope
```

### 4.1 为什么需要代理

- Android APK 里的任何 Key 都能被反编译；`BuildConfig` 也不安全。
- 代理可以统一做：模型切换、JSON 校验、重试、频率限制、日志脱敏。
- Android 端只依赖一个稳定的 HTTP 接口，不依赖具体模型 SDK。
- 课程演示可以本地跑；以后上线换成云函数即可。

### 4.2 为什么两步

- 第一步只负责“把图片变成可编辑文字”，用户确认后，第二步的输入是可信的。
- 第二步只需要文本模型，成本更低、速度更快。
- 知识点归类依赖“该学科已有知识点列表”，必须先确定学科。
- 出问题时容易定位：是 OCR 错，还是归类错。

---

## 5. 数据模型 v4

### 5.1 新增/调整字段

```sql
-- 错题表：图片、答案、AI 元数据
ALTER TABLE wrong_questions ADD COLUMN image_path TEXT NOT NULL DEFAULT '';
ALTER TABLE wrong_questions ADD COLUMN wrong_answer TEXT NOT NULL DEFAULT '';
ALTER TABLE wrong_questions ADD COLUMN correct_answer TEXT NOT NULL DEFAULT '';
ALTER TABLE wrong_questions ADD COLUMN explanation TEXT NOT NULL DEFAULT '';
ALTER TABLE wrong_questions ADD COLUMN ocr_text TEXT NOT NULL DEFAULT '';
ALTER TABLE wrong_questions ADD COLUMN ai_status INTEGER NOT NULL DEFAULT 0;
ALTER TABLE wrong_questions ADD COLUMN ai_model TEXT NOT NULL DEFAULT '';
ALTER TABLE wrong_questions ADD COLUMN ai_confidence REAL NOT NULL DEFAULT 0;

-- 知识点表：父子层级与说明
ALTER TABLE knowledge_points ADD COLUMN parent_id INTEGER;
ALTER TABLE knowledge_points ADD COLUMN description TEXT NOT NULL DEFAULT '';
```

> SQLite 的 `ALTER TABLE ADD COLUMN` 不适合加自引用外键；`parent_id` 的合法性先在
> Repository 层校验（父节点存在、不能指向自己、不能成环）。如果以后需要数据库级
> 外键，再单独重建 `knowledge_points` 表。

### 5.2 多对多关联表

```sql
CREATE TABLE question_knowledge (
  question_id        INTEGER NOT NULL,
  knowledge_point_id INTEGER NOT NULL,
  is_primary         INTEGER NOT NULL DEFAULT 0,  -- 1 = 主知识点，用于列表展示
  source             INTEGER NOT NULL DEFAULT 0,  -- 0 = 用户，1 = AI
  confidence         REAL    NOT NULL DEFAULT 1.0,
  PRIMARY KEY (question_id, knowledge_point_id),
  FOREIGN KEY (question_id)
      REFERENCES wrong_questions(_id) ON DELETE CASCADE,
  FOREIGN KEY (knowledge_point_id)
      REFERENCES knowledge_points(_id) ON DELETE CASCADE
);

CREATE INDEX idx_question_knowledge_kp
    ON question_knowledge(knowledge_point_id);
CREATE INDEX idx_wrong_questions_ai_status
    ON wrong_questions(ai_status);
CREATE INDEX idx_knowledge_points_parent
    ON knowledge_points(parent_id);
```

### 5.3 草稿表

```sql
CREATE TABLE question_drafts (
  _id             INTEGER PRIMARY KEY AUTOINCREMENT,
  image_path      TEXT NOT NULL,
  subject         TEXT NOT NULL,
  question_text   TEXT NOT NULL DEFAULT '',
  wrong_answer    TEXT NOT NULL DEFAULT '',
  correct_answer  TEXT NOT NULL DEFAULT '',
  explanation     TEXT NOT NULL DEFAULT '',
  status          INTEGER NOT NULL DEFAULT 0,
  ai_error        TEXT NOT NULL DEFAULT '',
  created_at      INTEGER NOT NULL,
  updated_at      INTEGER NOT NULL
);
```

### 5.4 迁移 v3 → v4

1. 给 `wrong_questions` 加图片/答案/AI 字段。
2. 给 `knowledge_points` 加 `parent_id`、`description`。
3. 建 `question_knowledge`、`question_drafts` 和索引。
4. 把现有单知识点关系复制成主链接：

```sql
INSERT INTO question_knowledge
    (question_id, knowledge_point_id, is_primary, source, confidence)
SELECT _id, knowledge_point_id, 1, 0, 1.0
FROM wrong_questions
WHERE knowledge_point_id IS NOT NULL;
```

5. 过渡期保留 `wrong_questions.knowledge_point_id` 作为“主知识点缓存”：
   - 新保存时同步写入第一条链接的知识点 id；
   - 列表/详情优先读 `question_knowledge`；
   - 所有页面迁移完后再删除该列。

### 5.5 状态枚举

```java
/** question_drafts.status */
public static final int DRAFT_CAPTURED    = 0; // 已拍照，待识别
public static final int DRAFT_TRANSCRIBING = 1; // 识别中
public static final int DRAFT_TRANSCRIBED  = 2; // 文字已识别，待确认
public static final int DRAFT_CLASSIFYING  = 3; // 归类中
public static final int DRAFT_SUGGESTED    = 4; // 已给出归类建议，待确认
public static final int DRAFT_FAILED       = 5; // 识别/归类失败，可重试

/** wrong_questions.ai_status */
public static final int AI_NONE         = 0; // 未经过 AI（旧题/手填）
public static final int AI_DONE         = 1; // AI 结果已由用户确认保存
public static final int AI_FAILED_MANUAL = 2; // AI 失败，用户手动保存

/** question_knowledge.source */
public static final int SOURCE_USER = 0;
public static final int SOURCE_AI   = 1;
```

### 5.6 Repository 需要的方法

```java
// 草稿
long saveDraft(QuestionDraft draft);
void updateDraftTranscription(long draftId, TranscribeResult result);
void updateDraftSuggestions(long draftId, ClassifyResult result);
QuestionDraft getDraft(long draftId);
List<QuestionDraft> getDrafts();
void deleteDraft(long draftId);
int countDrafts();

// 保存
long saveQuestionFromDraft(long draftId, ReviewForm form); // 事务
void replaceQuestionLinks(long questionId, List<KnowledgePointLink> links);
List<KnowledgePoint> getKnowledgePointsForQuestion(long questionId);

// 图谱统计改为读 question_knowledge
List<KnowledgePoint> getKnowledgePoints(String subject, String keyword, int sortMode);
```

`saveQuestionFromDraft` 的事务顺序：

1. 插入 `wrong_questions`（图片路径、文字、答案、解析、AI 元数据）；
2. 插入 `question_knowledge`（1~3 条，第一条 `is_primary=1`）；
3. 同步 `wrong_questions.knowledge_point_id = 主知识点 id`；
4. 删除 `question_drafts` 对应行；
5. `setTransactionSuccessful()`。

失败时整体回滚，草稿和图片仍然保留，用户可以重试。

### 5.7 数据一致性规则

- 删除错题：删除图片文件 + 关联表（外键级联）+ 错题行。
- 删除知识点：关联表级联删除；错题保留，主知识点缓存置 NULL。
- 合并知识点：先把 source 的关联 `INSERT OR IGNORE` 到 target，再删 source；
  主知识点缓存同步更新。
- 重命名知识点：只改名称，关联表不动。
- 图片路径只存相对路径（如 `question_images/q_1730000000000.jpg`），不存绝对路径。
- 知识点名称在同一学科内保持唯一（沿用 `UNIQUE(name, subject)`）；`parent_id`
  只是层级属性，不参与唯一性。

---

## 6. 图片链路

### 6.1 拍照/选图

| 能力 | 方案 |
| --- | --- |
| 拍照 | `ActivityResultContracts.TakePicture` + `FileProvider`，调用系统相机，不申请 CAMERA 权限 |
| 相册 | `ActivityResultContracts.PickVisualMedia`（Photo Picker），不申请存储权限 |
| 裁剪 | 自绘 `CropPhotoActivity`：矩形框选 + 拖拽/缩放，不做透视校正 |
| 后续升级 | 需要自动找纸张边缘/透视校正时再上 CameraX + 文档检测 |

### 6.2 文件布局

```text
files/question_images/q_<timestamp>_<random>.jpg   // 原图/裁剪后的正式图
cache/question_thumbs/<hash>.jpg                   // 列表缩略图（可清理）
cache/camera_temp/<timestamp>.jpg                  // 相机临时文件（用完删除）
```

- 数据库存 `question_images/...` 相对路径。
- `ImageStore.resolve(relativePath)` 负责拼 `getFilesDir()`。
- 删除错题时调用 `ImageStore.delete(relativePath)`。
- 备份/导出时把 `question_images/` 一起打包（后续阶段）。

### 6.3 压缩与方向

- 用 `ExifInterface` 读取方向，先旋转再保存。
- 最长边压到 1600px，JPEG 85；缩略图 320px。
- `BitmapFactory.Options.inSampleSize` 先采样，避免大图 OOM。
- 图片超过 8MB 或不是 JPEG/PNG 时，代理直接拒绝。

### 6.4 FileProvider 与权限

```xml
<!-- AndroidManifest.xml -->
<uses-permission android:name="android.permission.INTERNET" />

<provider
    android:name="androidx.core.content.FileProvider"
    android:authorities="${applicationId}.fileprovider"
    android:exported="false"
    android:grantUriPermissions="true">
    <meta-data
        android:name="android.support.FILE_PROVIDER_PATHS"
        android:resource="@xml/file_paths" />
</provider>
```

```xml
<!-- res/xml/file_paths.xml -->
<paths>
    <cache-path name="camera_temp" path="camera_temp/" />
    <files-path name="question_images" path="question_images/" />
</paths>
```

- 调试期访问本地代理需要明文 HTTP：在 `src/debug/AndroidManifest.xml` 里加
  `android:usesCleartextTraffic="true"`，或使用 debug 专用 network security config。
  当前实现：`app/src/debug/res/xml/network_security_config.xml` 只对 `10.0.2.2`、
  `localhost`、`127.0.0.1` 放行明文；release 不合入 debug 清单。
- **Android 16+ 本地网络保护（实测踩坑）**：`targetSdk 36+` 的 App 访问 `10.0.2.2`
  或局域网私有地址，需要 `android.permission.ACCESS_LOCAL_NETWORK`（运行时权限，属于
  “附近设备”权限组）。未授权时连接会被系统静默丢弃，在 App 里表现为连接超时。
  当前实现：debug 清单声明该权限，`ReviewQuestionActivity` 在调用 AI 前运行时申请；
  release 使用 HTTPS 公网地址，不需要此权限。
- `AI_BASE_URL` / `AI_APP_TOKEN`：写在 `local.properties`（不提交），由 `app/build.gradle`
  注入 `BuildConfig`；debug 默认 `http://10.0.2.2:8000`，release 只读取 `AI_RELEASE_BASE_URL` /
  `AI_RELEASE_APP_TOKEN`，默认空（不启用 AI，退回手动填写）。

---

## 7. AI 两步接口

### 7.1 代理接口总览

| 接口 | 输入 | 输出 | 模型 |
| --- | --- | --- | --- |
| `GET/POST /health` | 无（不鉴权） | 代理状态、`ai_configured`、两个模型名 | 无 |
| `POST /transcribe` | 图片、`subject_hint` | 学科、题目、错误答案、正确答案、解析、`needs_retake`、置信度、`model` | Qwen-VL（视觉，当前 `qwen3-vl-plus`） |
| `POST /classify` | 学科、确认后的文字、已有知识点列表 | 1~3 个知识点、父节点建议、置信度、是否新建、`model` | 通义文本模型（当前 `qwen-plus-latest`） |

统一响应包（响应头同时带 `X-Request-Id`）：

```json
{
  "ok": true,
  "data": {},
  "error": null,
  "request_id": "req_..."
}
```

失败：

```json
{
  "ok": false,
  "data": null,
  "error": {
    "code": "UPSTREAM_TIMEOUT",
    "message": "模型响应超时，请重试"
  },
  "request_id": "req_..."
}
```

错误码（完整表见 `server/README.md` 第 7 节）：`UNAUTHORIZED`(401)、`INVALID_REQUEST`(400)、
`IMAGE_TOO_LARGE`(413)、`UNSUPPORTED_MEDIA_TYPE`(415)、`RATE_LIMITED`(429)、`AI_NOT_CONFIGURED`(503)、
`UPSTREAM_TIMEOUT`(504)、`UPSTREAM_UNAVAILABLE`(502)、`UPSTREAM_AUTH`(502)、`UPSTREAM_RATE_LIMITED`(429)、
`UPSTREAM_BAD_REQUEST`(502)、`UPSTREAM_ERROR`(502)、`INVALID_MODEL_JSON`(502)、`SERVER_MISCONFIGURED`(500)、
`NOT_FOUND`(404)。`message` 为可直接展示给用户的中文文案。

### 7.2 `/transcribe`

请求：`multipart/form-data`

| 字段 | 类型 | 说明 |
| --- | --- | --- |
| `image` | file | JPEG/PNG，≤ 8MB |
| `subject_hint` | string | 默认上次学科，AI 可以纠正 |

响应 `data`：

```json
{
  "subject": "数学",
  "question_text": "已知二次函数 y = x² - 4x + 3，求其最小值。",
  "wrong_answer": "y = -1",
  "correct_answer": "y = -1（x = 2 时取得）",
  "explanation": "配方得 y = (x - 2)² - 1，所以最小值为 -1。",
  "needs_retake": false,
  "confidence": 0.92,
  "notes": "",
  "model": "qwen3-vl-plus"
}
```

> 实测（2026-12-28）：模型会把整页试卷里“最靠前”的一道题抽出来，LaTeX 公式、选项、手写答案都能提取；
> 图片模糊时返回 `needs_retake=true`、`confidence` 很低并在 `notes` 说明原因。

### 7.3 `/classify`

请求：

```json
{
  "subject": "数学",
  "question_text": "已知二次函数 y = x² - 4x + 3，求其最小值。",
  "wrong_answer": "y = -1",
  "correct_answer": "y = -1（x = 2 时取得）",
  "explanation": "配方得 y = (x - 2)² - 1。",
  "existing_knowledge_points": ["二次函数", "函数图像", "一元二次方程"]
}
```

响应 `data`：

```json
{
  "knowledge_points": [
    {
      "name": "二次函数",
      "parent": "函数",
      "confidence": 0.95,
      "is_new": false,
      "reason": "题目要求求二次函数的最值"
    },
    {
      "name": "配方法",
      "parent": "代数变形",
      "confidence": 0.78,
      "is_new": true,
      "reason": "解析中使用配方法求最值"
    }
  ],
  "difficulty": "中等",
  "model": "qwen-plus-latest"
}
```

规则：

- 1~3 个，按重要性排序，第一个为主知识点。
- `name` 必须优先与 `existing_knowledge_points` 逐字一致。
- 没有合适节点时才 `is_new=true`，由用户在确认页决定是否新建；`is_new` 以已有列表为准，由代理强制校正
  （模型说不是新建但列表里没有，也会改成 `true`）。
- `parent` 为空表示顶级知识点；AI 建议的父节点同样要用户确认。
- 不返回同义/近义重复名称；表述不同应映射到已有名称。
- 服务端限制：名称 ≤ 20 字、理由 ≤ 200 字、文本 ≤ 4000 字、置信度夹到 0~1；
  `difficulty` 只接受 简单/中等/困难，否则置空。

### 7.4 Prompt 约定

**第一步系统提示词：**

```text
你是“AI 错题图谱本”的错题识别助手。请只输出 JSON，不要 Markdown，不要解释。
从用户上传的题目图片中提取：
- subject：必须是 [数学, 物理, 英语, 语文, 化学, 生物, 其他] 之一
- question_text：完整题目，保留题号、选项、条件
- wrong_answer：图片中学生手写的作答内容，不论对错、原样提取；没有手写答案则空字符串
- correct_answer：根据题目推导出的正确答案（含选项字母）；无法确定则空字符串，不要编造
- explanation：2~4 句简短解析，直接写解题关键步骤和结论；不要讨论红笔批改痕迹，
  也不要写自己的犹豫过程；无法确定则空字符串
- needs_retake：图片模糊、遮挡、不是一道完整题目时为 true
- confidence：0~1 的小数
- notes：需要用户注意的地方（例如字迹不清、题目被裁掉）

数学公式用 LaTeX 行内格式 $...$。无法辨认的字用 □ 代替，不要猜。
如果图片中同时出现多道题目，只提取最靠前（最上方、同一行最左侧）的一道完整题目，
并在 notes 里写明“检测到多道题，只提取了第一道”；不要把不同题目的内容混在一起。
只输出 JSON 对象，字段名必须与上面完全一致。
```

**第二步系统提示词：**

```text
你是“AI 错题图谱本”的知识点归类助手。请只输出 JSON，不要 Markdown。
给定一道错题和该学科已有知识点列表，选择 1~3 个最相关的知识点，
按重要性从高到低排序，第一个是主要知识点。

规则：
1. 优先使用已有知识点列表中的名称，必须逐字一致；
2. 只有确实没有合适节点时才新建，is_new=true；
3. 同一学科内不要返回同义或近义的重复名称；
4. 每个知识点给出 name、parent（没有则为空）、confidence、is_new、reason；
5. 不要返回与题目无关的知识点。
只输出 JSON 对象。
```

### 7.5 JSON 校验与重试

- 代理端先做 schema 校验：字段类型、学科枚举、知识点数量 1~3、置信度 0~1。
- 模型返回 Markdown 代码块时，先去掉 `json` 代码围栏再解析。
- 第一次解析失败：把错误信息追加到 prompt，重试一次。
- 第二次失败：返回 `INVALID_MODEL_JSON`，App 退回手动填写，不阻塞用户。
- 所有字段做长度限制：题目/答案/解析 ≤ 4000 字，知识点名称 ≤ 20 字。

### 7.6 模型配置

放在代理环境变量里，不写死在代码：

```bash
DASHSCOPE_API_KEY=...
APP_TOKEN=...
TRANSCRIBE_MODEL=qwen3-vl-plus
CLASSIFY_MODEL=qwen-plus-latest
PORT=8000
```

- 具体模型版本以 DashScope 控制台当前可用为准。2026-12-28 实测本账号的模型列表里没有
  `qwen-vl-max-latest`（返回 403 Access denied），可用的视觉模型是 `qwen3-vl-plus` 与
  `qwen-vl-ocr`，因此默认用 `qwen3-vl-plus`；换账号时先 `GET {base_url}/models` 确认。
- 第一步温度 0.1；第二步温度 0。
- 如果模型支持 JSON mode / 结构化输出，优先使用；否则用 prompt + 校验。实测 `qwen3-vl-plus`
  与 `qwen-plus-latest` 都支持 `response_format={"type":"json_object"}`；代理遇到 400 会自动
  退回不带 response_format 的调用（`USE_JSON_MODE` 可整体关闭）。

### 7.7 代理实现建议

```text
server/
  main.py          # FastAPI 路由、鉴权、限流、统一响应包、错误处理
  qwen_client.py   # DashScope 调用（OpenAI 兼容模式）、JSON 提取、非法输出重试一次
  prompts.py       # 两步系统提示词与用户消息模板
  schemas.py       # Pydantic 请求校验与模型返回规范化
  config.py        # 读取 .env / 环境变量（不依赖第三方库加载 .env）
  requirements.txt # fastapi、uvicorn、python-multipart、openai
  .env.example
  .gitignore       # 忽略 .env、.venv、__pycache__
  README.md        # 启动、配置、接口、错误码、隐私与日志说明
```

- `GET/POST /health` 用于检查代理是否在线（不鉴权，不暴露 Key）。
- 鉴权：请求头 `X-App-Token`，和 `.env` 里的 `APP_TOKEN` 比较（`secrets.compare_digest`）。
- 限流：按来源 IP 每小时滑动窗口，默认 30 次；课程演示的 `.env` 设为 200。
- 超时：`/transcribe` 单次调用 60 秒，`/classify` 30 秒；上游超时返回 504。非法 JSON 会把错误追加给
  模型重试一次（最坏耗时约 2 倍）。
- 模型调用走 `DASHSCOPE_BASE_URL`（DashScope OpenAI 兼容地址），图片以 base64 data URL 传给视觉模型；
  优先用 `response_format={"type":"json_object"}`，遇到 400 自动退回不带该参数的调用。
- 日志：只记录 `request_id`、路径、状态码、耗时、模型名、token 用量、错误码；**不记录图片和题目全文**。
- 图片只在内存中处理，不落盘、不写日志。
- 代理不做业务数据持久化；所有数据留在 App 本地。

### 7.8 本地运行

```bash
cd server
python -m venv .venv
.venv/Scripts/activate        # Windows
pip install -r requirements.txt
uvicorn main:app --host 0.0.0.0 --port 8000
```

- 2026-12-28 实测环境：本机 Python 3.14（fastapi 0.169、uvicorn 0.58、openai 3.40），未用 venv 直接装在
  本机 Python 里；`server/.env` 里填 `DASHSCOPE_API_KEY` 即可，`APP_TOKEN` 已与 `local.properties` 对齐。
- Windows 首次启动弹防火墙提示选“允许”；启动后 `curl http://127.0.0.1:8000/health` 应返回
  `"ai_configured": true`。
- 模拟器访问：`http://10.0.2.2:8000`（App 的 debug 默认值）
- 真机访问：`http://<电脑局域网IP>:8000`，手机和电脑同一 Wi-Fi；需把该 IP 加进
  `app/src/debug/res/xml/network_security_config.xml`，并把 `local.properties` 的 `AI_BASE_URL` 改成它。
- 正式版：部署到云函数/小服务器，换 HTTPS，填 `AI_RELEASE_BASE_URL` / `AI_RELEASE_APP_TOKEN`。

---

## 8. Android 端设计

### 8.1 新增类

```text
com.example.aiwrongquestionatlasbook
  data/
    QuestionDraft.java          // 草稿模型
    KnowledgePointLink.java     // question_knowledge 一行
    QuestionRepository.java     // DB + 图片 + AI 的协调层
  media/
    ImageStore.java             // 保存/读取/删除/缩略图
    ImageCompressor.java        // 采样、旋转、压缩
  ai/
    QuestionAnalyzer.java       // 接口
    HttpQuestionAnalyzer.java   // OkHttp 调代理
    FakeQuestionAnalyzer.java   // 假数据，UI 调试/离线演示
    AiModels.java               // TranscribeResult / ClassifyResult / KpSuggestion
    AiException.java            // code / message / retryable
  ui/
    CropPhotoActivity.java
    ReviewQuestionActivity.java
```

> 现有类仍在根包；新代码可以按上面的包组织，也可以先全部放根包，避免一次性大重构。
> 优先保证可编译、可测试。

### 8.2 `QuestionAnalyzer` 接口

```java
public interface QuestionAnalyzer {
    TranscribeResult transcribe(File image, String subjectHint) throws AiException;

    ClassifyResult classify(String subject,
                            String questionText,
                            String wrongAnswer,
                            String correctAnswer,
                            String explanation,
                            List<String> existingKnowledgePoints) throws AiException;
}
```

- `HttpQuestionAnalyzer`：OkHttp + Gson，`BuildConfig.AI_BASE_URL` + 请求头 `X-App-Token`；连接超时 10s，
  读超时 `/transcribe` 130s、`/classify` 70s（代理端单次 60s/30s，非法 JSON 会重试一次）。
- `FakeQuestionAnalyzer`：已于 2026-12-28 删除；`AnalyzerFactory` 在 `AI_BASE_URL` 为空时返回 null，
  确认页直接走手动填写。
- `AiException` 带 `code`、`message`、`retryable`；UI 根据 `retryable` 决定是否显示重试。
  `retryable=true`：`UPSTREAM_TIMEOUT`、`UPSTREAM_ERROR`、`UPSTREAM_UNAVAILABLE`、`UPSTREAM_RATE_LIMITED`、
  `RATE_LIMITED`、`INVALID_MODEL_JSON`、`INTERNAL_ERROR`、`TIMEOUT`、`NETWORK_ERROR`；
  `retryable=false`：`UNAUTHORIZED`、`AI_NOT_CONFIGURED`、`UPSTREAM_AUTH`、`UPSTREAM_BAD_REQUEST`、
  `INVALID_REQUEST`、`IMAGE_TOO_LARGE`、`UNSUPPORTED_MEDIA_TYPE` 等。
- Android 16+ 首次调用前，确认页先申请 `ACCESS_LOCAL_NETWORK`（见 13.3）；未授权时状态栏提示
  “未允许访问本地网络，AI 不可用……或手动填写”。
- 请求失败时会 `Log.w` 记录 URL 与异常（不含题目内容），便于排查。

### 8.3 页面与状态

| 页面 | 作用 |
| --- | --- |
| `HomeFragment` | 新增“拍照录题”入口；草稿箱入口/未完成提示 |
| `CropPhotoActivity` | 矩形裁剪；返回裁剪后的图片路径 |
| `ReviewQuestionActivity` | 两步确认：文字确认 → 知识点确认 → 保存 |
| `QuestionDetailActivity` | 显示原图、题目、答案、解析、知识点；可“重新识别” |
| `WrongBookFragment` | 卡片显示缩略图、主知识点、AI/草稿状态 |
| `KnowledgeGraphActivity` | 保留卡片图谱；后续加“图谱视图” |

**确认页 Step 1：**

- 顶部原图缩略图，可点开大图；`needs_retake` 时显示黄色提示和“重拍”。
- 学科 chips：默认上次学科；AI 返回不同学科时提示“AI 认为是物理，是否切换？”
- 题目、错误答案、正确答案、解析四个可编辑字段。
- 按钮：“重新识别”“下一步：归类”“仅保存（不归类）”。

**确认页 Step 2：**

- 显示 AI 建议的知识点 chips：已有/新建、置信度、父节点建议、理由。
- 用户可以：接受、删除、换一个已有知识点、新建知识点、设置父节点。
- “保存”时校验：至少一个知识点？允许零个，进“待归类”。
- 文字被修改后，旧建议标记为“已过期”，提示重新归类。

**草稿：**

- 拍照后立即插入 `question_drafts`，`status = DRAFT_CAPTURED`。
- App 被杀/退出后，从草稿箱恢复。
- 保存成功后删除草稿；图片路径转给正式错题。
- 失败时保留草稿，`status = DRAFT_FAILED` + `ai_error`，可重试。
- 建议增加“清理 7 天前的草稿和图片”，避免垃圾文件。

### 8.4 偏好设置

在 `AppPreferences` 增加（2026-12-28 已实现，实际 key 名）：

```java
ai_upload_consent   // 是否已看过并同意首次上传说明：hasAiUploadConsent / setAiUploadConsent
ai_upload_enabled   // 设置页“AI 识别”开关：setAiUploadEnabled
                    // isAiUploadEnabled() = hasAiUploadConsent() && enabled（默认 true）
```

- 第一次进入确认页时弹“AI 识别说明”：**同意并识别**（写 `consent=true`、`enabled=true` 后立即识别）；
  **暂不上传，手动填写**（不写 consent，直接进入手动模式，下次可再选）。
- 设置页增加“AI 识别 → 上传图片到云端识别”开关：打开即视为同意；关闭后确认页不调用
  `/transcribe`、`/classify`，状态栏提示“AI 上传已关闭（可在‘设置 → AI 识别’中开启），请手动填写”。
- 图片仍本地保存；用户手动填题目/答案/知识点。
- 设置页提供“清除所有图片与 AI 数据”的入口（后续）。

### 8.5 错误与离线

| 场景 | 处理 |
| --- | --- |
| 代理未启动/网络失败 | 草稿标记失败；提示“AI 服务不可用，可手动填写或稍后重试” |
| 模型超时 | 可重试；保留已识别的部分结果 |
| JSON 非法 | 代理重试一次；仍失败则退回手动 |
| 图片模糊 | `needs_retake=true`，提示重拍，但允许手动改 |
| 用户关闭 AI | 跳过两步，直接手动填写并保存 |
| App 被杀 | 草稿仍在，下次恢复 |
| 重复提交 | 保存按钮防抖；草稿保存后置为已保存 |

---

## 9. 知识点与图谱

### 9.1 归类规则

- 一道题 1~3 个知识点，第一个为主。
- 优先已有；新建必须用户确认。
- 同一学科内 `UNIQUE(name, subject)`，避免同名节点。
- AI 建议的父子层级只是建议，用户可在确认页修改。
- 近似重复（编辑距离/包含关系）在确认页提示“是否合并到已有节点”。
- 低置信度或没有合适节点：允许保存为“待归类”，不要强行塞一个。

### 9.2 层级

- `knowledge_points.parent_id` 表示父节点；建议最多两层（学科 → 父 → 子）。
- 顶级节点的 `parent_id` 为 NULL。
- 校验：父节点存在、不能指向自己、不能成环。
- 当前 `UNIQUE(name, subject)` 不允许同一学科同名节点；如果以后需要“同名不同父”，
  再改成 `UNIQUE(name, subject, parent_id)` 并处理 NULL 唯一性问题。

### 9.3 图谱演进

**阶段 1（先做）：层级列表**

- 按学科筛选；
- 学科下按父知识点分组，父节点下展示子节点；
- 每个节点显示错题数、已掌握数、进度、状态标签；
- 没有父节点的知识点归入“未分组”。

**阶段 2（后做）：关系图**

- 新的“图谱视图”开关，保留现有卡片列表作为默认；
- WebView + 本地 `echarts.min.js`（放 assets，不依赖 CDN）；
- 节点 = 知识点；大小 = 错题数；颜色 = 掌握进度；
- 边 = 父子关系；暂不画“共同出现”的边，避免毛线球；
- 点击节点 → 底部面板列出该知识点的错题；
- JS bridge 回传点击的节点 id；
- 节点过多时按学科分 Tab，一次只画一个学科。

> 不要在数据规范前做力导向大图。重复节点和错误归类会让图完全不可读。

### 9.4 旧题整理（后做）

- 入口：设置页/图谱页的“整理旧题”。
- 列表：`wrong_questions` 中 `ai_status = AI_NONE` 且有文字内容的题。
- 逐题调用 `/classify`（只用文字，不传图片）。
- 显示建议 → 用户接受/修改/跳过 → 更新 `question_knowledge`、`ai_status=AI_DONE`。
- 不自动批量写入；一次处理一题，可随时退出。
- 旧题没有图片/答案，不补图；只补知识点。

---

## 10. 开发阶段与验收

| 阶段 | 内容 | 验收标准 | 状态 |
| --- | --- | --- | --- |
| Phase 1 | v4 数据库 + 草稿表 + 图片存储 + FileProvider + 系统相机/相册 + 手动裁剪 + 确认页（假 AI） | 拍照/选图→裁剪→保存→重启图片还在；删除错题图片同步删除；v3 数据迁移不丢；假数据能填满确认页 | DONE（debug 假数据） |
| Phase 2 | 本地代理 + `/transcribe` + Qwen-VL + 第一步确认页 | 真实照片能返回题目/答案/解析；模糊图提示重拍；超时/失败可重试；Key 不在 APK | DONE（2026-12-28，模拟器） |
| Phase 3 | `/classify` + 知识点建议 + 多对多保存 + 主知识点缓存 | 1~3 个知识点可确认；优先已有；新建需确认；`question_knowledge` 正确写入；图谱统计正确 | DONE（2026-12-28，模拟器） |
| Phase 4 | 旧题逐题 AI 建议 + 用户确认 | 旧题可逐题归类；接受后图谱更新；不自动改题 | TODO |
| Phase 5 | 层级列表 + WebView ECharts 关系图 | 学科→父→子层级正确；节点可点击查看错题；关系图不画毛线球 | 层级列表已构建并在 Pixel_6 验证分组、折叠、改挂、合并；已验证建议暂存、恢复与确认写库，ECharts 关系图待开发 |
| Phase 6 | 评估、错误处理、备份/导出、隐私完善 | 20~30 张真实照片评估达标；图片可导出/恢复；隐私开关有效 | TODO |

> **2026-12-21 Phase 1 进展**
>
> - 已完成：v4 数据库与 v3→v4 迁移、`question_drafts`、`question_knowledge`、
>   FileProvider、系统相机、Photo Picker、手动裁剪、确认页两步 UI、详情页原图/答案、
>   首页拍照入口和草稿续录、删除题目同步删图。
> - 已验证：v3→v4 迁移（旧题和 Newton 链接保留）、相机→裁剪→演示识别→归类→保存→
>   详情显示原图、退出确认页后首页出现草稿续录、删除题目后图片文件删除、知识点
>   合并/删除后 `question_knowledge` 与主知识点缓存一致、`PRAGMA foreign_key_check` 为空。
> - 尚未验证：相册路径代码已实现，但模拟器 Photo Picker 没有可索引照片，未完成端到端
>   验证；相机路径已完整验证。旋转屏幕/进程被杀恢复草稿只做了代码层处理，未专项压测。
> - 当前 AI：debug 使用 `FakeQuestionAnalyzer`，演示文字带 `【演示识别】`，确认页禁止
>   直接保存；release 的 `AnalyzerFactory` 返回 null，直接回退手动填写，不写入假 AI 元数据。
>   Phase 2 接入真实代理后，必须按第 18 节移除/替换所有假数据。
> - `QuestionRepository` 暂未单独抽出，Phase 1 由 `WrongQuestionDatabase` 直接承担；
>   后续接 HTTP/代理时再抽 Repository，避免一次性大重构。
> - **当前模拟器状态（2026-12-21 收工）**：数据库 v4；保留原有 3 道题和 Newton 知识点；
>   `question_drafts` 为空；`files/question_images/` 为空；测试题、测试图片和 MediaStore
>   测试行已清理；最新 APK 已安装。`PRAGMA foreign_key_check` 为空。
> - **Phase 2 下一步**：
>   1. 建 `server/` 本地 FastAPI 代理，实现 `/transcribe`、`/classify`；
>   2. 新增 `HttpQuestionAnalyzer`，在 `AnalyzerFactory` 中替换 debug 假识别器；
>   3. 接真实通义千问 VL，跑通“拍照→识别→确认→归类→保存”；
>   4. 补首次隐私同意 + 设置页 AI 上传开关；
>   5. 用真实照片补测相册路径、旋转屏幕和进程被杀恢复；
>   6. 更新本节和第 18 节检查表。
> - **下次继续时先读**：本文档第 2、5、7、8、10、18 节；先跑
>   `./gradlew :app:assembleDebug` 确认基线可编译，再开始 Phase 2。
>
> **2026-12-28 Phase 2/3 进展**
>
> - 已完成 `server/` 本地代理（FastAPI）：`/health`、`/transcribe`、`/classify`；`X-App-Token`
>   鉴权、按来源每小时限流、统一响应包、JPEG/PNG 文件头校验与 8MB 限制、JSON mode + 非法输出
>   重试一次、模型超时 60s/30s 映射为 504/502；日志只记 `request_id`、耗时、模型名、token 用量、
>   错误码。启动与 curl 示例见 `server/README.md`。
> - 模型：`TRANSCRIBE_MODEL=qwen3-vl-plus`（本账号模型列表里没有 `qwen-vl-max-latest`，调用返回
>   403 Access denied），`CLASSIFY_MODEL=qwen-plus-latest`。提示词按实测补充：wrong_answer 原样
>   提取学生作答（不论对错）、correct_answer 由模型推导给出、explanation 只写简短解析、多道题只取
>   最靠前一道并在 notes 说明。
> - Android：新增 `HttpQuestionAnalyzer`（OkHttp + Gson），`AnalyzerFactory` 读取
>   `BuildConfig.AI_BASE_URL` 返回它（未配置返回 null → 手动填写）；`local.properties` 写入
>   `AI_BASE_URL` 与随机 `AI_APP_TOKEN`（与 `server/.env` 一致）；`app/build.gradle` 用
>   `buildConfigField` 注入，release 只读 `AI_RELEASE_BASE_URL` / `AI_RELEASE_APP_TOKEN`（默认空）。
> - 已按第 18 节移除 `FakeQuestionAnalyzer`、确认页“演示识别”提示条及相关判断；识别失败时把错误
>   写入草稿 `ai_error`。
> - 本地网络权限：Android 16+ 访问 `10.0.2.2` 需要 `ACCESS_LOCAL_NETWORK`（debug 清单声明 +
>   确认页运行时申请，系统弹窗文案为“查找、连接到附近设备”）。
> - 裁剪框最小尺寸 80dp → 48dp，整页试卷照片也能只框一道题。
> - 隐私：`AppPreferences` 新增 `ai_upload_consent` / `ai_upload_enabled`；首次进入确认页弹
>   “AI 识别说明”（同意并识别 / 暂不上传，手动填写）；设置页新增“AI 识别 → 上传图片到云端识别”
>   开关，关闭后确认页不调用 `/transcribe`、`/classify`，直接手动填写。
> - 已验证（模拟器 Pixel_6，真机照片经 `adb push` 到相册）：相册 Photo Picker 路径（补上 Phase 1
>   遗留验证）→ 裁剪 → `/transcribe`（约 5~10s）→ 确认页自动填字段 → `/classify`（约 2.5s）→ 选中
>   2 个知识点 → 保存事务 → 详情页（原图/答案/解析/多知识点）→ 图谱统计；整页多题裁剪只取第一道；
>   模糊图 `needs_retake=true`；关闭 AI 开关后无任何网络请求；首次同意弹窗与设置开关读写；识别
>   失败后草稿保留、可从首页“继续上次拍照录入”恢复。
> - 尚未验证：停掉代理/断网时确认页“无法连接 AI 代理”的界面提示（代码路径已有，周末复测）；
>   真机局域网 IP 访问（目前只跑模拟器 `10.0.2.2`）；旋转屏幕/进程被杀后第二步已选知识点
>   （草稿不存链接，已知限制）。
> - 当前模拟器数据（2026-12-28 收工）：6 道题（旧题 3 道，其中 `1＋1＝2`、`x＋2＝5` 待清理；AI 录入
>   3 道：数学 Q1、地理→其他 Q19、高数手写题），5 个知识点，0 个草稿，3 张图片。
> - 过程截图：`docs/screenshots/2026-12-28/`（18 张，按操作顺序命名：01 首页入口 → 06 识别完成 →
>   08 归类建议 → 12 错题详情 → 13 知识图谱 → 16 设置页开关 → 17 关闭 AI 后手动填写 → 18 高数手写题）。
> - 备份：`../AIWrongQuestionAtlasBook_backup_20261228_phase23/`（含 `server/` 与 `local.properties`，不含
>   `local_photos/`）；更早的 Phase 1 备份在 `../AIWrongQuestionAtlasBook_backup_20261228/`。
> - **下一步**：P2 层级图谱（`parent_id` 写入与分组展示）、清理旧测试题、停代理/断网复测、答辩彩排。
>
> **2026-12-29 P2 层级图谱进展（代码已写完，尚未编译验证）**
>
> - 已完成代码改动：
>   - `WrongQuestionDatabase`：新增 `addKnowledgePoint(name, subject, parentId)`、`setKnowledgePointParent`、
>     `getKnowledgePointLink`、`getTopLevelKnowledgePointLinks`、`getKnowledgePointParents`、
>     `getAggregateStats`（去重错题聚合）；合并/删除父知识点时子节点改挂 target 或回到未分组，不产生三层链；
>     校验父节点存在、同学科、不是自己、父节点本身是顶级节点、有子节点的知识点不能再设父节点。
>   - `KnowledgeHierarchy.java`（新增，纯 Java）：把扁平知识点整理成“学科 → 父 → 子”两层行列表，
>     支持搜索命中父节点展示全部子节点、只有未分组节点时不显示“未分组”标题、分组统计去重聚合。
>   - `KnowledgeGraphActivity` + `item_knowledge_group_header.xml` / `item_knowledge_subject_header.xml` /
>     `bg_group_header.xml`（新增）：分组标题行（名称、子节点数、错题数、已掌握数、进度、状态标签）、
>     子节点缩进卡片、父节点点击展开/收起（旋转屏幕保留）、父节点菜单（重命名/删除）、
>     知识点菜单新增“设置父知识点”、新建知识点可选父节点。
>   - `ReviewQuestionActivity` + `dialog_knowledge_edit.xml`：第二步归类时把 `existing_parents` 传给代理；
>     AI 建议 chip 显示建议的父节点；点击接受时按 AI 的 `parent` 写入 `parent_id`（父节点不存在则新建为顶级节点，
>     用户点击即视为确认）；已选 chip 显示“父 › 子”；手动新建知识点可选父节点；手动添加已有知识点带父节点信息。
>   - `QuestionAnalyzer` / `HttpQuestionAnalyzer`：`classify` 增加 `existingParents` 参数（旧签名保留默认方法）。
>   - `server/schemas.py` / `prompts.py`：`/classify` 请求新增可选 `existing_parents`（只保留属于已有列表的合法关系），
>     提示词把已有知识点以 `{name, parent}` 列表传给模型，要求已有知识点保持原父节点、最多一层。
> - **未完成**：本轮 `./gradlew :app:assembleDebug` 未能执行（工具环境安全校验服务暂时不可用，多次重试失败），
>   所以以上改动**尚未编译、未装模拟器、未实测**；`server/` 的 Python 改动也尚未跑 `/classify` 实测。
> - **下一步（优先级从高到低）**：
>   1. 跑 `./gradlew :app:assembleDebug`，修编译错误；
>   2. 重启代理，确认 `/health`；用已有数据复测 `/classify`（检查 `existing_parents` 与 `parent` 返回）；
>   3. 模拟器验证：新建父知识点 → 新建子知识点选父节点 → 图谱显示分组与缩进 → 点击父节点收起/展开 →
>      知识点菜单“设置父知识点” → 删除父节点后子节点回未分组 → 合并同名节点后子节点不丢；
>   4. 拍照归类路径：AI 建议带父节点 → 点击接受后 `parent_id` 写入（可先手动建一个父节点让 AI 复用）；
>   5. 回归：错题本、详情页、首页统计、`PRAGMA foreign_key_check` 为空；
>   6. 补 `KnowledgeHierarchy` 的单元测试（纯 Java，不依赖 Android）；
>   7. 再往后：清理旧测试题、停代理/断网复测、系统相机路径复测、第 18 节全量搜索、答辩彩排与录屏。

> **2026-12-29 层级图谱复测**
>
> - Claude Code 当时在执行命令前被安全检查服务阻塞。本机默认 Java 17，Gradle 需要 JDK 25，自动下载失败。PowerShell 当前会话设置 `$env:JAVA_HOME='D:\adstd\jbr'` 后执行 `.\gradlew.bat --offline :app:assembleDebug :app:testDebugUnitTest` 成功。新增 3 个 Java 测试覆盖父节点搜索、子节点搜索保留全组统计和父节点缺失时的独立卡片，合计 4 项通过。
> - Pixel_6 覆盖安装成功。通过图谱界面新建父子节点、收起和展开、更换父节点、同名合并，数据库确认子节点已转移到合并目标。删除弹窗补充节点名、子节点去向及多知识点错题保留规则。
> - 已验证删除弹窗显示目标名称，删除父节点后子节点的 parent_id 为空。本次临时节点全部清理，原有 6 道题、5 个知识点、1 份草稿保留。错题本显示 6 道题，PRAGMA foreign_key_check 返回空。
> - 本地代理健康检查通过。取模拟器内已保存的数学题图调用真实 /transcribe 和 /classify，传入已有层级后返回“解析几何 → 直线的倾斜角与斜率”和“三角函数 → 特殊角的三角函数值”。下一步在 App 里接受 AI 建议并核对 parent_id、错题详情和分组去重统计。

> **答辩版更新（数据库 v5）**
>
> - 草稿新增 `review_state`，记录当前步骤、已选知识点、归类建议和 AI 元数据。旧草稿保留原有文字和图片，旧版本未记录的选择需要重新确认。
> - 确认页的手动新建和 AI 选择都先暂存，保存时在同一事务内创建知识点、父子关系和错题关联，再删除草稿。父节点失效时回滚整次保存。
> - 归类代理优先复用已有父子关系，对缺少父级的新考点使用模型给出的章节。无法确定章节时允许不分组。
> - 题目和解析由 JLaTeXMath Android 离线排版，编辑时保留原文。首页“继续复习”可选全部或单科，再选逐题复习或专注计时。逐题复习排除已完全掌握的题，当天未评的题优先，按掌握程度从低到高排列。
>
> Pixel_6 已验证 v4 升级、重启恢复两项选择、保存后主次关联、异常回滚和三题复习进度。空图谱下用高数题实测，三个考点共用“导数与微分”父节点。

### Phase 1 详细清单

1. `WrongQuestionDatabase` 升到 4，新增字段/表/迁移。
2. `WrongQuestion`、`KnowledgePoint`、`QuestionDraft` 模型补字段。
3. `ImageStore`：保存、读取、删除、缩略图、相对路径解析。
4. `ImageCompressor`：EXIF 旋转、采样、1600px、JPEG 85。
5. `FileProvider` + `file_paths.xml` + `INTERNET` 权限。
6. 系统相机 + Photo Picker + `CropPhotoActivity`。
7. `ReviewQuestionActivity`：图片、学科、四个字段、知识点 chips（假数据）。
8. `FakeQuestionAnalyzer`：固定返回，UI 不依赖网络。
9. `HomeFragment` 拍照入口 + 草稿提示。
10. `QuestionDetailActivity` 展示图片/答案/解析/知识点。
11. 测试 v3→v4 迁移、图片删除、旋转屏幕、进程被杀恢复草稿。

---

## 11. 测试与评估

### 11.1 自动化

- 单元测试：JSON 解析、学科枚举、知识点校验、名称规范化、LIKE 转义。
- Instrumented：v3→v4 迁移、`question_knowledge` 级联、删除图片、草稿保存/恢复。
- 编译验证：`./gradlew :app:assembleDebug`。

### 11.2 手工测试矩阵

| 场景 | 关注点 |
| --- | --- |
| 清晰印刷题 | 文字/答案/解析准确 |
| 手写题 | 手写识别、`needs_retake` |
| 旋转 90°/180° | EXIF 方向、裁剪结果 |
| 模糊/遮挡 | 提示重拍，允许手动改 |
| 数学公式 | LaTeX 是否可读；是否保留原文 |
| 一题多知识点 | 1~3 个、主知识点正确 |
| 知识点候选为空 | AI 是否新建、用户是否确认 |
| 同名/近义知识点 | 是否映射到已有，是否提示合并 |
| AI 超时/断网 | 草稿保留、可重试、可手动 |
| 关闭 AI 开关 | 不发起网络请求，仍可保存 |
| 删除错题/知识点 | 图片、关联、主知识点缓存一致性 |
| App 被杀 | 草稿恢复，图片不丢 |

### 11.3 AI 评估集

- 准备 20~30 张真实题目照片（不同学科、印刷/手写、公式、模糊）。
- 为每张图标注期望：学科、题目要点、错误答案、正确答案、解析、知识点。
- 指标：
  - JSON 合法率；
  - 学科准确率；
  - 题目/答案/解析字段准确率（人工判定）；
  - 知识点 Precision / Recall；
  - 新建知识点比例（越高说明越容易产生重复节点）；
  - `needs_retake` 判断准确率。
- 评估集只放本地，不提交到仓库（涉及题目隐私）。
- 每次改 prompt/模型后重跑，记录到 `docs/eval/`（本地）。

---

## 12. 风险与对策

| 风险 | 对策 |
| --- | --- |
| 数学公式/手写 OCR 不准 | 视觉模型 + LaTeX；`needs_retake`；允许手动改；用真实照片评估 |
| 知识点重复/近义 | 优先已有；候选列表；用户确认；合并提示；后续加别名表 |
| AI 编造答案 | prompt 明确“没有就空字符串，不要编造”；确认页可见；用户可改 |
| 成本超预算 | 图片压缩；第二步用文本模型；代理限流；日志记录 token |
| 图片/题目隐私 | 首次同意；设置可关；代理不落盘/不记全文；删除同步 |
| API Key 泄露 | 只放代理环境变量；App 不存 Key；代理加 App Token |
| 网络不稳定 | 先存草稿；失败可重试；可手动填写 |
| 图谱变成毛线球 | 先层级列表；关系图只画父子边；按学科分 Tab |
| 范围膨胀 | 严格按 Phase 推进；Phase 1 不接 AI 也能验收 |

---

## 13. 依赖与配置

### 13.1 Android 依赖

```gradle
implementation "com.squareup.okhttp3:okhttp:4.12.0"
implementation "com.google.code.gson:gson:2.11.0"
implementation "com.github.bumptech.glide:glide:4.16.0"
annotationProcessor "com.github.bumptech.glide:compiler:4.16.0"
implementation "androidx.exifinterface:exifinterface:1.3.7"
```

> 版本以项目当前稳定版本为准；添加到版本目录（如果项目使用 `libs.versions.toml`）。
> 第一阶段不引入 CameraX、不引入 uCrop；裁剪自绘，减少 JitPack/网络依赖。

### 13.2 Manifest

```xml
<uses-permission android:name="android.permission.INTERNET" />

<activity android:name=".CropPhotoActivity" android:exported="false" />
<activity android:name=".ReviewQuestionActivity" android:exported="false" />

<provider
    android:name="androidx.core.content.FileProvider"
    android:authorities="${applicationId}.fileprovider"
    android:exported="false"
    android:grantUriPermissions="true">
    <meta-data
        android:name="android.support.FILE_PROVIDER_PATHS"
        android:resource="@xml/file_paths" />
</provider>
```

### 13.3 调试网络

- 模拟器：`http://10.0.2.2:8000`
- 真机：`http://<电脑局域网IP>:8000`
- 仅 debug 允许明文；release 必须 HTTPS。
- `BASE_URL` 和 `APP_TOKEN` 放 `BuildConfig` 或 `local.properties`，不提交敏感值。

### 13.4 代理环境

```bash
DASHSCOPE_API_KEY=...
APP_TOKEN=...
TRANSCRIBE_MODEL=qwen3-vl-plus
CLASSIFY_MODEL=qwen-plus-latest
PORT=8000
```

`.env` 加入 `.gitignore`；仓库只提交 `.env.example`。代理实际的 `.env` 还包含
`DASHSCOPE_BASE_URL`、`RATE_LIMIT_PER_HOUR`、`TRANSCRIBE_TIMEOUT`、`CLASSIFY_TIMEOUT`、
`USE_JSON_MODE`，说明见 `server/README.md`。

---

## 14. 代码改动清单

### 14.1 修改现有文件

| 文件 | 改动 |
| --- | --- |
| `WrongQuestionDatabase.java` | DB v4；新增字段/表/迁移；草稿与多知识点方法；图谱统计改读关联表 |
| `WrongQuestion.java` | 图片、答案、解析、OCR、AI 元数据字段 |
| `KnowledgePoint.java` | `parentId`、`description`；父节点展示 |
| `AppPreferences.java` | AI 上传同意/开关 |
| `HomeFragment.java` | 拍照入口、草稿提示 |
| `WrongBookFragment.java` | 缩略图、主知识点、草稿/AI 状态 |
| `QuestionDetailActivity.java` | 原图、答案、解析、多知识点；重新识别入口 |
| `AndroidManifest.xml` | INTERNET、FileProvider、新 Activity |
| `app/build.gradle` / `libs.versions.toml` | OkHttp/Gson/Glide/ExifInterface |
| `res/xml/file_paths.xml` | FileProvider 路径 |
| `res/xml/network_security_config.xml`（debug） | 本地代理明文 |

### 14.2 实际文件清单（2026-12-28）

与最初规划相比：`FakeQuestionAnalyzer.java` 已删除；`QuestionRepository.java` 未单独抽出（由
`WrongQuestionDatabase` 承担）；`ImageCompressor.java` 未单独成类（采样/旋转/压缩在 `ImageStore` 内）；
`item_knowledge_suggestion.xml`、`dialog_ai_consent.xml` 未单独建（建议 chips 动态生成，同意说明用
`MaterialAlertDialogBuilder`）。实际新增/涉及的文件：

```text
java/.../QuestionDraft.java              # 草稿模型（Phase 1）
java/.../KnowledgePointLink.java         # question_knowledge 一行（Phase 1）
java/.../QuestionAnalyzer.java           # 两步 AI 接口
java/.../HttpQuestionAnalyzer.java       # OkHttp + Gson 调代理（Phase 2）
java/.../AnalyzerFactory.java            # 读 BuildConfig.AI_BASE_URL，未配置返回 null
java/.../AiModels.java                   # TranscribeResult / ClassifyResult / KpSuggestion
java/.../AiException.java                # code / message / retryable
java/.../ImageStore.java                 # 保存/读取/删除/EXIF 旋转/压缩
java/.../CropPhotoActivity.java + CropOverlayView.java + activity_crop_photo.xml
java/.../ReviewQuestionActivity.java + activity_review_question.xml
java/.../AppPreferences.java             # 新增 ai_upload_consent / ai_upload_enabled
java/.../SettingsFragment.java + fragment_settings.xml   # 新增“AI 识别”开关
app/build.gradle / gradle/libs.versions.toml             # okhttp 4.12.0、gson 2.11.0、buildConfigField
app/src/debug/AndroidManifest.xml                        # ACCESS_LOCAL_NETWORK + 明文 HTTP 配置
app/src/debug/res/xml/network_security_config.xml        # 仅 10.0.2.2 / localhost / 127.0.0.1
res/xml/file_paths.xml

server/main.py
server/qwen_client.py
server/prompts.py
server/schemas.py
server/config.py
server/requirements.txt
server/.env.example
server/.gitignore
server/README.md

docs/AI拍照错题与知识图谱开发方案.md  （本文档）
docs/screenshots/2026-12-28/          （真机照片 + 模拟器实测过程截图）
local_photos/                         （真实题目照片，只留本地，不进仓库）
```

### 14.3 不要做

- 不要把 API Key 写进 Java/资源/BuildConfig 后提交。
- 不要让 AI 结果自动入库。
- 不要在 Phase 1 引入 CameraX/关系图/云同步。
- 不要删除 `knowledge_point_id` 旧列，直到所有页面迁移完。
- 不要在没有评估集的情况下大量调整 prompt。

---

## 15. 开放问题

1. DashScope 当前可用的 VL/文本模型版本与价格，以控制台为准；代码里用环境变量配置。
2. 第二步文本模型用 `qwen-plus` 还是 `qwen-max`，Phase 3 用评估集决定。
3. `knowledge_aliases` 是否在 v4 就加：建议 Phase 3 后再加，先靠“优先已有 + 合并”。
4. 关系图用 ECharts 还是原生自定义 View：Phase 5 前再定，默认 ECharts。
5. 旧题整理入口放设置页还是图谱页：Phase 4 再定，建议设置页。
6. 图片/数据导出格式：JSON + 图片 zip，Phase 6 再做。
7. 多页题目/整卷：v1 不做，一张图一道题。

---

## 16. 开发约定

1. **先跑通再优化**：Phase 1 用假数据把链路走通，再接真实模型。
2. **AI 建议不自动保存**：所有 AI 结果都要经过确认页。
3. **Key 不进 APK**：所有模型调用走代理。
4. **图片相对路径**：数据库不存绝对路径；删除记录同步删文件。
5. **主知识点缓存同步**：`question_knowledge` 是事实来源，`knowledge_point_id` 只是过渡缓存。
6. **保持现有功能**：每次改数据库后回归错题本、详情页、图谱页、首页统计。
7. **更新文档**：方案变更（接口字段、表结构、交互）先改本文档，再改代码。
8. **编译验证**：每次提交前跑 `./gradlew :app:assembleDebug`。

---

## 17. 变更记录

| 版本 | 日期 | 说明 |
| --- | --- | --- |
| v1.0 | 2026-12-21 | 初版：确认通义千问 VL、本地代理、两步 AI、1~3 知识点、层级优先、隐私与旧题策略 |
| v1.1 | 2026-12-21 | Phase 1 完成：v4 数据层、图片/裁剪、确认页（debug 假数据）、详情图片/答案、草稿续录；补充第 18 节假数据替换硬性要求 |
| v1.2 | 2026-12-28 | Phase 2/3 完成：server 代理 + HttpQuestionAnalyzer + qwen3-vl-plus + 隐私同意/设置开关 + Android 16 本地网络权限；移除假数据；按实测修订提示词与模型说明 |
| v1.3 | 2026-12-29 | P2 层级图谱代码：parent_id 写入（AI 建议/手动新建/设置父节点）、学科→父→子分组展示、折叠、聚合统计；/classify 增加 existing_parents；**待编译与模拟器验证** |

---

## 18. 完成前必须替换所有假数据（硬性要求）

> 这条是交付前的最后检查项，不能跳过。开发阶段可以用假数据/假识别跑通 UI，但**项目结束前必须全部换成真实数据**。

- [x] `FakeQuestionAnalyzer` 不得在 release 版本中作为默认识别器；要么删除，要么只在 debug 构建中可用。（2026-12-28 已删除，release 未配置代理时返回 null → 手动填写）
- [x] 确认页里的“演示识别”“示例题目”“示例知识点”等文案和默认值全部移除。（2026-12-28 已移除）
- [x] 所有 AI 调用必须走真实代理的 `/transcribe`、`/classify`，使用真实 Qwen-VL / 文本模型。（2026-12-28 已验证）
- [x] `BASE_URL`、`APP_TOKEN` 指向真实代理；不能使用本地 mock 返回值。（debug 指向 `10.0.2.2:8000`，release 默认空）
- [x] 代理不可用时显示明确错误并允许手动填写。已用关闭端口验证连接失败、重试与手动保存。
- [ ] 数据库中没有测试种子数据（如 `1+1=2` 等演示题）；发布前清空或迁移。（已清理两道确认的旧测试题，保留原有 4 道题、5 个知识点和 1 份草稿）
- [ ] 全项目搜索 `Fake`、`Mock`、`TODO`、`演示`、`假数据`，逐一确认。（Fake 已删；待最终全量搜索）
- [x] 用真实照片完整走一遍：拍照 → 识别 → 用户确认 → 保存 → 图谱，确认没有假数据参与。（2026-12-28 相册路径已走通；系统相机路径周末再走一遍）
- [x] 更新本文档的 Phase 状态和变更记录。（2026-12-28）

**判定标准**：把 APK 装到一台干净的手机上，不连接任何 mock 服务，拍一张真实题目照片，能完整走通识别、确认、保存、图谱；任何一步都不出现“演示/示例/假数据”。
