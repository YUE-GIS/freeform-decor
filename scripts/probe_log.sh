#!/bin/bash
# 读取探针日志：只在 SystemUI 重启后有一次输出，重启后立刻跑这个。
ADB="${ADB:-E:/AndroidDev/sdk/platform-tools/adb.exe}"
export MSYS_NO_PATHCONV=1

echo "=== FFDECOR 日志 ==="
"$ADB" logcat -d -v time 2>/dev/null | grep -E "FFDECOR" | tail -80

echo
echo "=== 模块是否被 LSPosed 加载（log.old/log 目录里找）==="
"$ADB" shell "su -c 'ls -t /data/adb/lspd/log/ 2>/dev/null | head -3'"
