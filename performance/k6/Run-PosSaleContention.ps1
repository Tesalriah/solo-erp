param(
    [Parameter(Mandatory)]
    [ValidatePattern('^soloerp-d13-[a-z0-9][a-z0-9-]*$')]
    [string]$Project,
    [string]$ResultRoot = [IO.Path]::GetTempPath()
)

$ErrorActionPreference = 'Stop'
if ($env:ERP_POS_CLIENT_ID -ne 'd13-t20-pos' -or [string]::IsNullOrWhiteSpace($env:ERP_POS_CLIENT_SECRET)) {
    throw '격리 Compose와 같은 T-20 POS 서비스 계정 설정이 필요합니다.'
}
$network = "${Project}_integration"
$networkInfo = docker network inspect --format '{{index .Labels "com.docker.compose.project"}} {{.Internal}}' $network
if ($LASTEXITCODE -ne 0 -or $networkInfo -ne "$Project true") { throw 'D-13 내부 네트워크를 확인해 주세요.' }

$db = @{}
foreach ($system in @('erp','pos')) {
    $matches = @(docker ps -q --filter "label=com.docker.compose.project=$Project" --filter "label=com.docker.compose.service=$system-db")
    if ($LASTEXITCODE -ne 0 -or $matches.Count -ne 1 -or $matches[0] -notmatch '^[a-f0-9]{12,64}$') {
        throw "$system 검수 DB 컨테이너 한 개가 필요합니다."
    }
    $db[$system] = $matches[0]
}
function Invoke-FixtureSql([string]$System, [string]$Sql) {
    $reader = 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --batch --skip-column-names --user "$MYSQL_USER" "$MYSQL_DATABASE"'
    $result = $Sql | docker exec -i $db[$System] sh -c $reader
    if ($LASTEXITCODE -ne 0) { throw "$System 검수 DB 명령이 실패했습니다." }
    $result
}
function New-FixturePasswordHash([string]$Secret) {
    $salt = [Security.Cryptography.RandomNumberGenerator]::GetBytes(16)
    $key = [Security.Cryptography.Rfc2898DeriveBytes]::Pbkdf2($Secret,$salt,310000,
        [Security.Cryptography.HashAlgorithmName]::SHA256,32)
    [Convert]::ToHexString([byte[]]($salt+$key)).ToLowerInvariant()
}
if ((Invoke-FixtureSql 'erp' 'SELECT COUNT(*) FROM sales WHERE recognized_at IS NOT NULL;') -ne '10000' -or
    (Invoke-FixtureSql 'pos' "SELECT COUNT(*) FROM sales WHERE external_transaction_id LIKE 'D13-T20-%';") -ne '0') {
    throw 'T-20은 새 D-13 검수 시드에서 실행해 주세요.'
}

$staffSecret = [guid]::NewGuid().ToString('N')
$staffHash = New-FixturePasswordHash $staffSecret
$clientHash = New-FixturePasswordHash $env:ERP_POS_CLIENT_SECRET
$stockScope = @'
FROM inventory i JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
WHERE l.code='D13-STORE-1' AND v.sku_code='D13-TS-001'
'@
$originalStock = Invoke-FixtureSql 'erp' "SELECT i.on_hand_quantity,i.reserved_quantity $stockScope;"
if ($originalStock -notmatch '^\d+\t0$') { throw '대상 SKU 초기 재고를 확인할 수 없습니다.' }

