ADB="${ADB:-E:/AndroidDev/sdk/platform-tools/adb.exe}"
export MSYS_NO_PATHCONV=1
echo "=== 任务列表 ==="
"$ADB" logcat -c
"$ADB" shell "am broadcast -a com.wb.ffdecor.DUMP" >/dev/null 2>&1
sleep 3
"$ADB" logcat -d -v time 2>/dev/null | grep -E "FFDECOR" | grep -E "TASK |caption"
echo "=== 截图 ==="
"$ADB" shell screencap -p /data/local/tmp/cap.png
ROOT="$(cd "$(dirname "$0")/../.." && pwd)"
"$ADB" pull /data/local/tmp/cap.png "$ROOT/build-out/caption_test.png" | tail -1
