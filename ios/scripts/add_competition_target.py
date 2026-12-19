#!/usr/bin/env python3
# -*- coding: utf-8 -*-
"""为 iOS 工程添加「竞赛版」应用 target（对齐 Android ``competition`` 产品风味）。

只做行级文本插入，幂等：已存在 ``LumaLocalCompetition`` target 时不做任何修改。

产物：
- ``LumaLocalCompetition`` target：共享 ``LumaLocal`` 的全部源码 / 框架 / 资源，
  独立 bundle id（``$(LUMA_BUNDLE_ID_BASE).competition``）、应用名「Genn AI 竞赛版」、
  独立图标 ``AppIconCompetition``，并注入 ``COMPETITION_EDITION`` 编译条件；
- 不内嵌 Apple Watch 配套端与 Live Activity 扩展（避免与原版扩展 bundle id 冲突）；
- 共享 scheme ``LumaLocalCompetition``。

仅依赖 Python 3 标准库。
"""

from __future__ import annotations

import hashlib
import re
import sys
from pathlib import Path
from typing import Dict, List, Tuple

IOS_ROOT: Path = Path(__file__).resolve().parents[1]
PROJECT: Path = IOS_ROOT / "LumaLocal.xcodeproj" / "project.pbxproj"
SCHEME_DIR: Path = IOS_ROOT / "LumaLocal.xcodeproj" / "xcshareddata" / "xcschemes"
SCHEME_FILE: Path = SCHEME_DIR / "LumaLocalCompetition.xcscheme"

TARGET_NAME: str = "LumaLocalCompetition"

# 原版 LumaLocal target 及其构建阶段 / 配置 ID。
MAIN_TARGET_ID = "2442AC75A0C310300B879887"
MAIN_SOURCES_PHASE = "915B18D1BDC9DB56A6B4E8DA"
MAIN_FRAMEWORKS_PHASE = "3A2C2A0A26359029488A4CF3"
MAIN_RESOURCES_PHASE = "F34B2F9C503E4B76E4FD3608"
MAIN_EMBED_FRAMEWORKS_PHASE = "F34B2F9C503E4B76E4FD3613"
MAIN_DEBUG_CONFIG = "6FBCA297C4D842417DAF1C52"
MAIN_RELEASE_CONFIG = "2F52FFD67FAE4405722E5283"
PRODUCTS_GROUP_ID = "1E80E4F6FC176C0FEED48E38"
PROJECT_ID = "66B88E0B99E5D2CFE972106A"
MAIN_PRODUCT_REF = "0E671D2173AC3D3AFB495804"

ID_PATTERN = re.compile(r"\b[0-9A-F]{24}\b")


class Ids:
    """确定性 24 位大写十六进制 ID 生成器。"""

    def __init__(self, existing: set[str]) -> None:
        self.existing = existing
        self.assigned: set[str] = set()

    def make(self, role: str) -> str:
        salt = 0
        while True:
            raw = f"{TARGET_NAME}|{role}|{salt}".encode("utf-8")
            candidate = hashlib.sha256(raw).hexdigest()[:24].upper()
            if candidate not in self.existing and candidate not in self.assigned:
                self.assigned.add(candidate)
                return candidate
            salt += 1


def read_lines() -> List[str]:
    return PROJECT.read_text(encoding="utf-8").splitlines(keepends=True)


def find_section(lines: List[str], begin: str, end: str) -> Tuple[int, int]:
    b = next(i for i, line in enumerate(lines) if begin in line)
    e = next(i for i in range(b + 1, len(lines)) if end in lines[i])
    return b, e


def object_block(lines: List[str], object_id: str) -> Tuple[int, int]:
    """定位 ``<id> /* … */ = {`` 到对应 ``\t\t};`` 的行索引（含）。"""
    start = next(
        i for i, line in enumerate(lines)
        if line.startswith(f"\t\t{object_id} ") and "= {" in line
    )
    end = start + 1
    while lines[end].rstrip("\r\n") != "\t\t};":
        end += 1
    return start, end


def list_bounds(lines: List[str], object_id: str, key: str) -> Tuple[int, int]:
    start, end = object_block(lines, object_id)
    open_idx = next(
        i for i in range(start + 1, end) if lines[i].strip() == f"{key} = ("
    )
    close_idx = next(
        i for i in range(open_idx + 1, end) if lines[i].strip() == ");"
    )
    return open_idx, close_idx


