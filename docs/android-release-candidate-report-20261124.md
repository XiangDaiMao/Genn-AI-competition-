# 臻 AI Android 发布候选测试报告（2026-11-24 第二轮）

分支：`feat/android-virtual-phone-parity-20261123`
起点：`d51cfe2`
本轮代码提交：`6ce1068`（P0 ZIP 导入收口）、`4faf933`（P0 关系一致性）、`1ba807c`（P1 凭据与网络回归）
UI 收口：`9397059`、`6ebf616`、`70062b3`、`1c54655`、`78efec4`（历史整理后 SHA）
文档提交：本报告所在提交
约束：未修改 `main`、未合并旧 PR、未删除任何用户数据；因修正 4 笔提交署名，本轮用 `--force-with-lease` 整理本分支历史。

## 一、结论

| 维度 | 结果 | 证据等级 |
| --- | --- | --- |
| JVM 单元测试 | **269 项，0 失败，0 跳过** | 实际执行 |
| Kotlin 编译 / debug 打包 | 成功，APK 328 MB | 实际执行 |
| Android Lint | **0 errors / 92 warnings / 15 hints** | 实际执行 |
| 真机安装与功能验收 | **未执行** | 无设备，`adb devices` 为空 |
| 模拟器 UI 验收 | 用户已在 Pixel 9 Pro API 36 实测并截图；本机 `adb devices` 当前离线，仪器测试未复跑 | 用户提供，未独立复核 |
| Release 签名包 | 未构建（无签名配置） | 不具备发布条件 |

**发布候选是否具备设备验收条件：具备。** 代码、测试、Lint、APK 已就绪，可按 `docs/android-device-acceptance-matrix-20261124.md` 在真机执行；但**尚未完成任何设备验收，不能宣称已可发布**。

## 二、P0：朋友圈 ZIP 导入安全收口

### 2.1 修复内容

1. **失败清理**
   - 解析抽为 `MomentArchiveReader.read()`：读取过程中创建的所有图片由 reader 自身在任意异常时删除。
   - `MomentRepository.importFrom()` 在 `archive` 赋值后，任何后续异常（空包、写库失败、映射异常）都会删除 `archive.imageFiles` 全部临时图片。
   - 写库仍走 `MomentDao.replaceIdentity` 的 `@Transaction`：失败回滚，旧朋友圈、旧评论/点赞、旧图片均保留。
   - `replaceIdentity` 用 `id = 0` 重新插入动态，并把归档内原 `id` 映射到新 id 后再插评论/点赞；跨身份导入不会因主键冲突覆盖其他身份数据。

2. **条目允许列表与路径**
   - 仅允许 `data.json`、`image_map.json`、`images/<安全文件名>`；其余条目直接 `IOException`。
   - `seen` 集合拒绝重复条目名；`requireImageEntry` 只允许 `images/` 后单个安全文件名，拒绝 `..`、子目录、反斜杠、空字节、隐藏名。
   - `MomentArchiveLimits` 对 JSON 24 MB、单图 64 MB、条目 2000、总解压 4 GB 计数；本轮进一步把"总量剩余预算"传入单条目读取，**任何条目都不会先写出超过剩余总量的字节**。
   - 新增业务上限：动态 5000、评论 20000、点赞 20000、图片映射 10000。
   - `image_map.json` 的每个 Uri 必须非空且指向真实存在的 `images/` 条目；未被任何映射引用的图片条目整包拒绝。

3. **关系一致性**
   - 动态 id 必须为正且唯一。
   - 评论、点赞必须引用归档内存在的动态；孤儿数据整包拒绝，避免 `replaceIdentity` 静默丢弃。

4. **成功后的清理**
   - 计算新数据实际引用的图片路径，只保留这些新图片；本轮创建但未被引用的图片删除。
   - `MomentImportFiles.staleFiles()` 只删除 `momentImageDir` 直属、且不在保留集合中的旧图；通过 canonical path 比较，避免 macOS `/var`→`/private/var` 差异误删新图，也不会删除目录外/嵌套文件。

5. **重复导入与跨身份**
   - 重复导入语义为"当前身份整体替换"（非合并/去重）；第二次导入后仍只有一份数据，旧图被清理。
   - 导入仅作用于 `identityRepository.currentId()`；其他身份数据不参与删除。
   - 旧版 ZIP 若缺少 `image_map.json` 会被拒绝（当前导出格式 v2 必含该文件）；旧格式兼容性未验证。

### 2.2 新增测试（真实 ZIP 流）

`MomentArchiveReaderTest`（9 项）：

