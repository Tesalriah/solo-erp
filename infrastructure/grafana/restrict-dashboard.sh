#!/bin/sh
set -eu

ready=/tmp/soloerp-dashboard-restricted
rm -f "$ready"
password=$(cat /run/secrets/grafana_operator_password)
folder=soloerp-ops-folder

/run.sh &
grafana_pid=$!
stop_grafana() {
  kill -TERM "$grafana_pid" 2>/dev/null || true
  wait "$grafana_pid" || true
}
trap 'stop_grafana; exit 0' TERM INT

# Grafana가 폴더를 준비하면 기본 Viewer·Editor 권한을 제거하고 운영자 연결을 허용한다.
attempt=0
while [ "$attempt" -lt 30 ] && kill -0 "$grafana_pid" 2>/dev/null; do
  if curl --fail --silent --max-time 4 \
    --user "$GF_SECURITY_ADMIN_USER:$password" \
    --header 'Content-Type: application/json' \
    --data '{"items":[]}' \
    --output /dev/null \
    "http://127.0.0.1:3000/api/folders/$folder/permissions"; then
    touch "$ready"
    wait "$grafana_pid"
    exit $?
  fi
  attempt=$((attempt + 1))
  sleep 2
done

echo "Grafana 운영 폴더 권한을 설정하지 못했습니다." >&2
stop_grafana
exit 1