def build_file_lines_by_id(lines: List[str]) -> Dict[str, str]:
    b, e = find_section(lines, "/* Begin PBXBuildFile section */", "/* End PBXBuildFile section */")
    mapping: Dict[str, str] = {}
    for line in lines[b + 1:e]:
        match = ID_PATTERN.search(line)
        if match and "isa = PBXBuildFile;" in line:
            mapping[match.group(0)] = line
    return mapping


def phase_build_ids(lines: List[str], phase_id: str) -> List[str]:
    """解析构建阶段 files 列表（兼容多行与单行内联两种写法）。"""
    start, end = object_block(lines, phase_id)
    for index in range(start + 1, end):
        if lines[index].strip().startswith("files = ("):
            if ");" in lines[index]:
                return ID_PATTERN.findall(lines[index])
            ids: List[str] = []
            for line in lines[index + 1:end]:
                if line.strip() == ");":
                    break
                match = ID_PATTERN.search(line)
                if match:
                    ids.append(match.group(0))
            return ids
    raise RuntimeError(f"找不到构建阶段 files 列表: {phase_id}")


def clone_build_files(ids: List[str], build_map: Dict[str, str], gen: Ids, role: str) -> Tuple[List[str], List[str]]:
    """为给定 build file ID 列表生成新 ID 与克隆后的 PBXBuildFile 行。"""
    new_ids: List[str] = []
    new_lines: List[str] = []
    for old_id in ids:
        original = build_map[old_id]
        new_id = gen.make(f"{role}:{old_id}")
        new_ids.append(new_id)
        new_lines.append(original.replace(old_id, new_id, 1))
    return new_ids, new_lines


def make_config_block(block: List[str], old_id: str, new_id: str, is_debug: bool) -> List[str]:
    text = "".join(block).replace(old_id, new_id, 1)
    lines = text.splitlines(keepends=True)
    out: List[str] = []
    replaced = {"icon": False, "name": False, "bundle": False, "version": False, "cond": False}
    for line in lines:
        stripped = line.strip()
        indent = line[: len(line) - len(line.lstrip("\t"))]
        newline = "\r\n" if line.endswith("\r\n") else "\n"
        if stripped == "ASSETCATALOG_COMPILER_APPICON_NAME = AppIcon;":
            out.append(f"{indent}ASSETCATALOG_COMPILER_APPICON_NAME = AppIconCompetition;{newline}")
            replaced["icon"] = True
            continue
        if stripped == 'INFOPLIST_KEY_CFBundleDisplayName = "Genn AI";':
            out.append(f'{indent}INFOPLIST_KEY_CFBundleDisplayName = "Genn AI 竞赛版";{newline}')
            replaced["name"] = True
            continue
        if stripped == 'PRODUCT_BUNDLE_IDENTIFIER = "$(LUMA_BUNDLE_ID_BASE)";':
            out.append(f'{indent}PRODUCT_BUNDLE_IDENTIFIER = "$(LUMA_BUNDLE_ID_BASE).competition";{newline}')
            replaced["bundle"] = True
            continue
        if stripped == "MARKETING_VERSION = 0.1.0;":
            out.append(f"{indent}MARKETING_VERSION = 0.11.3;{newline}")
            replaced["version"] = True
            continue
        out.append(line)
        if stripped == "SWIFT_VERSION = 6.0;":
            condition = '"DEBUG COMPETITION_EDITION"' if is_debug else "COMPETITION_EDITION"
            out.append(f"{indent}SWIFT_ACTIVE_COMPILATION_CONDITIONS = {condition};{newline}")
            replaced["cond"] = True
    if not all(replaced.values()):
        missing = [key for key, done in replaced.items() if not done]
        raise RuntimeError(f"主 target 配置块缺少预期设置：{missing}")
    return out


