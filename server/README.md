# 本地 AI 代理（server/）

《AI 错题图谱本》的拍照识别（Qwen-VL）和知识点归类（通义文本模型）都走这个本地代理。
**API Key 只存在代理的 `.env` 里，不会进入 APK。**

## 1. 准备

- Python 3.10+（本机 Python 3.14 已验证）
- 阿里云百炼（DashScope）API-KEY：百炼控制台 → API-KEY 管理

## 2. 配置

`server/.env` 已经生成，**只需要填写 `DASHSCOPE_API_KEY`**（其余默认值可用）。

| 变量 | 说明 |
| --- | --- |
| `DASHSCOPE_API_KEY` | 阿里云百炼 API-KEY（**必填**） |
| `APP_TOKEN` | App 与代理之间的共享令牌，已随机生成，并与 `local.properties` 的 `AI_APP_TOKEN` 保持一致 |
| `TRANSCRIBE_MODEL` | 第一步视觉模型，默认 `qwen-vl-max-latest` |
| `CLASSIFY_MODEL` | 第二步文本模型，默认 `qwen-plus-latest` |
| `DASHSCOPE_BASE_URL` | DashScope OpenAI 兼容地址 |
| `PORT` | 监听端口，默认 8000 |
| `RATE_LIMIT_PER_HOUR` | 每个来源地址每小时最多请求数，默认 30；课程演示可放宽（当前 `.env` 为 200） |
| `TRANSCRIBE_TIMEOUT` / `CLASSIFY_TIMEOUT` | 单次模型调用超时（秒） |
| `USE_JSON_MODE` | 是否优先使用 JSON mode；模型不支持时自动退回 prompt + 校验 |

`.env` 已在 `server/.gitignore` 中，不要提交到仓库；仓库只保留 `.env.example`。

## 3. 启动

```bash
cd server
python -m pip install -r requirements.txt
python -m uvicorn main:app --host 0.0.0.0 --port 8000
```

Windows 首次启动如果弹出防火墙提示，选择“允许访问”。

## 4. 验证

```bash
# 健康检查（不需要 token）
curl http://127.0.0.1:8000/health

# 第一步：图片识别（multipart）
curl -X POST http://127.0.0.1:8000/transcribe ^
  -H "X-App-Token: <APP_TOKEN>" ^
  -F "image=@D:\photos\题目.jpg" ^
  -F "subject_hint=数学"

# 第二步：知识点归类（JSON，文件用 UTF-8 保存）
curl -X POST http://127.0.0.1:8000/classify ^
  -H "X-App-Token: <APP_TOKEN>" ^
  -H "Content-Type: application/json; charset=utf-8" ^
  --data-binary @classify.json
```

## 5. App 连接地址

| 场景 | App 的 `AI_BASE_URL` | 说明 |
| --- | --- | --- |
| Android 模拟器 | `http://10.0.2.2:8000` | 已写入 `local.properties`，默认值 |
| 真机 | `http://<电脑局域网IP>:8000` | 手机与电脑同一 Wi-Fi；需把该 IP 加进 `app/src/debug/res/xml/network_security_config.xml` 的 domain 列表 |
| 正式版 | `AI_RELEASE_BASE_URL`（必须 HTTPS） | 默认留空：release 不启用 AI，退回手动填写 |

`local.properties` 里的 `AI_BASE_URL`、`AI_APP_TOKEN` 只影响 debug 构建；release 构建只读取
`AI_RELEASE_BASE_URL`、`AI_RELEASE_APP_TOKEN`，默认空值。

## 6. 接口

统一响应包：

```json
{ "ok": true, "data": {}, "error": null, "request_id": "req_..." }
```

失败时 `ok=false`，`error` 为 `{ "code": "...", "message": "..." }`（中文文案可直接展示给用户）。

### POST /transcribe

`multipart/form-data`：`image`（JPEG/PNG，≤ 8MB，按文件头判断类型）、`subject_hint`（可选）。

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
  "model": "qwen-vl-max-latest"
}
```

### POST /classify

JSON：`subject`、`question_text`、`wrong_answer`、`correct_answer`、`explanation`、
`existing_knowledge_points`（字符串数组）。

响应 `data`：

```json
{
  "knowledge_points": [
    { "name": "二次函数", "parent": "函数", "confidence": 0.95, "is_new": false, "reason": "..." }
  ],
  "difficulty": "中等",
  "model": "qwen-plus-latest"
}
```

规则：1~3 个、按重要性排序；`is_new` 以已有知识点列表为准（服务端强制校正）；
名称 ≤ 20 字、文本 ≤ 4000 字；模型返回非法 JSON 时把错误追加给模型重试一次。

## 7. 错误码

| code | HTTP | 可重试 | 含义 |
| --- | --- | --- | --- |
| `UNAUTHORIZED` | 401 | 否 | `X-App-Token` 缺失或错误 |
| `INVALID_REQUEST` | 400 | 否 | 参数缺失/非法 |
| `IMAGE_TOO_LARGE` | 413 | 否 | 图片超过 8MB |
| `UNSUPPORTED_MEDIA_TYPE` | 415 | 否 | 不是 JPEG/PNG |
| `RATE_LIMITED` | 429 | 是 | 超过每小时限流 |
| `AI_NOT_CONFIGURED` | 503 | 否 | 代理没填 `DASHSCOPE_API_KEY` |
| `UPSTREAM_TIMEOUT` | 504 | 是 | 模型响应超时 |
| `UPSTREAM_UNAVAILABLE` | 502 | 是 | 代理连不上模型服务 |
| `UPSTREAM_AUTH` | 502 | 否 | 模型鉴权失败（Key 无效/未开通） |
| `UPSTREAM_RATE_LIMITED` | 429 | 是 | 模型服务繁忙 |
| `UPSTREAM_BAD_REQUEST` | 502 | 否 | 模型拒绝请求（模型名错误等） |
| `UPSTREAM_ERROR` | 502 | 是 | 模型服务 5xx |
| `INVALID_MODEL_JSON` | 502 | 是 | 重试后模型仍返回非法格式 |
| `SERVER_MISCONFIGURED` | 500 | 否 | 代理未配置 `APP_TOKEN` |
| `NOT_FOUND` | 404 | 否 | 接口不存在 |

## 8. 隐私与日志

- 图片只在内存中 base64 编码后发给模型，不落盘、不写日志。
- 日志只记录 `request_id`、路径、状态码、耗时、模型名、token 用量、错误码，不记录图片和题目全文。
- 代理不做任何业务数据持久化，所有数据只在 App 本地。
- 代理端口只应在本机 / 局域网演示时开放；正式环境应部署到 HTTPS 服务。
