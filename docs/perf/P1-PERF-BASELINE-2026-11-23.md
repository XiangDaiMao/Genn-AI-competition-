# P1 性能基线（2026-11-23）

> 原则：**只记录实际跑出来的数字**。没有设备的一律写「未测」，不给百分比。
> 数据来源：`tools/perf/room_query_bench.py`、`tools/perf/long_chat_bench.py`、`tools/perf/memory_scope_check.py`，
> DDL 取自 KSP 生成的 `AppDatabase_Impl.kt`（Room v18），种子数据固定 `20261123`，结果可复现。
> 运行环境：macOS，sqlite3 3.53.1，Python 3.14.7，JDK 21。

## 一、可复现命令

```bash
# 1) DAO 查询基线（v17）与 v18 索引对比
#    必须分别读 schemas/17.json 与 18.json：当前 AppDatabase_Impl 已经是 v18，
#    再拿它当基线会把新索引算进“优化前”，对比结果失真。
python3 tools/perf/room_query_bench.py \
  --baseline-schema app/schemas/com.luma.local.data.db.AppDatabase/17.json \
  --candidate-schema app/schemas/com.luma.local.data.db.AppDatabase/18.json \
  --json /tmp/room-bench.json

# 2) 记忆作用域下推的语义等价校验（378 组作用域组合逐行比对）
python3 tools/perf/memory_scope_check.py \
  --impl app/build/generated/ksp/debug/kotlin/com/luma/local/data/db/AppDatabase_Impl.kt

# 3) 长会话读取成本
python3 tools/perf/long_chat_bench.py \
  --impl app/build/generated/ksp/debug/kotlin/com/luma/local/data/db/AppDatabase_Impl.kt \
  --messages 20000 --json /tmp/long-chat.json
```

合成数据集：3 身份 / 80 角色 / 180 会话 / 2 万消息 / 每身份 5000 记忆 / 每身份 500 朋友圈 /
2500 评论 / 2000 赞 / 10 世界观 / 500 私语 / 30 群聊 / 4800 群消息 / 500 定时消息。

## 二、DAO 查询基线（现状索引，25 轮中位数）

| 查询 | 中位 ms | 返回行 | 执行计划要点 |
| --- | --- | --- | --- |
| Q1 会话列表(按身份,置顶/更新时间) | 0.031 | 60 | SCAN conversations + TEMP B-TREE FOR ORDER BY |
| Q2 会话摘要(3 个相关子查询) | 0.217 | 60 | SCAN c；子查询走 messages 复合索引 |
| Q3 最近会话(按身份,取 1) | 0.001 | 1 | SCAN conversations USING index_conversations_updatedAt（提前命中） |
| Q4 角色最近会话 | 0.001 | 1 | index_conversations_roleId + TEMP B-TREE |
| Q5 整段消息(按会话,升序) | 0.447 | 600 | messages(conversationId, createdAt) |
| Q6 最近 64 条消息 | 0.050 | 64 | messages(conversationId, createdAt) |
| Q7 定时消息幂等校验 | 0.024 | — | scheduled_messages 索引 |
| Q8 朋友圈列表(按身份) | 0.448 | 500 | SCAN moments USING index_moments_createdAt |
| Q9 朋友圈评论(身份子查询) | 0.545 | — | index_moment_comments_momentId + SCAN moments |
| Q10 朋友圈点赞(身份子查询) | 0.377 | — | 同上 |
| Q11 记忆列表(按身份) | 4.033 | 5000 | index_memory_entries_identityId + TEMP B-TREE |
| Q12 私语列表(身份+角色) | 0.001 | — | 复合索引 |
| Q13 群聊列表(按身份) | 0.006 | — | group_conversations(identityId, updatedAt) |
| Q14 群消息(按会话) | 0.113 | — | group_messages 复合索引 |
| Q15 角色所属世界观(连接查询) | 0.001 | 1 | story_world_members PK |
| I1 插入消息成本 | 0.001 | — | — |

**结论**：索引层面没有「全表扫描 + 大排序」的结构性问题，唯一显著热点是 Q11（记忆按身份全量读取）
——它的成本不在索引缺失，而在**读取量本身**（每次生成都把该身份全部记忆读进 JVM 再过滤）。

## 三、候选索引取舍（实测，不是推测）

| 候选索引 | 受益查询 | 代价 / 风险 | 结论 |
| --- | --- | --- | --- |
| `memory_entries(identityId, updatedAt, id)` | Q11 4.033 → 3.366 ms（-16.5%），临时排序消失 | 写入代价不可测（I1 0.001 → 0.001） | **采纳**（已随 v18 落地） |
| `moments(identityId, createdAt, id)` | Q8 0.448 → 0.345 ms（-23.0%），排序消失；Q9/Q10 -3.5% / -4.2% | 同上，无写入影响 | **采纳**（已随 v18 落地） |
| `conversations(identityId, isPinned, updatedAt)` | Q1 0.031 → 0.026 ms（-16.1%） | **Q3 0.001 → 0.011 ms（计划退化：新索引无法满足仅按 updatedAt 排序，仍需临时排序）**；会话表规模小（180~数百） | **放弃**（收益微弱、计划退化、绝对耗时已被 0.01 ms 量级淹没） |
| `scheduled_messages(status, scheduledAtMillis, nextAttemptAtMillis)` | 调度轮询窄范围扫描 | 无 | **采纳**（已随 v18 落地） |