def scheme_text(target_id: str) -> str:
    return f'''<?xml version="1.0" encoding="UTF-8"?>
<Scheme
   LastUpgradeVersion = "1430"
   version = "1.7">
   <BuildAction
      parallelizeBuildables = "YES"
      buildImplicitDependencies = "YES"
      runPostActionsOnFailure = "NO">
      <BuildActionEntries>
         <BuildActionEntry
            buildForTesting = "YES"
            buildForRunning = "YES"
            buildForProfiling = "YES"
            buildForArchiving = "YES"
            buildForAnalyzing = "YES">
            <BuildableReference
               BuildableIdentifier = "primary"
               BlueprintIdentifier = "{target_id}"
               BuildableName = "{TARGET_NAME}.app"
               BlueprintName = "{TARGET_NAME}"
               ReferencedContainer = "container:LumaLocal.xcodeproj">
            </BuildableReference>
         </BuildActionEntry>
      </BuildActionEntries>
   </BuildAction>
   <TestAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      shouldUseLaunchSchemeArgsEnv = "YES"
      onlyGenerateCoverageForSpecifiedTargets = "NO">
      <MacroExpansion>
         <BuildableReference
            BuildableIdentifier = "primary"
            BlueprintIdentifier = "{target_id}"
            BuildableName = "{TARGET_NAME}.app"
            BlueprintName = "{TARGET_NAME}"
            ReferencedContainer = "container:LumaLocal.xcodeproj">
         </BuildableReference>
      </MacroExpansion>
      <Testables>
      </Testables>
   </TestAction>
   <LaunchAction
      buildConfiguration = "Debug"
      selectedDebuggerIdentifier = "Xcode.DebuggerFoundation.Debugger.LLDB"
      selectedLauncherIdentifier = "Xcode.DebuggerFoundation.Launcher.LLDB"
      launchStyle = "0"
      useCustomWorkingDirectory = "NO"
      ignoresPersistentStateOnLaunch = "NO"
      debugDocumentVersioning = "YES"
      debugServiceExtension = "internal"
      allowLocationSimulation = "YES">
      <BuildableProductRunnable
         runnableDebuggingMode = "0">
         <BuildableReference
            BuildableIdentifier = "primary"
            BlueprintIdentifier = "{target_id}"
            BuildableName = "{TARGET_NAME}.app"
            BlueprintName = "{TARGET_NAME}"
            ReferencedContainer = "container:LumaLocal.xcodeproj">
         </BuildableReference>
      </BuildableProductRunnable>
   </LaunchAction>
   <ProfileAction
      buildConfiguration = "Release"
      shouldUseLaunchSchemeArgsEnv = "YES"
      savedToolIdentifier = ""
      useCustomWorkingDirectory = "NO"
      debugDocumentVersioning = "YES">
      <BuildableProductRunnable
         runnableDebuggingMode = "0">
         <BuildableReference
            BuildableIdentifier = "primary"
            BlueprintIdentifier = "{target_id}"
            BuildableName = "{TARGET_NAME}.app"
            BlueprintName = "{TARGET_NAME}"
            ReferencedContainer = "container:LumaLocal.xcodeproj">
         </BuildableReference>
      </BuildableProductRunnable>
   </ProfileAction>
   <AnalyzeAction
      buildConfiguration = "Debug">
   </AnalyzeAction>
   <ArchiveAction
      buildConfiguration = "Release"
      revealArchiveInOrganizer = "YES">
   </ArchiveAction>
</Scheme>
'''


