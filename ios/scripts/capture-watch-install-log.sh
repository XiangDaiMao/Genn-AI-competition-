#!/bin/sh
# 手表安装失败时，从配对的 iPhone 上采集安装事务日志。
#
# 用法（设备已连线、已信任、已解锁）：
#   sh ios/scripts/capture-watch-install-log.sh [输出文件]
# 然后在 iPhone 的「Watch」App 里点一次「安装」，失败后再按 Ctrl-C。
#
# 关注点：appconduitd（配套安装）、installd（安装守护）、ACX（激活/配套）、
#         MIInstaller / Provisioning / 代码签名。
set -eu

out=${1:-watch-install-$(date +%Y%m%d-%H%M%S).log}
predicate='process CONTAINS[c] "appconduitd" OR process CONTAINS[c] "installd" OR process CONTAINS[c] "ACX" OR process CONTAINS[c] "MobileInstallation" OR subsystem CONTAINS[c] "provisioning" OR eventMessage CONTAINS[c] "ACXErrorDomain" OR eventMessage CONTAINS[c] "MIInstallerErrorDomain" OR eventMessage CONTAINS[c] "WatchKit"'

echo "可用设备："
xcrun devicectl list devices || true
echo

echo "开始采集。请在 iPhone 的 Watch App 里点击一次「安装」，观察失败后按 Ctrl-C 结束。"
echo "输出：$out"
echo

# devicectl 在 iOS 17+ 上提供设备侧日志流；旧系统上退化为 host 侧 log stream。
if xcrun devicectl device --help 2>&1 | grep -q "sysdiagnose"; then
    xcrun devicectl device sysdiagnose --help >/dev/null 2>&1 || true
fi

xcrun devicectl device process launch --console --terminate-existing --device "$(xcrun devicectl list devices 2>/dev/null | awk '/physical/ && /iPhone/{print $3; exit}')" com.apple.Bridge 2>/dev/null || true

# 主机侧聚合日志：iPhone 通过 CoreDevice 把 installd/appconduitd 事件转发到 host 时可在此看到。
log stream --style compact --predicate "$predicate" | tee "$out"

echo
echo "采集结束。重点在日志里搜：ACXErrorDomain / MIInstallerErrorDomain / Provisioning / code signature。"
echo "若日志为空，改用：xcrun devicectl device sysdiagnose <UDID>，从 sysdiagnose 的 logarchive 里按同样关键字过滤。"