> 说明：Q5/Q6/Q14 在叠加候选索引后出现 +2.7%/+12%/+8% 的「变慢」，但执行计划未变、绝对差 <0.013 ms，
> 属于同计划下的计时噪声，不作为取舍依据。

**复核（2026-11-23，HEAD 含 v18 迁移后按 schema 版本重跑，25 轮中位数）**：
Q11 4.037 → 3.352 ms（-17.0%）、Q8 0.450 → 0.346 ms（-23.1%）、Q9 0.558 → 0.537 ms（-3.8%）、
Q10 0.377 → 0.370 ms（-1.9%）、Q17 0.273 → 0.019 ms（-93.0%）。与首次运行差异在计时噪声范围内，
执行计划一致（Q11/Q8 的 TEMP B-TREE 均消失）。

## 四、记忆读取：全量 vs 作用域下推（本次改造）

| 路径 | 中位 ms | 行数 | 说明 |
| --- | --- | --- | --- |
| Q16 旧：全量读入再在 Kotlin 侧过滤 | 4.560 | 5000 | `getMemories(identityId)` |
| Q17 新：作用域下推 + 注入上限 24 | 0.299 | 24 | `getScopedMemories(... LIMIT 24)`，-93.4% |
| Q18 新：作用域下推不限上限（虚拟手机语境） | 1.339 | 1236 | `LIMIT -1`，-70.6% |

语义等价校验：378 组（3 身份 × 9 角色 × 7 世界观 × 2 种 localOnly）× 每组比对「Kotlin 过滤结果」与
「SQL 结果」逐行含顺序，另校验 `LIMIT 24` 与 `take(24)` 一致 —— **378/378 PASS**。
JVM 实跑：`Migration17To18Test`、`memory_scope_check.py` 均已通过。

## 五、长会话读取（2 万条消息）

| 场景 | 中位 ms | 行数 | 计划 |
| --- | --- | --- | --- |
| L1 整段会话全量读（Flow 每次重新发射） | 15.60 | 20000 | messages(conversationId, createdAt)，无临时排序 |
| L2 单条插入后重读整段（流式输出节奏，采样 30 次） | 15.25 | ~20030 | 同 L1 |
| L3 最近 64 条（生成语境实际用量） | 0.049 | 64 | 同索引反向扫 |
| L4 分页窗口（尾页 200，未来 paging 形态） | 8.062 | 200 | conversationId 索引 + TEMP B-TREE |

**判断**：`ChatRepository.observeMessages` 订阅整段会话，流式生成时每插入一条都会重查全部消息；
2 万条会话的 SQLite 下限是 15 ms/次，叠加 Room 实体构造与列表 diff，实际开销更高。
**但**改成分页会改变「打开会话即可见全部历史」的现有行为与滚动锚点，且必须在设备上验证，
本轮**未实施**，只记录数据与方案（L4 已是可用形态：需把 `ORDER BY createdAt DESC` 改写为走复合索引）。

## 六、图片解码缓存

- 键 = `uri@目标尺寸@mtime-length`（文件型来源）；`content://` 等不可变来源不带标识。
- 同键并发只解码一次（SingleFlight，等待者锁内二次查缓存）。
- 覆盖率：RoleAvatar / AttachmentImage / 朋友圈 LocalImage 三处解码点。
- **未测**：真机滚动帧时间、解码耗时、位图峰值内存（无设备）。JVM 只能验证键语义与去重行为。

## 七、设备侧测试方案（模拟器可用后执行）

1. **迁移验收（必做）**
   - `gradle :app:connectedDebugAndroidTest` 跑 `Migration17To18AndroidTest`（MigrationTestHelper 校验 identityHash + 结构）。
   - 历史链路 v1→v18 需要先补齐 `schemas/1..16.json`：按版本 checkout 旧提交后用同一 `room.schemaLocation` 重新生成 KSP schema，再跑 `MigrationChainAndroidTest`。
   - 用 AVD 磁盘上已有的旧库（`~/.android/avd/DoubaoShot.avd`，v16 时代数据）做真实升级样本。
2. **列表/滚动**（Macrobenchmark `FrameTimingMetric`）
   - 场景：200 角色列表滚动、500 条朋友圈滚动、2 万条会话打开 + 快速滚动、头像密集页。
   - 输出：frameDurationCpuMs P50/P90/P99、`frameOverrunMs`。
3. **生成期**（Perfetto）
   - trace 采集：`adb shell perfetto -o /data/misc/perfetto-traces/trace -t 15s sched freq idle am wm gfx view binder_driver`。
   - 关注：流式输出期间主线程是否被 Room 全量重查阻塞、GC 抖动。
4. **冷启动**：`adb shell am start -W` 首帧时间，改造前后各 10 次取中位数。

## 八、未测清单（不得对外宣称已优化）

| 项目 | 状态 |
| --- | --- |
| 真机帧率 / 掉帧率 | 未测（无可用模拟器） |
| 图片解码 CPU 与内存峰值 | 未测 |
| JVM 侧 Room 实体构造成本 | 未测（现有测试栈无 Room 运行环境） |
| Room v1→v18 设备级真实升级 | 未测（测试代码已就位，等待设备） |
| 冷启动耗时 | 未测 |