def main() -> int:
    lines = read_lines()
    text = "".join(lines)
    if f"/* {TARGET_NAME} */ = {{" in text and "isa = PBXNativeTarget;" in text:
        # 更精确：确认已存在同名 native target
        for i, line in enumerate(lines):
            if line.startswith(f"\t\t") and f"/* {TARGET_NAME} */ = {{" in line:
                if "isa = PBXNativeTarget;" in "".join(lines[i:i + 3]):
                    print(f"[competition] target {TARGET_NAME} already exists (no changes)")
                    return 0

    existing_ids = set(ID_PATTERN.findall(text))
    gen = Ids(existing_ids)
    build_map = build_file_lines_by_id(lines)

    target_id = gen.make("target")
    product_ref_id = gen.make("product-ref")
    config_list_id = gen.make("config-list")
    debug_config_id = gen.make("config-debug")
    release_config_id = gen.make("config-release")
    sources_phase_id = gen.make("phase-sources")
    frameworks_phase_id = gen.make("phase-frameworks")
    resources_phase_id = gen.make("phase-resources")
    embed_phase_id = gen.make("phase-embed-frameworks")

    # 克隆构建阶段条目
    sources_new_ids, sources_new_build_lines = clone_build_files(
        phase_build_ids(lines, MAIN_SOURCES_PHASE), build_map, gen, "src")
    frameworks_new_ids, frameworks_new_build_lines = clone_build_files(
        phase_build_ids(lines, MAIN_FRAMEWORKS_PHASE), build_map, gen, "fw")
    resources_new_ids, resources_new_build_lines = clone_build_files(
        phase_build_ids(lines, MAIN_RESOURCES_PHASE), build_map, gen, "res")
    embed_new_ids, embed_new_build_lines = clone_build_files(
        phase_build_ids(lines, MAIN_EMBED_FRAMEWORKS_PHASE), build_map, gen, "embed")

    # 克隆主 target 的 Debug / Release 配置块
    d_start, d_end = object_block(lines, MAIN_DEBUG_CONFIG)
    r_start, r_end = object_block(lines, MAIN_RELEASE_CONFIG)
    debug_block = make_config_block(lines[d_start:d_end + 1], MAIN_DEBUG_CONFIG, debug_config_id, True)
    release_block = make_config_block(lines[r_start:r_end + 1], MAIN_RELEASE_CONFIG, release_config_id, False)

    def phase_entries(new_ids: List[str], build_lines: List[str]) -> str:
        out = []
        for line in build_lines:
            # 从原始 PBXBuildFile 行还原注释文本
            comment = line.split("/* ", 1)[1].split(" */", 1)[0]
            new_id = ID_PATTERN.search(line).group(0)
            out.append(f"\t\t\t\t{new_id} /* {comment} */,\n")
        return "".join(out)

    insertions: List[Tuple[str, str]] = []  # (marker, content) 插入到 marker 行之前

    # PBXBuildFile 新条目
    insertions.append((
        "/* End PBXBuildFile section */",
        "".join(sources_new_build_lines + frameworks_new_build_lines
                + resources_new_build_lines + embed_new_build_lines),
    ))

    # 新 PBXFileReference（产品）
    insertions.append((
        "/* End PBXFileReference section */",
        f"\t\t{product_ref_id} /* {TARGET_NAME}.app */ = {{isa = PBXFileReference; includeInIndex = 0; "
        f"lastKnownFileType = wrapper.application; path = {TARGET_NAME}.app; sourceTree = BUILT_PRODUCTS_DIR; }};\n",
    ))

    # 新 PBXCopyFilesBuildPhase（Embed Frameworks）
    insertions.append((
        "/* End PBXCopyFilesBuildPhase section */",
        f"\t\t{embed_phase_id} /* Embed Frameworks */ = {{\n"
        f"\t\t\tisa = PBXCopyFilesBuildPhase;\n"
        f"\t\t\tbuildActionMask = 2147483647;\n"
        f'\t\t\tdstPath = "";\n'
        f"\t\t\tdstSubfolderSpec = 10;\n"
        f"\t\t\tfiles = ({phase_entries(embed_new_ids, embed_new_build_lines)});\n"
        f'\t\t\tname = "Embed Frameworks";\n'
        f"\t\t\trunOnlyForDeploymentPostprocessing = 0;\n"
        f"\t\t}};\n",
    ))

    # 新 PBXFrameworksBuildPhase
    insertions.append((
        "/* End PBXFrameworksBuildPhase section */",
        f"\t\t{frameworks_phase_id} /* Frameworks */ = {{\n"
        f"\t\t\tisa = PBXFrameworksBuildPhase;\n"
        f"\t\t\tbuildActionMask = 2147483647;\n"
        f"\t\t\tfiles = (\n{phase_entries(frameworks_new_ids, frameworks_new_build_lines)}"
        f"\t\t\t);\n"
        f"\t\t\trunOnlyForDeploymentPostprocessing = 0;\n"
        f"\t\t}};\n",
    ))

    # 新 PBXNativeTarget
    insertions.append((
        "/* End PBXNativeTarget section */",
        f"\t\t{target_id} /* {TARGET_NAME} */ = {{\n"
        f"\t\t\tisa = PBXNativeTarget;\n"
        f'\t\t\tbuildConfigurationList = {config_list_id} /* Build configuration list for PBXNativeTarget "{TARGET_NAME}" */;\n'
        f"\t\t\tbuildPhases = (\n"
        f"\t\t\t\t{sources_phase_id} /* Sources */,\n"
        f"\t\t\t\t{frameworks_phase_id} /* Frameworks */,\n"
        f"\t\t\t\t{embed_phase_id} /* Embed Frameworks */,\n"
        f"\t\t\t\t{resources_phase_id} /* Resources */,\n"
        f"\t\t\t);\n"
        f"\t\t\tbuildRules = (\n\t\t\t);\n"
        f"\t\t\tdependencies = (\n\t\t\t);\n"
        f"\t\t\tname = {TARGET_NAME};\n"
        f"\t\t\tpackageProductDependencies = (\n\t\t\t);\n"
        f"\t\t\tproductName = {TARGET_NAME};\n"
        f"\t\t\tproductReference = {product_ref_id} /* {TARGET_NAME}.app */;\n"
        f'\t\t\tproductType = "com.apple.product-type.application";\n'
        f"\t\t}};\n",
    ))

    # 新 PBXResourcesBuildPhase
    insertions.append((
        "/* End PBXResourcesBuildPhase section */",
        f"\t\t{resources_phase_id} /* Resources */ = {{\n"
        f"\t\t\tisa = PBXResourcesBuildPhase;\n"
        f"\t\t\tbuildActionMask = 2147483647;\n"
        f"\t\t\tfiles = (\n{phase_entries(resources_new_ids, resources_new_build_lines)}"
        f"\t\t\t);\n"
        f"\t\t\trunOnlyForDeploymentPostprocessing = 0;\n"
        f"\t\t}};\n",
    ))

    # 新 PBXSourcesBuildPhase
    insertions.append((
        "/* End PBXSourcesBuildPhase section */",
        f"\t\t{sources_phase_id} /* Sources */ = {{\n"
        f"\t\t\tisa = PBXSourcesBuildPhase;\n"
        f"\t\t\tbuildActionMask = 2147483647;\n"
        f"\t\t\tfiles = (\n{phase_entries(sources_new_ids, sources_new_build_lines)}"
        f"\t\t\t);\n"
        f"\t\t\trunOnlyForDeploymentPostprocessing = 0;\n"
        f"\t\t}};\n",
    ))

    # 新 XCBuildConfiguration
    insertions.append((
        "/* End XCBuildConfiguration section */",
        "".join(debug_block + release_block),
    ))

    # 新 XCConfigurationList
    insertions.append((
        "/* End XCConfigurationList section */",
        f'\t\t{config_list_id} /* Build configuration list for PBXNativeTarget "{TARGET_NAME}" */ = {{\n'
        f"\t\t\tisa = XCConfigurationList;\n"
        f"\t\t\tbuildConfigurations = (\n"
        f"\t\t\t\t{debug_config_id} /* Debug */,\n"
        f"\t\t\t\t{release_config_id} /* Release */,\n"
        f"\t\t\t);\n"
        f"\t\t\tdefaultConfigurationIsVisible = 0;\n"
        f"\t\t\tdefaultConfigurationName = Release;\n"
        f"\t\t}};\n",
    ))

    # 按标记行插入
    for marker, content in insertions:
        marker_idx = next(i for i, line in enumerate(lines) if marker in line)
        lines[marker_idx:marker_idx] = [content]

    # Products group 增加产品引用
    _, products_close = list_bounds(lines, PRODUCTS_GROUP_ID, "children")
    lines[products_close:products_close] = [
        f"\t\t\t\t{product_ref_id} /* {TARGET_NAME}.app */,\n"
    ]

    # PBXProject targets 增加新 target
    _, targets_close = list_bounds(lines, PROJECT_ID, "targets")
    lines[targets_close:targets_close] = [
        f"\t\t\t\t{target_id} /* {TARGET_NAME} */,\n"
    ]

    PROJECT.write_text("".join(lines), encoding="utf-8")

    SCHEME_DIR.mkdir(parents=True, exist_ok=True)
    SCHEME_FILE.write_text(scheme_text(target_id), encoding="utf-8")
    print(f"[competition] added target {TARGET_NAME} ({target_id})")
    print(f"[competition] scheme written: {SCHEME_FILE.relative_to(IOS_ROOT)}")
    return 0


if __name__ == "__main__":
    sys.exit(main())
