param(
    [Parameter(Mandatory)]
    [ValidatePattern('^soloerp-d13-[a-z0-9][a-z0-9-]*$')]
    [string]$Project,
    [string]$ResultRoot = [IO.Path]::GetTempPath(),
    [switch]$Smoke
)

$ErrorActionPreference = 'Stop'
$network = "${Project}_integration"
$networkInfo = @(docker network inspect --format '{{index .Labels "com.docker.compose.project"}} {{.Internal}}' $network)
if ($LASTEXITCODE -ne 0 -or $networkInfo.Count -ne 1 -or $networkInfo[0] -ne "$Project true") {
    throw 'D-13 전용 내부 Compose 네트워크를 찾을 수 없습니다.'
}
$db = @(docker ps --quiet --filter "label=com.docker.compose.project=$Project" --filter 'label=com.docker.compose.service=erp-db')
if ($LASTEXITCODE -ne 0 -or $db.Count -ne 1 -or $db[0] -notmatch '^[a-f0-9]{12,64}$') {
    throw '검수 프로젝트의 ERP MySQL 컨테이너 한 개가 필요합니다.'
}
function Invoke-ErpSql([string]$Sql) {
    $reader = 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --batch --skip-column-names --user "$MYSQL_USER" "$MYSQL_DATABASE"'
    $result = $Sql | docker exec -i $db[0] sh -c $reader
    if ($LASTEXITCODE -ne 0) { throw '격리 ERP MySQL 명령이 실패했습니다.' }
    $result
}

$shape = 'SELECT COUNT(*) FROM sales WHERE recognized_at IS NOT NULL;'
if ((Invoke-ErpSql $shape) -ne '10000') {
    throw 'D-13 초기 원장의 판매 10,000건을 먼저 준비해 주세요.'
}
$snapshot = @'
SET SESSION group_concat_max_len=2000000;
SELECT COUNT(*), SHA2(GROUP_CONCAT(CONCAT_WS(':',id,on_hand_quantity,reserved_quantity,
       defective_quantity,safety_stock_quantity,reservation_on_hold) ORDER BY id SEPARATOR ';'),256),
       (SELECT COUNT(*) FROM sales), (SELECT COUNT(*) FROM inventory_reservation),
       (SELECT COUNT(*) FROM inventory_history), (SELECT COUNT(*) FROM outbound)
FROM inventory;
'@
$before = Invoke-ErpSql $snapshot

# ERP의 기존 PBKDF2 인코더와 같은 형식으로 읽기 전용 계정의 임시 비밀번호를 저장한다.
$secret = [guid]::NewGuid().ToString('N') + [guid]::NewGuid().ToString('N')
$salt = [Security.Cryptography.RandomNumberGenerator]::GetBytes(16)
$key = [Security.Cryptography.Rfc2898DeriveBytes]::Pbkdf2($secret, $salt, 310000,
    [Security.Cryptography.HashAlgorithmName]::SHA256, 32)
$hash = [Convert]::ToHexString([byte[]]($salt+$key)).ToLowerInvariant()
$grant = @"
START TRANSACTION;
INSERT INTO integration_client (client_id,secret_hash,source_system) VALUES ('d13-load-reader','$hash','POS')
ON DUPLICATE KEY UPDATE secret_hash='$hash',active=1;
INSERT IGNORE INTO integration_client_scope (integration_client_id,scope)
SELECT id,'inventory:read' FROM integration_client WHERE client_id='d13-load-reader';
INSERT IGNORE INTO integration_client_location (integration_client_id,location_id)
SELECT c.id,l.id FROM integration_client c CROSS JOIN location l WHERE c.client_id='d13-load-reader' AND l.code LIKE 'D13-%';
COMMIT;
"@
Invoke-ErpSql $grant

$mode = if ($Smoke) { 'smoke' } else { 'baseline' }
$name = "$Project-inventory-$mode-" + [guid]::NewGuid().ToString('N').Substring(0,8)
$result = (New-Item -ItemType Directory -Path (Join-Path $ResultRoot $name)).FullName
$script = (Resolve-Path -LiteralPath (Join-Path $PSScriptRoot 'inventory-read.js')).Path
$startedAt = [datetime]::UtcNow
try {
    $env:D13_READER_SECRET = $secret
    docker run --rm --name $name --label "com.soloerp.load.project=$Project" --network $network --env K6_NO_USAGE_REPORT=true --env D13_READER_SECRET --env "D13_SMOKE=$($Smoke.IsPresent.ToString().ToLowerInvariant())" `
        --mount "type=bind,source=$script,target=/scripts/inventory-read.js,readonly" `
        --mount "type=bind,source=$result,target=/results" `
        grafana/k6:2.4.0 run --quiet --out json=/results/raw.jsonl /scripts/inventory-read.js
    $loadExit = $LASTEXITCODE
} finally {
    Remove-Item Env:D13_READER_SECRET -ErrorAction SilentlyContinue
    Invoke-ErpSql "UPDATE integration_client SET active=0 WHERE client_id='d13-load-reader';"
}
$endedAt = [datetime]::UtcNow
$after = Invoke-ErpSql $snapshot
$summaryFile = Join-Path $result 'summary.json'
if (!(Test-Path -LiteralPath $summaryFile)) { throw "k6 요약 파일이 없습니다. 결과 폴더: $result" }
$metrics = (Get-Content -LiteralPath $summaryFile -Raw | ConvertFrom-Json).metrics
$run = [ordered]@{
    project = $Project
    mode = $mode
    k6Version = '2.4.0'
    startedAtUtc = $startedAt.ToString('o')
    endedAtUtc = $endedAt.ToString('o')
    iterations = $metrics.iterations.values.count
    measuredRequests = $metrics.d13_inventory_requests.values.count
    requestsPerSecond = $metrics.d13_inventory_requests.values.rate
    droppedIterations = $metrics.dropped_iterations.values.count ?? 0
    p95Ms = $metrics.'http_req_duration{scenario:inventory}'.values.'p(95)'
    systemFailureRate = $metrics.d13_system_failure.values.rate
    ledgerUnchanged = $before -eq $after
    resultDirectory = $result
}
$run | ConvertTo-Json | Set-Content -LiteralPath (Join-Path $result 'verification.json')
$run | ConvertTo-Json
if ($loadExit -ne 0 -or $before -ne $after) {
    throw '기본 재고 조회 부하 기준 또는 원장 대조에 실패했습니다.'
}
