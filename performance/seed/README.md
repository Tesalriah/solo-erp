# D-13 부하 검수 데이터

ERP 물류센터 1곳과 매장 3곳에 SKU 300개의 재고를 준비합니다. 완료된 POS 판매 6,000건과 출고된 Shop 주문 4,000건은 ERP의 원거래, 예약, 결제 참조와 일치합니다. SKU별 재고는 역사 판매를 차감한 상태에서 시작합니다.

PowerShell에서 저장소 루트로 이동한 뒤 전용 프로젝트를 시작합니다.

```powershell
$project = 'soloerp-d13-' + [Guid]::NewGuid().ToString('N').Substring(0, 8)
$envFile = Join-Path ([IO.Path]::GetTempPath()) "$project.env"
$names = 'ERP_DB_PASSWORD','ERP_MYSQL_ROOT_PASSWORD','POS_DB_PASSWORD','POS_MYSQL_ROOT_PASSWORD','SHOP_DB_PASSWORD','SHOP_MYSQL_ROOT_PASSWORD'
$names | ForEach-Object { "$_=" + [Guid]::NewGuid().ToString('N') } | Set-Content -LiteralPath $envFile
$compose = @('-p', $project, '--env-file', $envFile, '-f', 'docker-compose.yml', '-f', 'performance/seed/compose.no-host-ports.yml')
docker compose @compose up -d --build --wait erp-backend pos-backend shop-backend
.\performance\seed\Initialize-D13.ps1 -Project $project -SeedDate '2026-12-01'
```

`-SeedDate`를 생략하면 실행일의 UTC 날짜에서 7일 전을 사용합니다. 시드는 기준 날짜부터 약 6.4일간의 거래를 준비합니다. 같은 날짜와 새 검수 볼륨을 사용하면 같은 원장 해시를 얻습니다. 거래 원장과 재고 이력이 대조되면 스크립트가 건수·금액·해시를 출력합니다.

시드가 들어 있는 프로젝트에서 스크립트를 다시 실행하면 새 쓰기 전에 종료됩니다. 시나리오 시작 상태를 되돌릴 때는 새 검수 프로젝트를 만듭니다. 검수가 끝나면 위에서 생성한 고유 프로젝트의 컨테이너와 볼륨을 정리합니다.

```powershell
docker compose @compose down --volumes
Remove-Item -LiteralPath $envFile
```
