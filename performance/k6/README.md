# D-13 기본 재고 조회 검수

[D-13 시드](../seed/README.md)의 격리 Compose를 사용합니다. ERP가 발급한 재고 조회 전용 토큰으로 네 장소와 300개 SKU를 순회합니다. 읽기 전용 계정은 실행 중에만 활성화합니다.

ERP 이미지가 시작되기 전에 전용 JWT 키를 준비합니다. 이미 실행 중인 격리 프로젝트라면 같은 Compose 인수로 ERP를 재기동합니다.

```powershell
$rsa = [Security.Cryptography.RSA]::Create(2048)
try {
    $env:ERP_INTEGRATION_JWT_PRIVATE_KEY = [Convert]::ToBase64String($rsa.ExportPkcs8PrivateKey())
} finally {
    $rsa.Dispose()
}
$env:ERP_INTEGRATION_JWT_ISSUER = 'https://erp.d13.invalid'
docker compose @compose up -d --build --wait erp-backend pos-backend shop-backend
Remove-Item Env:ERP_INTEGRATION_JWT_PRIVATE_KEY, Env:ERP_INTEGRATION_JWT_ISSUER
```

PowerShell 7에서 스모크를 먼저 실행합니다. 격리 ERP MySQL에 시드를 적용한 후 명령을 실행합니다.

```powershell
.\performance\k6\Run-InventoryRead.ps1 -Project $project -Smoke
.\performance\k6\Run-InventoryRead.ps1 -Project $project
```

스모크는 5초 동안 초당 1회, 기본 조회는 60초 동안 초당 10회 실행합니다. P95 500ms 미만, 시스템 실패율 1% 미만, 누락 0건과 실제 조회 요청 수 5건 또는 600건을 판정합니다. 실행기의 iteration 수는 별도로 기록합니다. 토큰 발급은 측정 전에 수행합니다. 각 요청에서 장소, SKU, 가용수량과 예약 가능 여부를 확인합니다.

결과 디렉터리에는 `summary.json`, `raw.jsonl`, `verification.json`이 저장됩니다. `verification.json`에는 시작·종료 UTC 시각과 재고·예약·판매·출고 이력이 동일한지 기록됩니다. [`-ResultRoot`](Run-InventoryRead.ps1)로 저장 위치를 지정할 수 있습니다.

모니터링 프로필을 함께 실행했다면 Grafana에서 `verification.json`의 UTC 구간을 선택해 ERP HTTP 요청률, 지연, JVM과 DB 연결을 대조합니다. 이 시나리오는 D-13 기본 조회에 해당합니다.

공식 실행 이미지와 부하 실행 방식은 아래 문서를 참고합니다.

- [k6 v2.4.0 릴리스](https://github.com/grafana/k6/releases/tag/v2.4.0)
- [k6 일정 도착률 실행기](https://grafana.com/docs/k6/latest/using-k6/scenarios/executors/constant-arrival-rate/)
