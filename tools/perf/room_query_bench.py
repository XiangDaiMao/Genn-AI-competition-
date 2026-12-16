#!/usr/bin/env python3
"""
Room v17 查询基准（可复现）

做法：
1. 从 KSP 生成的 AppDatabase_Impl.kt 里读取真实的 v17 建表 / 建索引语句（不手抄 schema，避免漂移）；
2. 生成固定种子的合成数据（消息 2 万、记忆 1.5 万、朋友圈 500 等）；
3. 逐条执行 DAO 里真实使用的 SQL，先 EXPLAIN QUERY PLAN 看扫描/排序，再取多次运行中位数计时；
4. 支持叠加「候选索引」再跑同一组查询，并额外测量插入消息的成本，用数据判断是否值得加索引。

用法：
  python3 tools/perf/room_query_bench.py --impl app/build/generated/ksp/debug/kotlin/com/luma/local/data/db/AppDatabase_Impl.kt
  python3 tools/perf/room_query_bench.py --impl ... --candidate-index      # 叠加候选索引对比
  python3 tools/perf/room_query_bench.py --impl ... --json out.json
"""

import argparse
import json
import os
import random
import re
import sqlite3
import statistics
import sys
import tempfile
import time

# 候选索引：仅在基准判定「确有全表扫描 + 排序」后才考虑进入实体与迁移。
CANDIDATE_INDEXES = [
    ("index_conversations_identityId_isPinned_updatedAt",
     "CREATE INDEX IF NOT EXISTS `index_conversations_identityId_isPinned_updatedAt` "
     "ON `conversations` (`identityId`, `isPinned`, `updatedAt`)"),
    ("index_memory_entries_identityId_updatedAt",
     "CREATE INDEX IF NOT EXISTS `index_memory_entries_identityId_updatedAt` "
     "ON `memory_entries` (`identityId`, `updatedAt`)"),
    ("index_moments_identityId_createdAt",
     "CREATE INDEX IF NOT EXISTS `index_moments_identityId_createdAt` "
     "ON `moments` (`identityId`, `createdAt`)"),
]


def load_schema_ddl(schema_path):
    """从 Room 导出的 schema JSON 读取建表/索引 DDL（版本对应、可长期复现）。

    直接读当前 AppDatabase_Impl 只能测“这一版”的索引；要证明 v17→v18 的收益，
    必须分别用 schemas/17.json 与 schemas/18.json 各建一个库。
    """
    data = json.load(open(schema_path, encoding="utf-8"))
    database = data["database"]
    statements = []
    for entity in database["entities"]:
        table = entity["tableName"]
        statements.append(entity["createSql"].replace("${TABLE_NAME}", table))
        for index in entity.get("indices", []):
            # Room schema 里索引用 ${TABLE_NAME} 占位，执行前必须替换成真实表名。
            statements.append(index["createSql"].replace("${TABLE_NAME}", table))
    if not statements:
        raise SystemExit("schema 中没有 DDL：%s" % schema_path)
    return statements


def load_ddl(impl_path):
    text = open(impl_path, encoding="utf-8").read()
    statements = []
    for raw in re.findall(r'execSQL\("((?:[^"\\]|\\.)*)"', text, re.S):
        sql = raw.replace('\\n', '\n').replace('\\"', '"').replace('\\\\', '\\')
        if re.match(r'\s*CREATE (TABLE|INDEX|UNIQUE INDEX)', sql, re.I):
            statements.append(sql.strip())
    if not statements:
        raise SystemExit("未能从生成文件里解析出建表语句：%s" % impl_path)
    return statements


def build_db(ddl, extra_indexes=()):
    conn = sqlite3.connect(":memory:")
    conn.execute("PRAGMA foreign_keys=OFF")
    for stmt in ddl:
        conn.execute(stmt)
    for _, stmt in extra_indexes:
        conn.execute(stmt)
    return conn


