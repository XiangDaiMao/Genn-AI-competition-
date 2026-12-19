#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""幂等地把新增 Swift 源文件登记进 Xcode 工程 ``project.pbxproj``。

本脚本是 ``ios/LumaLocal.xcodeproj/project.pbxproj`` 的**唯一变更通道**
（架构文档 §2.5）。它只做「行级文本插入」，在 4 个位置补齐：

1. ``PBXBuildFile`` section   —— ``<BUILD_ID> /* X.swift in Sources */ = {...};``
2. ``PBXFileReference`` section —— ``<REF_ID> /* X.swift */ = {...};``
3. 主 group ``58ACA7FC…`` 的 ``children = ( … )``
4. 主 target ``915B18D1…`` 的 ``files = ( … )``

保证（对应 §2.3）：

* 纯插入：除上述 4 处新行外，其余字节逐字不变；保留 ``// !$*UTF8*$!`` 头、
  ``objectVersion = 77``、全部既有 ID；``XCBuildConfiguration`` 与
  ``XCConfigurationList`` 段零改动。
* 确定性 ID：``sha256("LumaLocal|<role>|<rel>|<salt>")[:24].upper()``，
  与工程既有 ID 冲突时递增 salt。
* 幂等：4 处齐全的文件直接跳过；无任何新行时**不调用 write_text**，
  因此重复执行输出稳定且文件 mtime 不变。
* 子目录：``path`` 写相对 ``LumaLocal`` group 的路径，``sourceTree = "<group>"``，
  不新建 PBXGroup。

CLI::

    python3 ios/scripts/add_sources.py --plan       # 按 PLANNED_SOURCES 全量登记（允许文件未落盘）
    python3 ios/scripts/add_sources.py --check      # 只读校验；0 缺失退出 0
    python3 ios/scripts/add_sources.py              # 只登记磁盘上已存在的规划文件
    python3 ios/scripts/add_sources.py --dry-run    # 打印将插入的行，不写文件
    python3 ios/scripts/add_sources.py --prune      # 移除指向不存在文件的登记

