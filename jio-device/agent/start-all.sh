#!/data/data/com.termux/files/usr/bin/sh
# PDX Jio-box services starter (Termux on JMSC200A).
# Run manually:  sh /sdcard/pdx/start-all.sh
# Auto after reboot IF Termux:Boot is installed (~/.termux/boot/00-pdx.sh
# calls this same script). Idempotent: safe to run repeatedly.
mkdir -p ~/.ssh /sdcard/pdx
for k in /sdcard/pdx/pc_key.pub /sdcard/pdx/phone_key.pub; do
  [ -f "$k" ] && cat "$k" >> ~/.ssh/authorized_keys
done
chmod 700 ~/.ssh
[ -f ~/.ssh/authorized_keys ] && chmod 600 ~/.ssh/authorized_keys

pgrep -x sshd >/dev/null 2>&1 || sshd

if ! pgrep -f "[p]dx-heartbeat.py" >/dev/null 2>&1; then
  nohup python3 /sdcard/pdx-heartbeat.py --loop >> /sdcard/pdx/heartbeat.log 2>&1 &
fi

if ! curl -s -m 3 http://127.0.0.1:8000/ >/dev/null 2>&1; then
  (cd /sdcard && nohup python3 -m http.server 8000 >> /sdcard/pdx/http.log 2>&1 &)
fi

if ! pgrep -f "[c]ontrol_server.py" >/dev/null 2>&1; then
  setsid python3 /sdcard/pdx/control_server.py >> /sdcard/pdx/control.log 2>&1 < /dev/null &
fi
echo START_ALL_DONE
