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


## T-20 POS 동시 판매와 동일 결제 재전송

매 실행에는 새 [D-13 격리 Compose 프로젝트](../seed/README.md)를 사용합니다. 위 JWT 키와 함께 아래 테스트용 서비스 자격 증명을 같은 PowerShell 세션에 설정합니다. Compose가 시작할 때 ERP와 POS가 이를 읽고, 실행기는 검수 구간에만 ERP 측 서비스 계정과 POS 직원을 활성화합니다.

```powershell
$env:ERP_POS_CLIENT_ID = 'd13-t20-pos'
$env:ERP_POS_CLIENT_SECRET = [Convert]::ToHexString([Security.Cryptography.RandomNumberGenerator]::GetBytes(32))
# 격리 Compose를 시작하고 D-13 시드를 적용한 뒤 실행합니다.
try {
    .\performance\k6\Run-PosSaleContention.ps1 -Project $project
} finally {
    Remove-Item Env:ERP_POS_CLIENT_ID, Env:ERP_POS_CLIENT_SECRET
}
```

실행기는 격리 MySQL에서 대상 SKU의 매장 재고를 5개로 설정하고 첫 판매 요청 12건을 보냅니다. 성공 5건과 재고 부족 7건을 요구하며, 성공한 거래마다 동일 요청 재전송, 동일 키에 다른 수량 충돌, 동시 결제 재전송의 응답을 확인합니다. 종료 후 ERP와 POS의 판매·예약·결제·전송 기록을 대조합니다.

`summary.json`, `raw.jsonl`, `verification.json`에 실행 결과를 저장합니다. 검증 결과에는 k6 타임스탬프에서 계산한 판매 생성 요청의 최대 동시 수와 최종 실재고·예약재고 및 매출 대조 결과가 포함됩니다. `-ResultRoot`로 저장 위치를 지정할 수 있습니다.

## T-21 POS 플랫폼·가상 스레드 비교

[D-13 시드](../seed/README.md)를 사용합니다. 호스트 포트를 제거하는 D-13 오버레이와 `compose.pos-thread-compare.yml`을 모니터링 Compose 위에 적용합니다. 모니터링용 비밀번호를 준비하고, `ERP_POS_CLIENT_ID=d13-t21-pos`와 32바이트를 16진수로 생성한 `ERP_POS_CLIENT_SECRET`을 검수 환경에 설정합니다. ERP 서비스 JWT 키를 준비하고 `T21_POS_VIRTUAL=false`로 시작합니다. 사용 중인 프로젝트와 Prometheus·Grafana 포트 및 수집 서브넷이 겹치면 별도 값을 지정합니다.

```powershell
$compose = @('-p', $project, '--env-file', $envFile, '-f', 'docker-compose.yml',
    '-f', 'docker-compose.monitoring.yml', '-f', 'performance/seed/compose.no-host-ports.yml',
    '-f', 'performance/k6/compose.pos-thread-compare.yml', '--profile', 'monitoring')
docker compose @compose up -d --build --wait erp-backend pos-backend shop-backend prometheus grafana
.\performance\seed\Initialize-D13.ps1 -Project $project -SeedDate '2026-12-01'
.\performance\k6\Run-PosThreadComparison.ps1 -Project $project -EnvFile $envFile -Smoke
.\performance\k6\Run-PosThreadComparison.ps1 -Project $project -EnvFile $envFile
```

같은 POS 이미지와 ERP·Shop 프로세스 및 3개 MySQL 볼륨을 사용합니다. POS만 설정별로 다시 기동합니다. POS 한도는 CPU 2개, 메모리 1 GiB, JVM 힙 256–512 MiB, HikariCP 최대 10개입니다. 플랫폼 모드의 Tomcat 작업 스레드 상한은 200개입니다. 권한을 제한한 임시 직원으로 로그인하여 ERP에 연동되는 매장 재고 조회를 호출합니다. POS의 실제 MVC 요청 스레드 유형은 검수 프로필의 보호된 Prometheus 카운터에서 확인합니다.

스모크는 초당 2건을 양쪽에서 실행합니다. 본 실험은 플랫폼·가상·가상·플랫폼·플랫폼·가상 순서로 실행합니다. 각 반복에서 초당 10·50·100건을 10초 워밍업과 20초 측정으로 실행합니다. 측정 중 P95 1초 미만, 시스템 실패율 1% 미만, 누락 0건, 카운터의 스레드 유형과 세 MySQL 원장 체크섬 일치를 확인합니다.

실행 단위로 k6 원본·요약, Prometheus 원본, 컨테이너 자원 표본과 검증 결과가 저장됩니다. `runs.json`은 모든 반복을 모으며 `environment.json`은 이미지와 실행 환경을 기록합니다. 결과 폴더는 `-ResultRoot`로 지정합니다. Grafana에서는 `verification.json`의 측정 UTC 범위를 선택해 POS와 ERP 지표를 대조합니다.

- [Spring Boot 4 가상 스레드 설정](https://docs.spring.io/spring-boot/4.0/reference/features/spring-application.html#features.spring-application.virtual-threads)
- [k6 일정 도착률 실행기](https://grafana.com/docs/k6/latest/using-k6/scenarios/executors/constant-arrival-rate/)

2026-12-18 검수 결과와 POS 기본값 결정은 [ADR](ADR-pos-virtual-threads.md)에 기록했습니다.