- 正常 ZIP 往返：动态、评论、点赞、图片字节一致。
- 先写图片、后遇损坏 JSON：抛出且图片目录清空。
- 映射指向缺失图片：拒绝并清空。
- 未知条目：拒绝并清空。
- 重复条目名：拒绝（Python 生成恶意 ZIP fixture）。
- `images/../escape.jpg` 穿越：拒绝，目录外无文件。
- 缺少 `data.json` / `image_map.json`：拒绝。
- 未被映射引用的图片：拒绝。
- 孤儿评论 / 重复动态 id：拒绝。

`MomentArchiveLimitsTest`（新增 1 项，共 4 项）：单条目读取不得超过剩余总量预算。

`MomentImportFilesTest`（1 项）：旧图删除、keep 保留、目录外/嵌套文件不删。

### 2.3 未覆盖

- Room 事务失败后"旧数据 + 旧图保留"只有静态调用链证据，没有 JVM/仪器化测试（Room 需 Android 环境，当前无设备）。
- 重复导入、跨身份隔离、图片映射落库一致性同样缺少 repository 级自动化测试。
- 上述项目已纳入设备验收矩阵 M2/M5/M7/M8。

## 三、P1：凭据与网络回归

### 3.1 凭据迁移

- 生产 DI 复核：`AppContainer.kt:42` 是唯一生产构造点，使用 `SettingsRepository(appContext)`（Keystore 加密实现）。明文 `SettingsRepository(dataStore)` 仅测试/仪器测试使用；源码中无其他生产调用。
- 竞争条件分析：启动迁移与所有写入都在 DataStore `edit` 内串行；迁移对已带前缀值跳过；`reveal()` 对无前缀旧值返回明文，因此迁移未完成时读取不会误报损坏。未发现可导致丢 Key 或双加密的交错。
- 新增/补充测试（`SettingsCredentialMigrationTest` 共 8 项）：
  - 启动迁移与 20 个并发 `setCloudApiKey` 重叠：最终仅一个信封、值为真实最后一次写入、可解密。
  - Keystore 失效（`FailingCipher`）：迁移失败保留明文，随后 `settings.first()` 不崩溃、给出 `accessIssue`、不删除配置。
  - 不可读 profile 密钥时保存 URL/模型：坏密文原样保留，其他字段更新。
  - 既有：值不变迁移、幂等不双加密、损坏密文提示并保留、删除连接比较、不可读密文在其他保存后保留。

### 3.2 HTTP / DNS 边界

- `CloudTransportPolicy.issue()` 仍用于 UI 的快速字面校验（不能阻塞主线程做 DNS）。
- 新增 `resolvedCleartextIssue()`：请求边界对 HTTP **主机名** 做 DNS 解析，所有解析地址均为私网/回环才放行；解析失败 fail-closed；本机名和字面私网 IP 不触发 DNS。
- `CloudChatClient.streamEvents` 在建连前同时执行字面校验 + DNS 校验。
- 模型下载的 `DownloadResponsePolicy.requireHttps()` 在**每一跳**执行同样校验；`RangeDownloadClient` 与 `ModelDownloadManager` 均已接入。
- 新增测试：`CloudTransportPolicyTest` 6 项（含 `.local` 解析到公网/混合地址/空结果/DNS 失败拒绝，字面私网与 HTTPS 不解析）；`DownloadResponsePolicyTest` 新增 1 项（每一跳私网域名解析校验）。
- 既有 `CloudTransportEnforcementTest` 3 项继续通过：公网明文建 socket 前拒绝、loopback 302 不跟随、401 回显 Key 脱敏。

### 3.3 残余风险

- DNS 校验与实际 `HttpURLConnection` 建连是两次解析，存在 DNS rebinding/TOCTOU 窗口；未做地址钉扎。公网仍强制 HTTPS，风险限于用户主动配置的 HTTP 局域网服务。
- 私网 HTTP 本身可被同网设备观察，UI 已有明文风险提示。
- Keystore 真实加解密、锁屏密码变更导致 Key 失效后的行为只能真机验证。

## 四、P2：设备验收准备

已产出：

- `docs/android-device-acceptance-matrix-20261124.md`：连续 10 轮语音、回声/打断、后台恢复、凭据升级、朋友圈导入、下载续传、传输边界与稳定性阻断项。
- `docs/android-install-20261124.md`：APK 路径、SHA-256、覆盖升级、重建命令、取证与回滚。
- 本报告：发布候选状态、测试证据、剩余风险。