仅依赖 Python 3 标准库。
"""

from __future__ import annotations

import argparse
import hashlib
import re
import sys
from pathlib import Path
from typing import Dict, List, Set, Tuple

# --------------------------------------------------------------------------- #
# 常量（与架构文档 §2.3 / §4.4 逐字一致）
# --------------------------------------------------------------------------- #

IOS_ROOT: Path = Path(__file__).resolve().parents[1]
PROJECT: Path = IOS_ROOT / "LumaLocal.xcodeproj" / "project.pbxproj"
SOURCE_ROOT: Path = IOS_ROOT / "LumaLocal"
GROUP_ID: str = "58ACA7FC6BA14D6B1379E9F1"   # /* LumaLocal */
PHASE_ID: str = "915B18D1BDC9DB56A6B4E8DA"   # /* Sources */ of LumaLocal target

PLANNED_SOURCES: List[str] = [
    "Theme/LumaTheme.swift",
    "Theme/LumaBackdrop.swift",
    "Theme/ChatAppearance.swift",
    "LiveActivity/ChatGenerationAttributes.swift",
    "LiveActivity/ChatGenerationActivity.swift",
    "LiveActivity/VoiceCallLiveActivityCenter.swift",
    "Identity/Identity.swift",
    "Identity/IdentityStore.swift",
    "Attachments/ImageAttachment.swift",
    "Attachments/AttachmentStore.swift",
    "Attachments/ImageAttachmentView.swift",
    "Attachments/AttachmentPicker.swift",
    "Moments/Moment.swift",
    "Moments/MomentsStore.swift",
    "Memory/MemoryModels.swift",
    "Cloud/GenerationParameters.swift",
    "Cloud/ConnectionTester.swift",
    "Markdown/MarkdownRenderer.swift",
    "Markdown/RichTextBlocks.swift",
    "UI/Chat/ConversationListScreen.swift",
    "UI/Chat/ChatScreen.swift",
    "UI/Chat/MessageBubble.swift",
    "UI/Chat/ChatComposer.swift",
    "UI/Chat/ChatWallpaperViews.swift",
    "UI/Chat/PhotoStackView.swift",
    "UI/Chat/MessageActions.swift",
    "UI/Personas/PersonasScreen.swift",
    "UI/Personas/PersonaEditor.swift",
    "UI/Personas/PersonaAvatarView.swift",
    "UI/Personas/PersonaPresets.swift",
    "UI/Connections/ConnectionsScreen.swift",
    "UI/Connections/ConnectionEditor.swift",
    "UI/Connections/ConnectionTestView.swift",
    "UI/Models/LocalModelsScreen.swift",
    "UI/Models/ModelDownloadsScreen.swift",
    "UI/Moments/MomentsScreen.swift",
    "UI/Moments/MemoryViews.swift",
    "UI/Moments/MomentComposer.swift",
    "Voice/OfflineSpeech.swift",
    "Voice/VoiceCallScreen.swift",
    "LiteRTInference.swift",
    "MembershipCodes.swift",
    "Moments/PortableZip.swift",
    "Moments/MomentBackup.swift",
    "UI/Moments/MomentBackupScreen.swift",
    "Voice/VoiceModelStore.swift",
    "Voice/VoskSpeech.swift",
    "L10n.swift",
    "AppLanguageStore.swift",
    "Siri/RoleMessagingIntents.swift",
    "Watch/WatchInbox.swift",
    "Watch/PhoneWatchSync.swift",
    # 语音通话闪退修复：纯逻辑状态机、只读环境体检、Objective-C 异常桥接。
    "Voice/VoiceCallState.swift",
    "Voice/VoiceCallKitCoordinator.swift",
    "Voice/VoiceEnvironmentProbe.swift",
    "Voice/VoiceAVFCatchException.m",
    "Incoming/IncomingCallModels.swift",
    "UI/Incoming/IncomingCallScreens.swift",
    # 批次 A：本地 Token 统计、世界观角色关系与群组、全量 ZIP 导入导出。
    "LocalTokenUsage.swift",
    "StoryWorldRelations.swift",
    "Moments/FullBackup.swift",
    "UI/Moments/StoryWorldViews.swift",
    # 批次 B：上下文感知帮助回复、自定义地点卡片、思维连接、续火花。
    "ChatInteractiveFeatures.swift",
    # 批次 C1：多角色 AI 群聊（IOS-QA-28）。
    "GroupChatModels.swift",
    "UI/Chat/GroupChatScreen.swift",
    # 批次 C2：角色「TA 的手机」虚拟手机系统（IOS-QA-29～31）。
    "VirtualPhoneModels.swift",
    "UI/Personas/VirtualPhoneScreens.swift",
    # 微信式聊天记录迁移（局域网扫码 + iCloud 云盘）与世界观二维码扫码导入。
    "Memory/WorldQRTransfer.swift",
    "Moments/ChatMigrationService.swift",
    "UI/Moments/WorldQRImportScreen.swift",
    "UI/Moments/ChatMigrationScreen.swift",
    # iOS 竞赛版版本开关（对齐 Android `domain/Edition.kt`）。
    "Edition.swift",
    # iOS 竞赛版端云协同路由、隐私脱敏还原、路由凭证与三场景演示。
    "EdgeCloudRouting.swift",
    "ExperimentMetrics.swift",
    "AgentSystem.swift",
    "LocalLoadGuard.swift",
    "UI/Competition/EdgeCloudSettingsScreen.swift",
]  # 原有清单 + 3 项语音修复 + 2 项 AI 主动来电 + 4 项批次 A + 批次 B + 批次 C1 + C2 + 4 项迁移与二维码导入 + 竞赛版模块

BUILD_FILE_BEGIN: str = "/* Begin PBXBuildFile section */"
BUILD_FILE_END: str = "/* End PBXBuildFile section */"
FILE_REF_BEGIN: str = "/* Begin PBXFileReference section */"
FILE_REF_END: str = "/* End PBXFileReference section */"

ID_PATTERN: re.Pattern[str] = re.compile(r"\b[0-9A-F]{24}\b")

# Objective-C 异常桥接：只给 LumaLocal 主 target 的 Debug / Release 加桥接头设置。
# 该设置同样由本脚本写入，保持「pbxproj 唯一变更通道」的约定。
BRIDGING_HEADER_SETTING: str = (
    '\t\t\tSWIFT_OBJC_BRIDGING_HEADER = '
    '"$(SRCROOT)/LumaLocal/Voice/VoiceAVFCatchException.h";\n'
)
APP_TARGET_CONFIG_IDS: Tuple[str, ...] = (
    "6FBCA297C4D842417DAF1C52",  # Debug
    "2F52FFD67FAE4405722E5283",  # Release
)

# 桌面图标下方显示的应用名（iPhone 与 Apple Watch 共用）。只改展示名，
# 不改 target / scheme / bundle id / 沙盒数据目录，老用户数据原样保留。
APP_DISPLAY_NAME: str = "Genn AI"
DISPLAY_NAME_PATTERN: re.Pattern[str] = re.compile(
    r"^(\s*INFOPLIST_KEY_CFBundleDisplayName = ).*;(\r?\n)$"
)


# --------------------------------------------------------------------------- #
# 数据结构
# --------------------------------------------------------------------------- #

class Bounds:
    """四个插入点以及两个 section 的行索引。

    Attributes:
        build_begin: ``/* Begin PBXBuildFile section */`` 行索引。
        build_end: ``/* End PBXBuildFile section */`` 行索引（插入点：之前）。
        ref_begin: ``/* Begin PBXFileReference section */`` 行索引。
        ref_end: ``/* End PBXFileReference section */`` 行索引（插入点：之前）。
        group_open: 主 group ``children = (`` 行索引。
        group_close: 对应 ``);`` 行索引（插入点：之前）。
        phase_open: 主 target ``files = (`` 行索引。
        phase_close: 对应 ``);`` 行索引（插入点：之前）。
    """

    def __init__(
        self,
        build_begin: int,
        build_end: int,
        ref_begin: int,
        ref_end: int,
        group_open: int,
        group_close: int,
        phase_open: int,
        phase_close: int,
    ) -> None:
        self.build_begin = build_begin
        self.build_end = build_end
        self.ref_begin = ref_begin
        self.ref_end = ref_end
        self.group_open = group_open
        self.group_close = group_close
        self.phase_open = phase_open
        self.phase_close = phase_close


class State:
    """单个规划文件在 4 处的登记状态。"""

    def __init__(
        self,
        ref_id: str,
        build_id: str,
        ref_line: bool,
        build_line: bool,
        group_child: bool,
        phase_file: bool,
    ) -> None:
        self.ref_id = ref_id
        self.build_id = build_id
        self.ref_line = ref_line
        self.build_line = build_line
        self.group_child = group_child
        self.phase_file = phase_file

    @property
    def complete(self) -> bool:
        """4 处是否齐全。"""
        return self.ref_line and self.build_line and self.group_child and self.phase_file

    def summary(self) -> str:
        """返回便于排障的短标记串。"""
        return "ref={} build={} child={} phase={}".format(
            int(self.ref_line), int(self.build_line),
            int(self.group_child), int(self.phase_file),
        )


# --------------------------------------------------------------------------- #
# 基础工具
# --------------------------------------------------------------------------- #

def basename(rel: str) -> str:
    """返回规划相对路径的文件名部分。"""
    return rel.rsplit("/", 1)[-1]


def planned_basenames() -> Set[str]:
    """返回全部规划文件名集合（31 个，互不重复）。"""
    return {basename(rel) for rel in PLANNED_SOURCES}


def is_script_line(line: str, basenames: Set[str]) -> bool:
    """判断一行是否由本脚本生成。

    本脚本生成的 4 类行都带有规划文件的 ``path`` 或 basename 注释；规划文件名
    与工程原有文件名互不重复，因此判定无歧义。把自有 ID 从碰撞集合中排除后，
    ``ident()`` 无论文件处于「已登记 / 半登记 / 已 prune」哪种状态，都会返回
    同一个 ID —— 这是可自愈幂等的关键。
    """
    for rel in PLANNED_SOURCES:
        if f"path = {rel};" in line:
            return True
    for base in basenames:
        if f"/* {base} in Sources */" in line or f"/* {base} */" in line:
            return True
    return False


def collect_existing_ids(lines: List[str], basenames: Set[str]) -> Set[str]:
    """收集「非本脚本生成」的既有 24 位 ID，作为 ident 的碰撞集合。"""
    all_ids: Set[str] = set()
    script_ids: Set[str] = set()
    for line in lines:
        found: Set[str] = set(ID_PATTERN.findall(line))
        if not found:
            continue
        all_ids |= found
        if is_script_line(line, basenames):
            script_ids |= found
    return all_ids - script_ids


def ident(rel: str, role: str, existing_ids: Set[str], assigned: Set[str]) -> str:
    """按 §2.3 生成确定性的 24 位大写十六进制 ID。

    Args:
        rel: 相对 ``LumaLocal`` group 的路径，如 ``UI/Chat/ChatScreen.swift``。
        role: ``"ref"``（PBXFileReference）或 ``"build"``（PBXBuildFile）。
        existing_ids: 工程内既有 ID，候选撞车时递增 salt。
        assigned: 本次运行已分配的 ID，避免本运行内重复。

    Returns:
        未被占用的 24 位大写十六进制字符串。
    """
    salt: int = 0
    while True:
        raw: bytes = f"LumaLocal|{role}|{rel}|{salt}".encode("utf-8")
        candidate: str = hashlib.sha256(raw).hexdigest()[:24].upper()
        if candidate not in existing_ids and candidate not in assigned:
            assigned.add(candidate)
            return candidate
        salt += 1


def read_lines() -> Tuple[str, List[str]]:
    """读取 pbxproj，返回原文与保留行尾的行列表。"""
    text: str = PROJECT.read_text(encoding="utf-8")
    return text, text.splitlines(keepends=True)


def section_bounds(lines: List[str], begin_marker: str, end_marker: str) -> Tuple[int, int]:
    """定位一个 ``/* Begin … */`` … ``/* End … */`` section 的起止行索引。"""
    begin: int = -1
    for index, line in enumerate(lines):
        if begin_marker in line:
            begin = index
            break
    if begin < 0:
        raise RuntimeError(f"找不到 section 起始标记: {begin_marker}")
    for index in range(begin + 1, len(lines)):
        if end_marker in lines[index]:
            return begin, index
    raise RuntimeError(f"找不到 section 结束标记: {end_marker}")


def object_list_bounds(lines: List[str], object_id: str, key: str) -> Tuple[int, int]:
    """定位 ``<object_id> … = {`` 内 ``key = (`` 与对应 ``);`` 的行索引。

    只匹配带 ``= {`` 的**对象定义行**，跳过 group children / buildPhases 中的
    引用行（它们只是 ``<ID> /* … */,``）。
    """
    start: int = -1
    for index, line in enumerate(lines):
        if object_id in line and "= {" in line:
            start = index
            break
    if start < 0:
        raise RuntimeError(f"找不到对象定义行: {object_id}")
    open_index: int = -1
    for index in range(start + 1, len(lines)):
        if lines[index].strip() == f"{key} = (":
            open_index = index
            break
    if open_index < 0:
        raise RuntimeError(f"对象 {object_id} 内找不到 {key} = (")
    for index in range(open_index + 1, len(lines)):
        if lines[index].strip() == ");":
            return open_index, index
    raise RuntimeError(f"对象 {object_id} 的 {key} 列表没有结束的 );")


def compute_bounds(lines: List[str]) -> Bounds:
    """一次性算出 4 个插入点。"""
    build_begin, build_end = section_bounds(lines, BUILD_FILE_BEGIN, BUILD_FILE_END)
    ref_begin, ref_end = section_bounds(lines, FILE_REF_BEGIN, FILE_REF_END)
    group_open, group_close = object_list_bounds(lines, GROUP_ID, "children")
    phase_open, phase_close = object_list_bounds(lines, PHASE_ID, "files")
    return Bounds(
        build_begin=build_begin,
        build_end=build_end,
        ref_begin=ref_begin,
        ref_end=ref_end,
        group_open=group_open,
        group_close=group_close,
        phase_open=phase_open,
        phase_close=phase_close,
    )


def registration_state(rel: str, lines: List[str], bounds: Bounds) -> State:
    """回读某个规划文件在 4 处的真实登记状态（ID 从文件里读，不重新计算）。"""
    base: str = basename(rel)
    ref_id: str = ""
    path_pattern = re.compile(rf"\bpath = {re.escape(rel)};")
    for index in range(bounds.ref_begin + 1, bounds.ref_end):
        if path_pattern.search(lines[index]):
            match = ID_PATTERN.search(lines[index])
            if match:
                ref_id = match.group(0)
            break

    build_id: str = ""
    if ref_id:
        needle: str = f"fileRef = {ref_id} "
        for index in range(bounds.build_begin + 1, bounds.build_end):
            if needle in lines[index]:
                match = ID_PATTERN.search(lines[index])
                if match:
                    build_id = match.group(0)
                break

    child_needle: str = f"{ref_id} /* {base} */," if ref_id else "\0never"
    phase_needle: str = (
        f"{build_id} /* {base} in Sources */," if build_id else "\0never"
    )
    group_child: bool = any(
        child_needle in lines[index]
        for index in range(bounds.group_open + 1, bounds.group_close)
    )
    phase_file: bool = any(
        phase_needle in lines[index]
        for index in range(bounds.phase_open + 1, bounds.phase_close)
    )
    return State(
        ref_id=ref_id,
        build_id=build_id,
        ref_line=bool(ref_id),
        build_line=bool(build_id),
        group_child=group_child,
        phase_file=phase_file,
    )


# --------------------------------------------------------------------------- #
# 四类插入行的生成（缩进严格照 §2.3）
# --------------------------------------------------------------------------- #

def make_build_line(rel: str, build_id: str, ref_id: str) -> str:
    """① PBXBuildFile 行。"""
    base: str = basename(rel)
    return (
        f"\t\t{build_id} /* {base} in Sources */ = "
        f"{{isa = PBXBuildFile; fileRef = {ref_id} /* {base} */; }};\n"
    )


def make_ref_line(rel: str, ref_id: str) -> str:
    """② PBXFileReference 行（path 相对 LumaLocal group）。

    Objective-C 实现文件必须使用 ``sourcecode.c.objc``，
    否则 Xcode 不会把它送进 clang 编译。
    """
    base: str = basename(rel)
    file_type: str = "sourcecode.c.objc" if rel.endswith(".m") else "sourcecode.swift"
    return (
        f"\t\t{ref_id} /* {base} */ = {{isa = PBXFileReference; "
        f'lastKnownFileType = {file_type}; path = {rel}; sourceTree = "<group>"; }};\n'
    )


def make_group_line(rel: str, ref_id: str) -> str:
    """③ 主 group children 行。"""
    return f"\t\t\t\t{ref_id} /* {basename(rel)} */,\n"


def make_phase_line(rel: str, build_id: str) -> str:
    """④ 主 target Sources phase files 行。"""
    return f"\t\t\t\t{build_id} /* {basename(rel)} in Sources */,\n"


# --------------------------------------------------------------------------- #
# 各模式实现
# --------------------------------------------------------------------------- #

def has_bridging_header(lines: List[str]) -> bool:
    """主 target 是否已配置 Swift ↔ Objective-C 桥接头。"""
    return any("SWIFT_OBJC_BRIDGING_HEADER" in line for line in lines)


def ensure_bridging_header(lines: List[str]) -> Tuple[List[str], int]:
    """在 LumaLocal 主 target 的 Debug / Release 配置里补齐桥接头设置（幂等）。"""
    if has_bridging_header(lines):
        return lines, 0
    inserted: int = 0
    for config_id in APP_TARGET_CONFIG_IDS:
        start = -1
        for index, line in enumerate(lines):
            if config_id in line and "= {" in line:
                start = index
                break
        if start < 0:
            continue
        build_open = -1
        for index in range(start + 1, len(lines)):
            if lines[index].strip() == "buildSettings = {":
                build_open = index
                break
        if build_open < 0:
            continue
        for index in range(build_open + 1, len(lines)):
            if lines[index].strip() == "};":
                lines.insert(index, BRIDGING_HEADER_SETTING)
                inserted += 1
                break
    return lines, inserted


def display_name_line(prefix: str, newline: str) -> str:
    """生成带引号的展示名设置行（名字含空格，必须加引号）。"""
    return f'{prefix}"{APP_DISPLAY_NAME}";{newline}'


def competition_config_ranges(lines: List[str]) -> List[Tuple[int, int]]:
    """返回包含 ``COMPETITION_EDITION`` 的构建配置块行范围（起止均含）。

    竞赛版 target 的应用名是「Genn AI 竞赛版」，不能被原版统一改名逻辑覆盖。
    """
    ranges: List[Tuple[int, int]] = []
    index: int = 0
    while index < len(lines):
        header = re.match(r"^\t\t([0-9A-F]{24}) /\* .* \*/ = \{\s*$", lines[index])
        if not header:
            index += 1
            continue
        end: int = index + 1
        while end < len(lines) and lines[end].rstrip("\r\n") != "\t\t};":
            end += 1
        block: List[str] = lines[index:end + 1]
        if any("COMPETITION_EDITION" in line for line in block):
            ranges.append((index, end))
        index = end + 1
    return ranges


def ensure_display_name(lines: List[str]) -> Tuple[List[str], int]:
    """把所有原版 target 的 CFBundleDisplayName 统一成 APP_DISPLAY_NAME（幂等）。"""
    changed: int = 0
    protected: Set[int] = set()
    for start, end in competition_config_ranges(lines):
        protected.update(range(start, end + 1))
    for index, line in enumerate(lines):
        if index in protected:
            continue
        match = DISPLAY_NAME_PATTERN.match(line)
        if not match:
            continue
        wanted: str = display_name_line(match.group(1), match.group(2))
        if line != wanted:
            lines[index] = wanted
            changed += 1
    return lines, changed


def display_name_drift(lines: List[str]) -> int:
    """只读统计：展示名与 APP_DISPLAY_NAME 不一致的行数。"""
    _, changed = ensure_display_name(list(lines))
    return changed


def check_mode(lines: List[str]) -> int:
    """--check：只读列出未登记文件；0 缺失返回 0，否则返回 1。"""
    bounds: Bounds = compute_bounds(lines)
    missing: List[Tuple[str, State]] = []
    for rel in PLANNED_SOURCES:
        state: State = registration_state(rel, lines, bounds)
        if not state.complete:
            missing.append((rel, state))
    bridge_missing: bool = not has_bridging_header(lines)
    name_drift: int = display_name_drift(lines)
    if missing:
        print(f"FAIL: {len(PLANNED_SOURCES) - len(missing)} sources registered, "
              f"{len(missing)} missing")
        for rel, state in missing:
            print(f"  MISSING {rel}  [{state.summary()}]")
    if bridge_missing:
        print("  MISSING SWIFT_OBJC_BRIDGING_HEADER (VoiceAVFCatchException.h)")
    if name_drift:
        print(f"  DRIFT {name_drift} CFBundleDisplayName setting(s) != \"{APP_DISPLAY_NAME}\"")
    if missing or bridge_missing or name_drift:
        return 1
    print(f"OK: {len(PLANNED_SOURCES)} sources registered, 0 missing")
    return 0


def target_sources(plan_mode: bool) -> List[str]:
    """确定本次要登记的文件列表。

    ``--plan`` 使用完整 PLANNED_SOURCES（允许文件尚未落盘）；默认模式只取
    磁盘上已存在且属于规划清单的 .swift，避免误登记其它工程师的临时文件（G3）。
    """
    if plan_mode:
        return list(PLANNED_SOURCES)
    return [rel for rel in PLANNED_SOURCES if (SOURCE_ROOT / rel).is_file()]


def build_insertions(
    targets: List[str],
    lines: List[str],
    bounds: Bounds,
) -> Tuple[Dict[int, List[str]], int]:
    """计算要插入的行，返回 ``{插入点索引: 行列表}`` 与已登记文件数。

    只补齐缺失的位置；4 处齐全的文件完全跳过，因此不会调用 ``ident()``，
    也不会产生任何写入 —— 这是幂等的保证。
    """
    existing_ids: Set[str] = collect_existing_ids(lines, planned_basenames())
    assigned: Set[str] = set()
    insertions: Dict[int, List[str]] = {}
    already: int = 0

    def add_at(index: int, line: str) -> None:
        insertions.setdefault(index, []).append(line)

    for rel in targets:
        state: State = registration_state(rel, lines, bounds)
        if state.complete:
            already += 1
            continue
        ref_id: str = state.ref_id or ident(rel, "ref", existing_ids, assigned)
        build_id: str = state.build_id or ident(rel, "build", existing_ids, assigned)
        if not state.build_line:
            add_at(bounds.build_end, make_build_line(rel, build_id, ref_id))
        if not state.ref_line:
            add_at(bounds.ref_end, make_ref_line(rel, ref_id))
        if not state.group_child:
            add_at(bounds.group_close, make_group_line(rel, ref_id))
        if not state.phase_file:
            add_at(bounds.phase_close, make_phase_line(rel, build_id))
    return insertions, already


def apply_insertions(lines: List[str], insertions: Dict[int, List[str]]) -> List[str]:
    """按索引降序插入，保证前面的索引不受影响。"""
    for index in sorted(insertions, reverse=True):
        lines[index:index] = insertions[index]
    return lines


def write_mode(plan_mode: bool, dry_run: bool) -> int:
    """--plan / 默认 / --dry-run 共用的登记流程。"""
    original_text, lines = read_lines()
    bounds: Bounds = compute_bounds(lines)
    targets: List[str] = target_sources(plan_mode)
    insertions, already = build_insertions(targets, lines, bounds)
    inserted: int = sum(len(chunk) for chunk in insertions.values())
    mode: str = "plan" if plan_mode else "default"

    bridge_would_insert: int = 0 if has_bridging_header(lines) else len(APP_TARGET_CONFIG_IDS)
    name_would_change: int = display_name_drift(lines)

    if dry_run:
        print(f"[dry-run:{mode}] targets={len(targets)} already_registered={already} "
              f"would_insert={inserted + bridge_would_insert} line(s)")
        for index in sorted(insertions, reverse=False):
            for line in insertions[index]:
                print(f"  @{index}: {line.rstrip(chr(10))}")
        if bridge_would_insert:
            print(f"  +{bridge_would_insert} SWIFT_OBJC_BRIDGING_HEADER setting(s)")
        if name_would_change:
            print(f"  ~{name_would_change} CFBundleDisplayName -> \"{APP_DISPLAY_NAME}\"")
        return 0

    if inserted == 0 and bridge_would_insert == 0 and name_would_change == 0:
        print(f"[{mode}] targets={len(targets)} already_registered={already} "
              f"inserted_lines=0 (no changes, file untouched)")
    else:
        new_lines: List[str] = apply_insertions(lines, insertions)
        new_lines, bridge_inserted = ensure_bridging_header(new_lines)
        new_lines, renamed = ensure_display_name(new_lines)
        new_text: str = "".join(new_lines)
        if new_text != original_text:
            PROJECT.write_text(new_text, encoding="utf-8")
        print(f"[{mode}] targets={len(targets)} already_registered={already} "
              f"inserted_lines={inserted + bridge_inserted} display_name_updated={renamed}")

    # 统一输出状态行：连跑两次该行逐字一致，便于幂等断言。
    _, after_lines = read_lines()
    after_bounds: Bounds = compute_bounds(after_lines)
    missing: int = sum(
        1 for rel in PLANNED_SOURCES
        if not registration_state(rel, after_lines, after_bounds).complete
    )
    registered: int = len(PLANNED_SOURCES) - missing
    print(f"OK: {registered} sources registered, {missing} missing")
    return 0 if missing == 0 else 1


def prune_mode() -> int:
    """--prune：移除指向「磁盘上不存在」的规划文件的 4 类登记行。"""
    original_text, lines = read_lines()
    stale: List[str] = [
        rel for rel in PLANNED_SOURCES if not (SOURCE_ROOT / rel).is_file()
    ]
    stale_bases: Dict[str, str] = {basename(rel): rel for rel in stale}

    def is_dangling(line: str) -> bool:
        for rel in stale:
            if f"path = {rel};" in line:
                return True
        for base, rel in stale_bases.items():
            if f"/* {base} in Sources */" in line or f"/* {base} */" in line:
                return True
        return False

    kept: List[str] = [line for line in lines if not is_dangling(line)]
    removed: int = len(lines) - len(kept)
    if removed == 0:
        print(f"[prune] 0 dangling line(s) removed (file untouched)")
        return 0
    new_text: str = "".join(kept)
    if new_text != original_text:
        PROJECT.write_text(new_text, encoding="utf-8")
    print(f"[prune] removed {removed} dangling line(s) for "
          f"{len(stale)} missing source file(s)")
    return 0


def parse_args(argv: List[str]) -> argparse.Namespace:
    """解析 CLI 参数。"""
    parser = argparse.ArgumentParser(
        description="幂等登记新增 Swift 源文件到 LumaLocal.xcodeproj（§2.3）",
    )
    parser.add_argument("--plan", action="store_true",
                        help="按 PLANNED_SOURCES 全量登记（允许文件暂不存在）")
    parser.add_argument("--check", action="store_true",
                        help="只读校验：列出未登记文件，0 缺失退出 0")
    parser.add_argument("--dry-run", action="store_true",
                        help="打印将插入的行，不写文件（可与 --plan 组合）")
    parser.add_argument("--prune", action="store_true",
                        help="移除指向不存在文件的登记（纠错/回滚）")
    return parser.parse_args(argv)


def main(argv: List[str]) -> int:
    """入口。模式优先级：--check > --prune > --dry-run/--plan/默认。"""
    args: argparse.Namespace = parse_args(argv)
    if not PROJECT.is_file():
        print(f"ERROR: 找不到工程文件 {PROJECT}", file=sys.stderr)
        return 2
    try:
        if args.check:
            _, lines = read_lines()
            return check_mode(lines)
        if args.prune:
            return prune_mode()
        return write_mode(plan_mode=args.plan, dry_run=args.dry_run)
    except RuntimeError as error:
        print(f"ERROR: {error}", file=sys.stderr)
        return 2


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