# 검수 SKU 한 곳의 재고만 5개로 줄이고 POS 매장과 연동 권한은 기존 인증 경로로 검증한다.
$erpSeed = @"
START TRANSACTION;
UPDATE inventory i JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
SET i.on_hand_quantity=5 WHERE l.code='D13-STORE-1' AND v.sku_code='D13-TS-001';
INSERT INTO integration_client(client_id,secret_hash,source_system) VALUES ('d13-t20-pos','$clientHash','POS');
INSERT INTO integration_client_scope(integration_client_id,scope)
SELECT id,'pos-staff:read' FROM integration_client WHERE client_id='d13-t20-pos'
UNION ALL SELECT id,'catalog:read' FROM integration_client WHERE client_id='d13-t20-pos'
UNION ALL SELECT id,'reservations:write' FROM integration_client WHERE client_id='d13-t20-pos'
UNION ALL SELECT id,'sales:write' FROM integration_client WHERE client_id='d13-t20-pos'
UNION ALL SELECT id,'sales:read' FROM integration_client WHERE client_id='d13-t20-pos';
INSERT INTO integration_client_location(integration_client_id,location_id)
SELECT c.id,l.id FROM integration_client c CROSS JOIN location l
WHERE c.client_id='d13-t20-pos' AND l.code='D13-STORE-1';
COMMIT;
"@
Invoke-FixtureSql 'erp' $erpSeed
Invoke-FixtureSql 'pos' "INSERT INTO user_account(employee_id,login_id,password_hash) SELECT id,'d13-t20-staff','$staffHash' FROM employee WHERE erp_employee_code='D13-STORE-1-EMP';"
$otherStock = Invoke-FixtureSql 'erp' @'
SELECT SHA2(GROUP_CONCAT(CONCAT_WS(':',i.id,i.on_hand_quantity,i.reserved_quantity) ORDER BY i.id),256)
FROM inventory i JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
WHERE v.sku_code='D13-TS-001' AND l.code<>'D13-STORE-1';
'@
$result = (New-Item -ItemType Directory -Path (Join-Path $ResultRoot "$Project-t20")).FullName
$script = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'pos-sale-contention.js')).Path
$started = [datetime]::UtcNow
try {
    $env:T20_STAFF_SECRET = $staffSecret
    docker run --rm --network $network --env K6_NO_USAGE_REPORT=true --env T20_STAFF_SECRET `
        --mount "type=bind,source=$script,target=/scripts/t20.js,readonly" `
        --mount "type=bind,source=$result,target=/results" `
        grafana/k6:2.4.0 run --quiet --out json=/results/raw.jsonl /scripts/t20.js
    $loadExit = $LASTEXITCODE

    # 결제 응답 직후 남아 있을 수 있는 ERP 연동 이벤트가 끝난 다음 원장을 비교한다.
    for ($attempt=0; $attempt -lt 20; $attempt++) {
        $completed = Invoke-FixtureSql 'pos' "SELECT COUNT(*) FROM sales WHERE external_transaction_id LIKE 'D13-T20-%' AND status='COMPLETED';"
        if ($completed -eq '5') { break }
        Start-Sleep -Seconds 1
    }
} finally {
    Remove-Item Env:T20_STAFF_SECRET -ErrorAction SilentlyContinue
    Invoke-FixtureSql 'pos' "UPDATE user_account SET active=0 WHERE login_id='d13-t20-staff';"
    Invoke-FixtureSql 'erp' "UPDATE integration_client SET active=0 WHERE client_id='d13-t20-pos';"
}
$ended = [datetime]::UtcNow

$stock = Invoke-FixtureSql 'erp' "SELECT i.on_hand_quantity,i.reserved_quantity $stockScope;"
$otherAfter = Invoke-FixtureSql 'erp' @'
SELECT SHA2(GROUP_CONCAT(CONCAT_WS(':',i.id,i.on_hand_quantity,i.reserved_quantity) ORDER BY i.id),256)
FROM inventory i JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
WHERE v.sku_code='D13-TS-001' AND l.code<>'D13-STORE-1';
'@
$erp = Invoke-FixtureSql 'erp' @'
SELECT
    (SELECT COUNT(*) FROM inventory_reservation WHERE external_transaction_id LIKE 'D13-T20-%' AND status='CONSUMED'),
    COUNT(DISTINCT s.id), COUNT(si.id), SUM(si.quantity), SUM(si.paid_amount),
    (SELECT COUNT(*) FROM inventory_history h JOIN sales x ON x.sale_code=h.reference_id
      WHERE h.event_type='POS_SALE_CONSUMED' AND x.external_transaction_id LIKE 'D13-T20-%' AND h.on_hand_before-h.on_hand_after=1)
FROM sales s JOIN sales_item si ON si.sales_id=s.id
WHERE s.external_transaction_id LIKE 'D13-T20-%' AND s.source_system='POS' AND s.recognized_at IS NOT NULL;
'@
$pos = Invoke-FixtureSql 'pos' @'
SELECT
    (SELECT COUNT(*) FROM sales WHERE external_transaction_id LIKE 'D13-T20-%' AND erp_reservation_id IS NULL),
    COUNT(DISTINCT s.id), COUNT(p.id), SUM(p.amount),
    (SELECT COUNT(*) FROM integration_outbox WHERE external_transaction_id LIKE 'D13-T20-%' AND status='SUCCEEDED')
FROM sales s JOIN payment p ON p.sales_id=s.id
WHERE s.external_transaction_id LIKE 'D13-T20-%' AND s.status='COMPLETED' AND p.status='SUCCEEDED';
'@
$erpBySale = @(Invoke-FixtureSql 'erp' @'
SELECT s.external_transaction_id, r.reservation_code, s.payment_id, si.paid_amount
FROM sales s JOIN inventory_reservation r ON r.id=s.reservation_id JOIN sales_item si ON si.sales_id=s.id
WHERE s.external_transaction_id LIKE 'D13-T20-%' ORDER BY s.external_transaction_id;
'@)
$posBySale = @(Invoke-FixtureSql 'pos' @'
SELECT s.external_transaction_id, s.erp_reservation_id, p.payment_reference, p.amount
FROM sales s JOIN payment p ON p.sales_id=s.id
WHERE s.external_transaction_id LIKE 'D13-T20-%' ORDER BY s.external_transaction_id;
'@)
$summary = Get-Content -LiteralPath (Join-Path $result 'summary.json') -Raw | ConvertFrom-Json
# k6 응답 시각에서 지연을 빼 실제 생성 요청들이 겹친 구간을 계산한다.
$intervals = @(Get-Content -LiteralPath (Join-Path $result 'raw.jsonl') | ForEach-Object {
    $point = $_ | ConvertFrom-Json
    if ($point.type -eq 'Point' -and $point.metric -eq 'http_req_duration' -and $point.data.tags.name -eq 'create-sale') {
        $end = [DateTimeOffset]$point.data.time
        @{ time=$end.AddMilliseconds(-$point.data.value); change=1 }
        @{ time=$end; change=-1 }
    }
})
$active = 0
$peak = 0
foreach ($edge in ($intervals | Sort-Object -Property @{Expression={$_.time}}, @{Expression={$_.change}})) {
    $active += $edge.change
    $peak = [Math]::Max($peak,$active)
}
$report = [ordered]@{
    peakOverlappingSaleRequests = $peak
    startedAtUtc = $started.ToString('o')
    endedAtUtc = $ended.ToString('o')
    attemptedSales = $summary.metrics.iterations.values.count
    stockRejections = $summary.metrics.t20_stock_rejections.values.count
    idempotencyConflicts = $summary.metrics.t20_key_conflicts.values.count
    paymentReplays = $summary.metrics.t20_payment_replays.values.count
    systemFailureRate = $summary.metrics.t20_system_failures.values.rate
    finalOnHand = [int](($stock -split "`t")[0])
    finalReserved = [int](($stock -split "`t")[1])
    erpSales = [int](($erp -split "`t")[1])
    posPayments = [int](($pos -split "`t")[2])
    paidAmount = [int](($pos -split "`t")[3])
    otherLocationsUnchanged = $otherStock -eq $otherAfter
    sameTransactionLedger = $erpBySale.Count -eq 5 -and ($erpBySale -join "`n") -eq ($posBySale -join "`n")
    resultDirectory = $result
}
$report | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $result 'verification.json')
$report | ConvertTo-Json
if ($loadExit -ne 0 -or $intervals.Count -ne 24 -or $peak -lt 2 -or $stock -ne "0`t0" -or $erp -ne "5`t5`t5`t5`t12500`t5" -or
    $pos -ne "7`t5`t5`t12500`t5" -or !$report.sameTransactionLedger -or !$report.otherLocationsUnchanged) {
    throw 'T-20 부하 또는 POS·ERP 원장 대조가 실패했습니다.'
}
