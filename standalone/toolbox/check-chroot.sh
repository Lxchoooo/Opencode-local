set -euo pipefail
export PATH="$ANDROID_HOME/platform-tools:$PATH"
trap 'adb logcat -d -b all | grep -E "avc: denied|linux-test" | tail -20 || true' EXIT
adb push linux-test /data/local/tmp/linux-test
adb shell chmod 755 /data/local/tmp/linux-test
id=11223344556677889900aabbccddeeff
if adb shell /data/local/tmp/linux-test "$id" id; then echo 'unexpected non-root success'; exit 1; fi
# Resolve before switching identity, just as the app does before su.
ip=""
for i in {1..10}; do
  line=$(adb shell ping -c 1 -W 1 dl-cdn.alpinelinux.org 2>&1 || true)
  ip=$(sed -nE 's/^PING .*\(([0-9.]+)\).*/\1/p' <<<"$line")
  if [[ "$ip" =~ ^[0-9.]+$ ]]; then break; fi
  sleep 2
done
adb root
adb wait-for-device
adb shell id
adb shell getenforce
test "$(adb shell id -u | tr -d '\r')" = 0
run() { timeout 100 adb shell "/data/local/tmp/linux-test $id '$1'"; }
run 'set -e; id; test "$(id -u)" = 0; cat /etc/alpine-release; pwd; echo ok > proof; head -n1 /proc/stat'
run 'test "$(cat proof)" = ok && echo persisted'
if run 'exit 42'; then exit 1; else test "$?" = 42; fi
if adb shell cat /proc/self/mountinfo | grep "/oc-alpine-$id/"; then exit 1; fi
run 'apk --no-network info -e htop && htop --version'
run 'TERM=xterm htop -n 1 >/tmp/htop 2>&1 || { head -c 250 /tmp/htop; exit 1; }'
echo 'ROOT PASS'
if [[ "$ip" =~ ^[0-9.]+$ ]]; then
  timeout 100 adb shell "/data/local/tmp/linux-test $id 'apk --no-cache add tree && tree --version' $ip"
else
  run 'apk --no-cache add tree && tree --version'
fi