未执行：任何真机步骤。`adb devices` 为空；本机未复跑模拟器（既有环境 HVF `HV_DENIED`、TCG `Killed: 9`）。UI 视觉已由用户在 Pixel 9 Pro API 36 模拟器实测截图验收，但所有真机设备侧项目仍为“待验收”，未虚报实测。

## 五、测试与构建明细

```text
:app:testDebugUnitTest  TOTAL=269 FAIL=0 ERROR=0 SKIP=0
:app:lintDebug          0 errors, 92 warnings, 15 hints
:app:assembleDebug      BUILD SUCCESSFUL
APK                     app/build/outputs/apk/debug/app-debug.apk (328 MB)
SHA-256                 f65c74f620cf51758662b7d3499f0ec694fb0c8542399442067ac04083d8b769
```

本轮新增 16 项测试（253 → 269）：

- `MomentArchiveReaderTest` +9
- `MomentImportFilesTest` +1
- `MomentArchiveLimitsTest` +1
- `CloudTransportPolicyTest` +2
- `DownloadResponsePolicyTest` +1
- `SettingsCredentialMigrationTest` +2

既有 253 项全部保持通过；Lint 仍为 0 errors。警告数由 78 增至 92，新增项均非阻断，发布前仍建议逐条复核。

## 六、发布阻断与建议

阻断发布（必须真机通过）：

1. C1/C2 旧明文升级与落盘无明文。
2. M2/M3/M4 导入失败/超限/JSON 损坏后旧数据与旧图完整、临时文件清理。
3. D5/D7 重定向降级与私网域名解析到公网被拒。
4. 连续 10 轮语音 + 后台恢复无崩溃/ANR。

非阻断、建议后续处理：

1. DNS 解析结果钉扎，消除 TOCTOU。
2. 为 repository 导入事务补仪器化测试（Room in-memory + 真实 ZIP）。
3. 评估 4 GB 总量上限对小存储设备是否过高；可在失败清理之外增加可用空间预检。
4. 明确旧版无 `image_map.json` 的兼容策略（拒绝并提示升级，或提供转换）。
5. 生成 release 签名包与正式渠道安装包。

## 七、文档与提交

- P0：`6ce1068`、`4faf933`
- P1：`1ba807c`
- UI 收口：`9397059`、`6ebf616`、`70062b3`、`1c54655`、`78efec4`
- P2 文档：本报告、设备矩阵、安装说明（本提交）

## 八、UI 收口与模拟器实测反馈（2026-11-24 17:30）

在 4 笔全局 UI 提交之后，按用户在 Pixel 9 Pro API 36 模拟器上的截图验收结果，修复 11 个源码/测试文件，未回退既有 Material You 动态取色、液态玻璃、Dock 与背景体系。

### 8.1 修复内容

- **底部弹窗 / 输入框**：玻璃改由 sheet 内容承载，消除 offset 前采样造成的顶部残影与底部透明压 Dock；弹窗内嵌套输入框不再浅色白底白框；深色 `LumaSwitch` 关闭态圆钮可见。
- **首页**：移除覆盖 `LumaBackdrop` 的不透明层，会话列表改为分组圆角玻璃卡片；顶栏按钮补间距、标题随滚动收敛、搜索栏改 44dp 胶囊；Dock 去掉双重缩放与 Material ripple，修正选中透镜越界。
- **群聊**：顶栏与输入栏移出 `GlassPageContent`，避免液态玻璃递归采样；输入栏支持键盘发送，补齐空态成员说明与成员上下限校验。
- **其余页面**：iOS 风格头像深浅色自适应；朋友圈/角色/语音补齐选中圆环与 48dp 热区；设置语言卡改用 `LumaListGroup`；修正 2 条过时仪器测试断言。

### 8.2 验证

| 项 | 结果 | 说明 |
| --- | --- | --- |
| Debug 构建 | 通过 | `:app:assembleDebug` |
| JVM 单测 | 269/269，0 失败 | `:app:testDebugUnitTest` 实际执行 |
| Lint | 0 errors / 92 warnings / 15 hints | `:app:lintDebug` 实际执行 |
| 仪器测试 | 用户报告 47/47 通过 | 本机 `adb devices` 为空，未独立复跑 |
| 模拟器 UI | 用户 Pixel 9 Pro API 36 实测截图验收 | 截图未入库，本机未保存路径 |
| 真机硬件专项 | 未执行 | 仍按设备验收矩阵逐项待验收 |

> 本节只把“用户模拟器实测”作为用户提供的结果记录，不替代真机验收；真机安装、语音链路、凭据升级、导入与下载等设备项仍未闭环。
