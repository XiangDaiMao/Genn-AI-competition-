# P1 聊天运行时性能（2026-11-23）

分支：`feat/android-virtual-phone-parity-20261123`
范围：长聊天消息流、角色切换异步任务、Compose 列表审查。
设备侧帧率、Macrobenchmark、Perfetto：**未测**（当前无可用模拟器，未占用其他代理的模拟器）。

## 1. 历史消息「可见回答」重复拆分

### 问题

`ChatViewModel.messages` 在每次 Room 发射时执行：

```kotlin
list.map { it.withVisibleAnswer() }
```

本地流式生成每约 1.2s 落盘一次，云端流式更新也会触发整段会话重新发射。旧实现会对每条助手消息：

1. 新建 `AnswerTextFilter`，逐字符扫描 `<think>` / `<|channel>thought` / `[THINK]`；
2. 无论是否真的含标签，都 `copy()` 一条新消息。

2 万条历史消息 × 每次落盘 ≈ 每次发射都重复扫描数 MB 文本并产生上万次临时对象。这些历史消息在最终落盘时已经清理过思考标签，绝大多数不含标签。

### 修复

新增 `app/src/main/java/com/luma/local/ui/chat/VisibleAnswerCache.kt`：

- 先用 `indexOf('<')` / `indexOf('[')` 做廉价探测，纯文本直接返回原实例，不再扫描三个标签、不再 `copy()`；
- 真正含标签的消息按 `id` 缓存拆分结果，内容 / thinking / 错误态变化时才重新拆分；
- 上限 256 条，`LinkedHashMap(accessOrder=true)` LRU 淘汰，避免长期保留大量大消息；
- 方法 `@Synchronized`，允许 Room 查询线程与 UI 收集协程并发访问。

`ChatViewModel.messages` 改为 `list.map(visibleAnswerCache::visible)`；`modelHistory()` 复用带快速路径的顶层 `withVisibleAnswer()`。

### 证据

单测 `app/src/test/java/com/luma/local/ui/chat/VisibleAnswerCacheTest.kt`（5 项）：

- 纯文本返回同一实例；
- 含标签消息正确拆分并命中缓存，内容编辑后失效；
- user / error 消息不处理；
- LRU 有界；
- 2 万条消息 × 5 次整表转换的 JVM 微基准。

本轮实际运行结果（同一进程内，含预热，单位 ms）：

| 实现 | 2 万条 × 5 次 |
|---|---|
| 旧：逐条 split + copy | 165 ms |
| 新：快速探测 + LRU 缓存 | 3 ms |

说明：这是 JVM 单元测试内的微基准，只证明该转换函数的重复计算量级，**不代表 App 整页帧率或设备端收益**；设备侧数据未测。

## 2. 角色切换时自动记忆摘要未取消

### 问题

`memorySummaryJob` 只在 `onCleared()` 取消，`stopAndAwait()`（角色切换、身份切换、新建对话、选择会话等入口）不包含它。旧会话的摘要可能：

- 继续占用 `engine.withSession` 的引擎会话锁，拖慢新角色模型加载；
- 在切换后继续落库，并向新页面发「已自动提炼记忆」通知。

### 修复

- `stopAndAwait()` 把 `memorySummaryJob` 纳入同一取消/join 集合，并在结束时按实例清空引用；
- 摘要解析完成后增加 `coroutineContext.ensureActive()`，取消后的任务不再写库；
- 通知增加「当前会话 + 当前身份」校验，切换后不再向新页面弹旧会话通知。

说明：摘要落库本身保留（记忆属于旧会话，不因切换而丢弃），只阻止取消后的写入与过期 UI 通知。

### 证据

- `:app:testDebugUnitTest` 全量 181 tests / 0 failures / 0 errors；
- `:app:compileDebugAndroidTestKotlin` 通过；
- 该生命周期行为缺少可注入协程调度器的 ViewModel 测试基座，**未做设备/协程级实测**，本轮仅静态审查 + 全量回归。

## 3. Compose 列表审查

已确认无需改动：

- `ChatScreen` LazyColumn 使用 `items(key = id, contentType = role)`，日期分隔标题有 `remember`；
- `HomeScreen` 会话列表 `items(key = id)`，`roleMap` / 过滤结果有 `remember`；
- `MomentsScreen` `items(feed, key = moment.id)`。

已知但本轮未改：

- `RolesScreen` 角色管理页仍位于 `LumaPageScaffold` 的 `verticalScroll` 内，`roles.forEachIndexed` 一次性组合全部角色与头像。改成 `LazyColumn` 会牵动共享 `ScrollState`、embedded 布局与吸顶头部行为，属于功能性风险改动；无设备帧率数据前不做。

## 4. 未测项

- 设备端长聊天滚动帧率、首次组合耗时；
- 图片解码内存峰值、冷启动；
- Macrobenchmark / Perfetto；
- Room v1→v18 设备级真实升级验收（仍以 `MigrationTestHelper` 编译通过 + JVM 17→18 测试为限）。
</content>
