#!/usr/bin/env python3
"""长会话 / 大列表读取成本基准（JVM 侧无法直接测，先量清楚 SQLite 下限）。

背景：ChatRepository.observeMessages 订阅的是「整段会话」的 Flow，
每插入一条消息都会重新查询该会话的全部消息。会话越长，单条写入后的重建成本越高。
本脚本量化这条链路的 SQLite 下限：

  L1 整段会话全量读（= Flow 每次重新发射的内容）        N 条
  L2 单条插入后重新读整段（流式输出时的真实节奏）        采样 30 次
  L3 只取最近 64 条（生成语境实际需要的量）             64 条
  L4 分页窗口查询（若未来改成 windowed paging 的目标形态） LIMIT 200

未覆盖：JVM 侧 Room 实体构造与 Compose 列表 diff 成本（需要设备/JVM harness，此处不测）。

用法：
  python3 tools/perf/long_chat_bench.py \
      --impl app/build/generated/ksp/debug/kotlin/com/luma/local/data/db/AppDatabase_Impl.kt \
      --messages 20000
"""

from __future__ import annotations

import argparse
import json
import os
import sqlite3
import statistics
import sys
import time

import room_query_bench as bench

CONVERSATION_ID = 3
SAMPLE_INSERTS = 30


def timed(sql, conn, params=(), rounds=15):
    for _ in range(3):
        list(conn.execute(sql, params))
    samples = []
    for _ in range(rounds):
        started = time.perf_counter()
        rows = list(conn.execute(sql, params))
        samples.append((time.perf_counter() - started) * 1000)
    return statistics.median(samples), len(rows)


def explain(conn, sql, params=()):
    return [
        "%s%s" % (r[1], (" (%s)" % r[3]) if r[3] else "")
        for r in conn.execute("EXPLAIN QUERY PLAN " + sql, params).fetchall()
    ]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--impl", required=True)
    ap.add_argument("--messages", type=int, default=20000)
    ap.add_argument("--json")
    args = ap.parse_args()

    ddl = bench.load_ddl(args.impl)
    conn = bench.build_db(ddl)
    bench.seed(conn)

    # 把指定会话撑成超长会话：清掉原消息后批量灌入。
    conn.execute("DELETE FROM messages WHERE conversationId = ?", (CONVERSATION_ID,))
    now = int(time.time() * 1000)
    # 硬编码列名会随 schema 漂移，这里按真实表结构拼装：必填列显式给值，其余 NOT NULL 列补空值。
    info = conn.execute("PRAGMA table_info(messages)").fetchall()
    cols = [d[1] for d in info]
    required = {
        "conversationId": CONVERSATION_ID,
        "role": "assistant",
        "content": "",
        "createdAt": now,
        "isComplete": 1,
        "isError": 0,
        "attachmentUri": "",
    }
    for name in required:
        assert name in cols, "messages 表缺少列 %s（schema 已变化，请更新脚本）" % name
    for col in info:
        name, ctype, notnull, default = col[1], col[2], col[3], col[4]
        if name == "id" or default is not None or name in required:
            continue
        if notnull:
            required[name] = 0 if "INT" in ctype.upper() else ""
    wanted = list(required.keys())
    sql = "INSERT INTO messages (%s) VALUES (%s)" % (", ".join(wanted), ", ".join("?" for _ in wanted))
    conn.executemany(
        sql,
        [
            tuple(
                ("消息内容 %d 用于测量长会话读取成本" % i) if k == "content" else required[k]
                for k in wanted
            )
            for i in range(args.messages)
        ],
    )
    conn.commit()

    total = conn.execute("SELECT COUNT(*) FROM messages WHERE conversationId = ?", (CONVERSATION_ID,)).fetchone()[0]
    print("# 长会话读取基准（sqlite3 %s / python %s）" % (sqlite3.sqlite_version, sys.version.split()[0]))
    print("目标会话消息数 = %d\n" % total)

    full_sql = "SELECT * FROM messages WHERE conversationId = ? ORDER BY createdAt ASC, id ASC"
    result = []
    ms, n = timed(full_sql, conn, (CONVERSATION_ID,))
    print("| 场景 | 中位 ms | 行数 | 计划 |")
    print("| --- | --- | --- | --- |")
    plan = "<br>".join(explain(conn, full_sql, (CONVERSATION_ID,)))
    print("| L1 整段会话全量读（Flow 每次重新发射） | %.2f | %d | %s |" % (ms, n, plan))
    result.append({"name": "L1 整段会话全量读", "median_ms": ms, "rows": n})

    # L2：流式输出时每插入一条就重新发射整段
    samples = []
    for i in range(SAMPLE_INSERTS):
        conn.execute(sql, tuple(
            ("流式片段 %d" % i) if k == "content" else
            (now + args.messages + i) if k == "createdAt" else required[k]
            for k in wanted
        ))
        started = time.perf_counter()
        list(conn.execute(full_sql, (CONVERSATION_ID,)))
        samples.append((time.perf_counter() - started) * 1000)
    conn.commit()
    ms2 = statistics.median(samples)
    print("| L2 单条插入后重读整段（采样 %d 次） | %.2f | 约 %d | 同 L1 |" % (SAMPLE_INSERTS, ms2, total + SAMPLE_INSERTS))
    result.append({"name": "L2 插入后重读整段", "median_ms": ms2, "rows": total + SAMPLE_INSERTS})

    recent_sql = "SELECT * FROM messages WHERE conversationId = ? ORDER BY createdAt DESC, id DESC LIMIT 64"
    ms3, n3 = timed(recent_sql, conn, (CONVERSATION_ID,))
    plan3 = "<br>".join(explain(conn, recent_sql, (CONVERSATION_ID,)))
    print("| L3 最近 64 条（生成语境用量） | %.3f | %d | %s |" % (ms3, n3, plan3))
    result.append({"name": "L3 最近 64 条", "median_ms": ms3, "rows": n3})

    window_sql = (
        "SELECT * FROM messages WHERE conversationId = ? AND id < ? "
        "ORDER BY createdAt DESC, id DESC LIMIT 200"
    )
    last_id = conn.execute("SELECT MAX(id) FROM messages WHERE conversationId = ?", (CONVERSATION_ID,)).fetchone()[0]
    ms4, n4 = timed(window_sql, conn, (CONVERSATION_ID, last_id + 1))
    plan4 = "<br>".join(explain(conn, window_sql, (CONVERSATION_ID, last_id + 1)))
    print("| L4 分页窗口（尾页 200 条，未来 paging 形态） | %.3f | %d | %s |" % (ms4, n4, plan4))
    result.append({"name": "L4 分页窗口 200", "median_ms": ms4, "rows": n4})

    print("\n说明：以上均为 SQLite 层耗时下限；Room 实体构造、Compose 列表 diff 与实际帧时间未测（无可用设备）。")

    if args.json:
        os.makedirs(os.path.dirname(os.path.abspath(args.json)), exist_ok=True)
        json.dump({"sqlite": sqlite3.sqlite_version, "messages": total, "rows": result},
                  open(args.json, "w"), ensure_ascii=False, indent=2)
        print("JSON 已写入 %s" % args.json)


if __name__ == "__main__":
    main()