def seed(conn):
    rng = random.Random(20261123)
    now = 1_760_000_000_000

    conn.executemany(
        "INSERT INTO user_identities (id,name,avatarUri,bio,createdAt,updatedAt) VALUES (?,?,?,?,?,?)",
        [(i, "身份%d" % i, "", "", now, now) for i in range(1, 4)],
    )
    conn.executemany(
        "INSERT INTO roles (id,name,avatarUri,bio,background,personality,languageStyle,"
        "relationships,worldview,systemPrompt,memory,greeting,defaultModelId,modelSource,"
        "cloudProviderId,cloudModel,promptPresetId,createdAt,updatedAt) "
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?,?)",
        [(i, "角色%d" % i, "", "", "", "", "", "", "", "", "", "", 0, "global", "", "", 0, now, now)
         for i in range(1, 81)],
    )
    # 每个身份 60 个会话，其中 12 个置顶
    conversations = []
    cid = 1
    for identity in (1, 2, 3):
        for k in range(60):
            conversations.append((cid, "会话%d" % cid, now - k * 1000, now - k * 1000,
                                  rng.randint(1, 80), identity, 1 if k < 12 else 0, 0))
            cid += 1
    conn.executemany(
        "INSERT INTO conversations (id,title,createdAt,updatedAt,roleId,identityId,isPinned,isUnread) "
        "VALUES (?,?,?,?,?,?,?,?)", conversations)

    # 2 万条消息，分布不均：前 20 个会话各 600 条，其余均摊
    messages = []
    mid = 1
    for conversation_id in range(1, 181):
        count = 600 if conversation_id <= 20 else 60
        base = now - count * 1000
        for k in range(count):
            content = "消息内容 %d-%d " % (conversation_id, k) + ("长文本" * rng.randint(1, 30))
            messages.append((mid, conversation_id, "user" if k % 2 == 0 else "assistant",
                            content, base + k * 1000, 1, 0, "", 0, "", "", "",
                            1 if k % 7 == 0 else 0))
            mid += 1
    conn.executemany(
        "INSERT INTO messages (id,conversationId,role,content,createdAt,isComplete,isError,"
        "attachmentUri,localOnly,thinking,thinkingProvider,reaction,scheduledMessageId) "
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", messages)

    # 记忆：每个身份 5000 条
    memories = []
    mem_id = 1
    for identity in (1, 2, 3):
        for k in range(5000):
            role = rng.randint(1, 80) if k % 3 else None
            world = rng.randint(1, 10) if k % 5 == 0 else None
            memories.append((mem_id, identity, world, role, "标题%d" % k, "记忆正文" * rng.randint(1, 20),
                             "manual", 1 if k % 11 == 0 else 0, now - k * 100, now - k * 100))
            mem_id += 1
    conn.executemany(
        "INSERT INTO memory_entries (id,identityId,worldId,roleId,title,content,source,localOnly,"
        "createdAt,updatedAt) VALUES (?,?,?,?,?,?,?,?,?,?)", memories)

    # 朋友圈：每个身份 500 条
    moments = []
    moment_id = 1
    for identity in (1, 2, 3):
        for k in range(500):
            moments.append((moment_id, "ai" if k % 2 else "user", rng.randint(0, 80),
                            "动态内容" * rng.randint(1, 6), "", now - k * 500, identity, 0, "",
                            "everyone", "", ""))
            moment_id += 1
    conn.executemany(
        "INSERT INTO moments (id,authorType,roleId,content,imageUris,createdAt,identityId,"
        "targetRoleId,locationName,visibility,visibleRoleIds,mentionedRoleIds) "
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?)", moments)

    comments = []
    likes = []
    for i in range(1, 2500):
        m = rng.randint(1, 1500)
        comments.append((i, m, "ai", rng.randint(0, 80), "评论" * rng.randint(1, 5), now - i * 100))
    seen_likes = set()
    i = 0
    while len(likes) < 2000:
        i += 1
        m = rng.randint(1, 1500)
        role = rng.randint(1, 80)
        key = (m, "role", role)
        if key in seen_likes:
            continue
        seen_likes.add(key)
        likes.append((i, m, "role", role, now - i * 100))
    conn.executemany(
        "INSERT INTO moment_comments (id,momentId,authorType,roleId,content,createdAt) VALUES (?,?,?,?,?,?)",
        comments)
    conn.executemany(
        "INSERT INTO moment_likes (id,momentId,actorType,roleId,createdAt) VALUES (?,?,?,?,?)", likes)

    # 世界观
    conn.executemany(
        "INSERT INTO story_worlds (id,identityId,title,description,relationsJson,groupsJson) "
        "VALUES (?,?,?,?,?,?)",
        [(i, ((i - 1) % 3) + 1, "世界观%d" % i, "", "", "") for i in range(1, 11)])
    members = []
    for role in range(1, 81):
        members.append((((role - 1) % 3) + 1, role, ((role - 1) % 10) + 1))
    conn.executemany(
        "INSERT INTO story_world_members (identityId,roleId,worldId) VALUES (?,?,?)", members)

    whispers = []
    for i in range(1, 501):
        whispers.append((i, rng.randint(1, 3), rng.randint(1, 80), "悄悄话" * rng.randint(1, 4), now - i * 100))
    conn.executemany(
        "INSERT INTO private_whispers (id,identityId,roleId,content,createdAt) VALUES (?,?,?,?,?)",
        whispers)

    groups = []
    for i in range(1, 31):
        groups.append((i, "群%d" % i, "1,2,3", "sequential", rng.randint(1, 3),
                      1 if i % 5 == 0 else 0, now - i, now - i))
    conn.executemany(
        "INSERT INTO group_conversations (id,title,memberIds,replyMode,identityId,isPinned,createdAt,updatedAt) "
        "VALUES (?,?,?,?,?,?,?,?)", groups)
    group_messages = []
    gmid = 1
    for gid in range(1, 31):
        for k in range(160):
            group_messages.append((gmid, gid, "persona" if k % 2 else "user", rng.randint(1, 80),
                                  "角色%d" % rng.randint(1, 80), "群消息" * rng.randint(1, 4),
                                  now - (160 - k) * 1000, 1, 0, 0, "", "", ""))
            gmid += 1
    conn.executemany(
        "INSERT INTO group_messages (id,conversationId,senderKind,personaId,speakerName,text,createdAt,"
        "isComplete,isError,localOnly,mentionedPersonaIds,thinking,thinkingProvider) "
        "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", group_messages)

    scheduled = []
    for i in range(1, 501):
        scheduled.append((i, rng.randint(1, 3), rng.randint(1, 80), "chat", "pending",
                          now + i * 1000, 1, i, now, "", ""))
    cols = "id,identityId,roleId,kind,status,scheduledAtMillis,enabled,scheduledMessageId,createdAt,lastError,dedupeKey"
    placeholders = ",".join("?" * 11)
    try:
        conn.executemany("INSERT INTO scheduled_messages (%s) VALUES (%s)" % (cols, placeholders), scheduled)
    except sqlite3.OperationalError:
        pass  # 列名随迁移演进，基准不依赖该表
    conn.commit()


QUERIES = [
    ("Q1 会话列表(按身份,置顶/更新时间)", """
        SELECT * FROM conversations WHERE identityId = 1
        ORDER BY isPinned DESC, updatedAt DESC
    """, ()),
    ("Q2 会话摘要(3 个相关子查询)", """
        SELECT c.id AS id, c.title AS title, c.updatedAt AS updatedAt, c.roleId AS roleId,
               c.isPinned AS isPinned, c.isUnread AS isUnread,
               (SELECT m.content FROM messages m WHERE m.conversationId = c.id AND m.content != ''
                 ORDER BY m.createdAt DESC, m.id DESC LIMIT 1) AS preview,
               (SELECT m.role FROM messages m WHERE m.conversationId = c.id AND m.content != ''
                 ORDER BY m.createdAt DESC, m.id DESC LIMIT 1) AS previewRole,
               (SELECT COUNT(*) FROM messages m WHERE m.conversationId = c.id) AS messageCount
        FROM conversations c WHERE c.identityId = 1
        ORDER BY c.isPinned DESC, c.updatedAt DESC
    """, ()),
    ("Q3 最近会话(按身份,取 1)", """
        SELECT * FROM conversations WHERE identityId = 1
        ORDER BY updatedAt DESC LIMIT 1
    """, ()),
    ("Q4 角色最近会话", """
        SELECT * FROM conversations WHERE roleId = 5 AND identityId = 1
        ORDER BY updatedAt DESC LIMIT 1
    """, ()),
    ("Q5 整段消息(按会话,升序)", """
        SELECT * FROM messages WHERE conversationId = 3 ORDER BY createdAt ASC, id ASC
    """, ()),
    ("Q6 最近 64 条消息", """
        SELECT * FROM messages WHERE conversationId = 3 ORDER BY createdAt DESC, id DESC LIMIT 64
    """, ()),
    ("Q7 定时消息幂等校验", """
        SELECT COUNT(*) FROM messages WHERE conversationId = 3 AND scheduledMessageId = 0
    """, ()),
    ("Q8 朋友圈列表(按身份)", """
        SELECT * FROM moments WHERE identityId = 1 ORDER BY createdAt DESC, id DESC
    """, ()),
    ("Q9 朋友圈评论(身份子查询)", """
        SELECT * FROM moment_comments
        WHERE momentId IN (SELECT id FROM moments WHERE identityId = 1)
        ORDER BY createdAt ASC, id ASC
    """, ()),
    ("Q10 朋友圈点赞(身份子查询)", """
        SELECT * FROM moment_likes
        WHERE momentId IN (SELECT id FROM moments WHERE identityId = 1)
        ORDER BY createdAt ASC
    """, ()),
    ("Q11 记忆列表(按身份)", """
        SELECT * FROM memory_entries WHERE identityId = 1 ORDER BY updatedAt DESC, id DESC
    """, ()),
    ("Q12 私语列表(身份+角色)", """
        SELECT * FROM private_whispers WHERE identityId = 1 AND roleId = 5 ORDER BY id DESC
    """, ()),
    ("Q13 群聊列表(按身份)", """
        SELECT * FROM group_conversations WHERE identityId = 1
        ORDER BY isPinned DESC, updatedAt DESC
    """, ()),
    ("Q14 群消息(按会话)", """
        SELECT * FROM group_messages WHERE conversationId = 4 ORDER BY createdAt ASC, id ASC
    """, ()),
    ("Q15 角色所属世界观(连接查询)", """
        SELECT w.* FROM story_worlds w JOIN story_world_members m ON w.id = m.worldId
        WHERE w.identityId = 1 AND m.identityId = 1 AND m.roleId = 5
    """, ()),
    # P1 记忆作用域下推：三条同语义查询，对比「全量读入内存再过滤」与「SQLite 侧过滤」的成本。
    ("Q16 记忆(旧:全量读入再过滤 身份1/角色25/无世界观)", """
        SELECT * FROM memory_entries WHERE identityId = 1 ORDER BY updatedAt DESC, id DESC
    """, ()),
    ("Q17 记忆(新:作用域下推+注入上限24)", """
        SELECT * FROM memory_entries
        WHERE identityId = 1
          AND (roleId IS NULL OR (25 > 0 AND roleId = 25))
          AND (worldId IS NULL OR (0 > 0 AND worldId = 0))
          AND (1 = 0 OR localOnly = 0)
        ORDER BY updatedAt DESC, id DESC LIMIT 24
    """, ()),
    ("Q18 记忆(新:作用域下推 不限上限,供虚拟手机)", """
        SELECT * FROM memory_entries
        WHERE identityId = 1
          AND (roleId IS NULL OR (25 > 0 AND roleId = 25))
          AND (worldId IS NULL OR (0 > 0 AND worldId = 0))
          AND (1 = 0 OR localOnly = 0)
        ORDER BY updatedAt DESC, id DESC LIMIT -1
    """, ()),
]

PLAN_ONLY = [
    ("P1 清空会话消息", "DELETE FROM messages WHERE conversationId = 3"),
    ("P2 删除某身份会话", "DELETE FROM conversations WHERE identityId = 3"),
    ("P3 更新消息正文", "UPDATE messages SET content = 'x', isComplete = 1, isError = 0 WHERE id = 42"),
    ("P4 更新会话时间戳", "UPDATE conversations SET updatedAt = 1 WHERE id = 7"),
    ("P5 按角色解绑会话", "UPDATE conversations SET roleId = 0 WHERE roleId = 5"),
]


def explain(conn, sql):
    rows = conn.execute("EXPLAIN QUERY PLAN " + sql.strip()).fetchall()
    return ["%s%s" % (r[1], (" (%s)" % r[3]) if r[3] else "") for r in rows]


def timed(conn, sql, params=(), rounds=25):
    # 预热
    for _ in range(3):
        list(conn.execute(sql, params))
    samples = []
    for _ in range(rounds):
        started = time.perf_counter()
        list(conn.execute(sql, params))
        samples.append((time.perf_counter() - started) * 1000)
    return statistics.median(samples), min(samples), max(samples)


def measure_insert_cost(conn, rounds=200):
    """插入一条消息的平均耗时：用来量化新增索引带来的写入代价。"""
    global_dummy = 100000
    samples = []
    for i in range(rounds):
        msg_id = global_dummy + i
        payload = (msg_id, 999, "user", "插入成本测试", 1_760_000_000_000 + i, 1, 0, "", 0, "", "", "", 0)
        started = time.perf_counter()
        conn.execute(
            "INSERT INTO messages (id,conversationId,role,content,createdAt,isComplete,isError,"
            "attachmentUri,localOnly,thinking,thinkingProvider,reaction,scheduledMessageId) "
            "VALUES (?,?,?,?,?,?,?,?,?,?,?,?,?)", payload)
        samples.append((time.perf_counter() - started) * 1000)
    conn.commit()
    return statistics.median(samples)


def run_suite(ddl, extra_indexes, label):
    conn = build_db(ddl, extra_indexes)
    seed(conn)
    rows = []
    for name, sql, params in QUERIES:
        plan = explain(conn, sql)
        median, best, worst = timed(conn, sql, params)
        rows.append({"suite": label, "name": name, "plan": plan,
                     "median_ms": round(median, 3), "min_ms": round(best, 3), "max_ms": round(worst, 3),
                     "rows": len(list(conn.execute(sql, params)))})
    for name, sql in PLAN_ONLY:
        rows.append({"suite": label, "name": name, "plan": explain(conn, sql) + ["(仅计划，不执行)"],
                     "median_ms": None, "min_ms": None, "max_ms": None, "rows": None})
    insert_cost = measure_insert_cost(conn)
    rows.append({"suite": label, "name": "I1 插入消息成本", "plan": [],
                 "median_ms": round(insert_cost, 3), "min_ms": None, "max_ms": None, "rows": None})
    conn.close()
    return rows


def print_rows(rows):
    print("| 查询 | 耗时(中位 ms) | 命中行 | 查询计划 |")
    print("| --- | --- | --- | --- |")
    for r in rows:
        ms = "-" if r["median_ms"] is None else ("%.3f" % r["median_ms"])
        count = "-" if r["rows"] is None else str(r["rows"])
        plan = "<br>".join(r["plan"]).replace("|", "\\|") or "-"
        print("| %s | %s | %s | %s |" % (r["name"], ms, count, plan))


def main():
    parser = argparse.ArgumentParser()
    parser.add_argument("--impl", help="KSP 生成的 AppDatabase_Impl.kt 路径（只测当前版本时使用）")
    parser.add_argument("--baseline-schema", help="基线版本 schema JSON，例如 schemas/…/17.json")
    parser.add_argument("--candidate-schema", help="候选版本 schema JSON，例如 schemas/…/18.json")
    parser.add_argument("--candidate-index", action="store_true", help="在当前 DDL 上叠加候选索引后再跑一轮")
    parser.add_argument("--json", help="把结果写入 JSON 文件")
    args = parser.parse_args()

    if args.baseline_schema:
        ddl = load_schema_ddl(args.baseline_schema)
        baseline_label = "v17 schema"
    elif args.impl:
        ddl = load_ddl(args.impl)
        baseline_label = "当前 Impl"
    else:
        parser.error("必须提供 --baseline-schema 或 --impl")
    print("# Room 查询基准（sqlite3 %s / python %s，基线=%s）\n" % (
        sqlite3.sqlite_version, sys.version.split()[0], baseline_label))

    baseline = run_suite(ddl, (), "baseline")
    print("## 现状（当前索引）\n")
    print_rows(baseline)

    all_rows = list(baseline)
    if args.candidate_schema:
        candidate = run_suite(load_schema_ddl(args.candidate_schema), (), "candidate")
        print("\n## 候选 schema（v18）\n")
        print_rows(candidate)
        print("\n## 差异（候选 − 基线，负数=更快）\n")
        print("| 查询 | 基线 ms | 候选 ms | 变化 |")
        print("| --- | --- | --- | --- |")
        base_by_name = {r["name"]: r for r in baseline}
        for r in candidate:
            b = base_by_name.get(r["name"])
            if not b or r["median_ms"] is None or b["median_ms"] is None:
                continue
            delta = r["median_ms"] - b["median_ms"]
            pct = (delta / b["median_ms"] * 100) if b["median_ms"] else 0
            print("| %s | %.3f | %.3f | %+.3f ms (%+.1f%%) |" % (r["name"], b["median_ms"], r["median_ms"], delta, pct))
        all_rows += candidate
    elif args.candidate_index:
        candidate = run_suite(ddl, CANDIDATE_INDEXES, "candidate")
        print("\n## 叠加候选索引\n")
        print_rows(candidate)
        print("\n## 差异（候选 − 现状，负数=更快）\n")
        print("| 查询 | 现状 ms | 候选 ms | 变化 |")
        print("| --- | --- | --- | --- |")
        base_by_name = {r["name"]: r for r in baseline}
        for r in candidate:
            b = base_by_name.get(r["name"])
            if not b or r["median_ms"] is None or b["median_ms"] is None:
                continue
            delta = r["median_ms"] - b["median_ms"]
            pct = (delta / b["median_ms"] * 100) if b["median_ms"] else 0
            print("| %s | %.3f | %.3f | %+.3f ms (%+.1f%%) |" % (r["name"], b["median_ms"], r["median_ms"], delta, pct))
        all_rows += candidate

    if args.json:
        os.makedirs(os.path.dirname(os.path.abspath(args.json)), exist_ok=True)
        json.dump({"sqlite": sqlite3.sqlite_version, "rows": all_rows}, open(args.json, "w"),
                  ensure_ascii=False, indent=2)
        print("\nJSON 已写入 %s" % args.json)


if __name__ == "__main__":
    main()
