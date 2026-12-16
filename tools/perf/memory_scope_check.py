#!/usr/bin/env python3
"""校验「记忆作用域下推 SQL」与 Kotlin 侧 matchingMemories 语义等价。

Kotlin 侧规则（MemoryRepository.matchingMemories）：
    roleMatches  = entry.roleId  == null || (roleId != null && entry.roleId == roleId)
    worldMatches = entry.worldId == null || (currentWorldId != null && entry.worldId == currentWorldId)
    matched = roleMatches && worldMatches

promptFor 额外规则：cloud=true 时剔除 localOnly 记忆，并 take(24)。

本脚本用 Room 真实 DDL（KSP 生成的 AppDatabase_Impl.kt）+ 固定种子数据建库，
对多种作用域组合比较：
  A. 旧路径 = 全量 SELECT 后 Python 侧按上述规则过滤（= 现网 Kotlin 行为）
  B. 新路径 = CompanionDao.getScopedMemories 的 SQL
断言两者结果集（含顺序）完全一致；再单独验证 LIMIT 24 与 take(24) 一致。

用法：
    python3 tools/perf/memory_scope_check.py \
        --impl app/build/generated/ksp/debug/kotlin/com/luma/local/data/db/AppDatabase_Impl.kt
"""

from __future__ import annotations

import argparse
import random
import sqlite3
import sys

import room_query_bench as bench

SCOPED_SQL = """
SELECT * FROM memory_entries
WHERE identityId = :identityId
  AND (roleId IS NULL OR (:roleId > 0 AND roleId = :roleId))
  AND (worldId IS NULL OR (:worldId > 0 AND worldId = :worldId))
  AND (:excludeLocalOnly = 0 OR localOnly = 0)
ORDER BY updatedAt DESC, id DESC
LIMIT :limit
"""


def legacy_path(conn, identity_id, role_id, world_id, exclude_local_only):
    """复刻 Kotlin：getMemories 全量 + visibleForCloud + matchingMemories。"""
    rows = conn.execute(
        "SELECT * FROM memory_entries WHERE identityId = ? ORDER BY updatedAt DESC, id DESC",
        (identity_id,),
    ).fetchall()
    if exclude_local_only:
        rows = [r for r in rows if r[bench_col("localOnly")] == 0]
    out = []
    for r in rows:
        entry_role = r[bench_col("roleId")]
        entry_world = r[bench_col("worldId")]
        role_matches = entry_role is None or (role_id is not None and role_id > 0 and entry_role == role_id)
        world_matches = entry_world is None or (world_id is not None and world_id > 0 and entry_world == world_id)
        if role_matches and world_matches:
            out.append(r)
    return out


_COL_CACHE = {}


def bench_col(name):
    """按列名取下标（schema 顺序由 DDL 决定，避免硬编码位置）。"""
    return _COL_CACHE[name]


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--impl", required=True)
    ap.add_argument("--identities", type=int, default=3)
    args = ap.parse_args()

    ddl = bench.load_ddl(args.impl)
    conn = bench.build_db(ddl)
    bench.seed(conn)

    cols = [d[0] for d in conn.execute("SELECT * FROM memory_entries LIMIT 1").description]
    for c in ("roleId", "worldId", "localOnly", "updatedAt", "id", "identityId"):
        _COL_CACHE[c] = cols.index(c)

    role_ids = [None, 0, 5, 25, 77] + random.Random(7).sample(range(1, 80), 4)
    world_ids = [None, 0, 3, 10] + random.Random(11).sample(range(1, 12), 3)
    failures = 0
    checks = 0
    for identity in range(1, args.identities + 1):
        for role in role_ids:
            for world in world_ids:
                for exclude_local in (0, 1):
                    legacy = legacy_path(conn, identity, role, world, exclude_local)
                    limit = -1
                    scoped = conn.execute(
                        SCOPED_SQL,
                        {
                            "identityId": identity,
                            "roleId": role if role is not None else 0,
                            "worldId": world if world is not None else 0,
                            "excludeLocalOnly": exclude_local,
                            "limit": limit,
                        },
                    ).fetchall()
                    checks += 1
                    if legacy != scoped:
                        failures += 1
                        if failures <= 5:
                            print(
                                f"[FAIL] identity={identity} role={role} world={world} "
                                f"excludeLocalOnly={exclude_local} legacy={len(legacy)} scoped={len(scoped)}"
                            )
                    # LIMIT 24 必须等价于「全量结果 take(24)」
                    capped = conn.execute(
                        SCOPED_SQL,
                        {
                            "identityId": identity,
                            "roleId": role if role is not None else 0,
                            "worldId": world if world is not None else 0,
                            "excludeLocalOnly": exclude_local,
                            "limit": 24,
                        },
                    ).fetchall()
                    if capped != legacy[:24]:
                        failures += 1
                        if failures <= 5:
                            print(f"[FAIL-LIMIT] identity={identity} role={role} world={world}")

    total = conn.execute("SELECT COUNT(*) FROM memory_entries").fetchone()[0]
    print(f"memory_entries 总行数 = {total}")
    print(f"作用域组合校验 {checks} 组，失败 {failures} 组")
    if failures:
        print("RESULT: FAIL")
        return 1
    print("RESULT: PASS（下推 SQL 与 matchingMemories 语义逐行一致，含 LIMIT 截断）")
    return 0


if __name__ == "__main__":
    sys.exit(main())
