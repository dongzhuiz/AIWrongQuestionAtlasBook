# AI 错题图谱本

一款用 Java 开发的 Android 学习应用。拍照或从相册录入错题，核对 AI 提取的题目和解析，按知识点整理错题，再按掌握程度逐题复习。

**[浏览项目展示与应用截图](https://dongzhuiz.github.io/AIWrongQuestionAtlasBook/)** · [服务端配置](server/README.md) · [开发与验收记录](docs/AI拍照错题与知识图谱开发方案.md)

<p>
  <img src="docs/site/book.webp" width="23%" alt="错题本">
  <img src="docs/site/graph.webp" width="23%" alt="知识图谱">
  <img src="docs/site/detail.webp" width="23%" alt="题目解析">
  <img src="docs/site/review.webp" width="23%" alt="逐题复习">
</p>

截图使用 Android 模拟器和示例题目。GitHub Pages 提供静态展示，完整交互在 Android 端运行。

## 关键实现

- **拍照与归类**　FastAPI 代理分两步调用通义千问。视觉模型提取题目和答案，用户校对后再由文本模型建议知识点。识别失败时可以手动录入。
- **本地存储**　SQLite 管理错题、草稿和知识点的多对多关联。保存时统一提交题目及关联，分组统计按题目去重。
- **逐题复习**　按学科和掌握程度选题，先隐藏答案，再展示解析。四档自评同步更新学习进度。数学公式由 JLaTeXMath Android 离线渲染。

## 本地运行

1. 用 Android Studio 打开项目，安装 Android SDK 37，使用 JDK 25 运行 Gradle。最低支持 Android 9。
2. 选择 Android 模拟器并运行 `app` 的 debug 版本。文字录入、图谱和复习可在本地使用。
3. 启用 AI 时，按[代理说明](server/README.md)配置并启动服务。将 `AI_BASE_URL=http://10.0.2.2:8000` 和与服务端 `APP_TOKEN` 一致的 `AI_APP_TOKEN` 写入项目根目录的 `local.properties`。模型密钥仅配置在 `server/.env`。

Windows 下可执行 `.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest` 构建并运行单元测试。
