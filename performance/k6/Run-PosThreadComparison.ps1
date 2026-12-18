param(
    [Parameter(Mandatory)][ValidatePattern('^soloerp-d13-[a-z0-9][a-z0-9-]*$')][string]$Project,
    [Parameter(Mandatory)][string]$EnvFile,
    [string]$ResultRoot = [IO.Path]::GetTempPath(),
    [switch]$Smoke
)

$ErrorActionPreference = 'Stop'
$repo = (Resolve-Path (Join-Path $PSScriptRoot '../..')).Path
$envPath = (Resolve-Path -LiteralPath $EnvFile).Path
$compose = @('-p',$Project,'--env-file',$envPath,'--project-directory',$repo,
    '-f',(Join-Path $repo 'docker-compose.yml'),'-f',(Join-Path $repo 'docker-compose.monitoring.yml'),
    '-f',(Join-Path $repo 'performance/seed/compose.no-host-ports.yml'),
    '-f',(Join-Path $PSScriptRoot 'compose.pos-thread-compare.yml'),'--profile','monitoring')
$network = "$($Project)_integration"

function Invoke-Docker {
    & docker @args
    if ($LASTEXITCODE) { throw 'T-21 Docker 명령이 실패했습니다.' }
}

function Get-VerifiedContainer([string]$Service) {
    $ids = @(Invoke-Docker ps -q --filter "label=com.docker.compose.project=$Project" --filter "label=com.docker.compose.service=$Service")
    if ($ids.Count -ne 1 -or $ids[0] -notmatch '^[a-f0-9]{12,64}$') {
        throw "$Service 검수 컨테이너 한 개가 필요합니다."
    }
    $ids[0]
}

function Invoke-FixtureSql([string]$System, [string]$Sql) {
    $reader = 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --batch --skip-column-names --user "$MYSQL_USER" "$MYSQL_DATABASE"'
    $Sql | docker exec -i $db[$System] sh -c $reader
    if ($LASTEXITCODE) { throw "$System 검수 DB 명령이 실패했습니다." }
}

function Get-LedgerSnapshot {
    $rows = @(
        Invoke-FixtureSql erp 'CHECKSUM TABLE inventory, inventory_history, inventory_reservation, sales, sales_item, outbound EXTENDED;'
        Invoke-FixtureSql pos 'CHECKSUM TABLE sales, sales_item, payment, integration_outbox EXTENDED;'
        Invoke-FixtureSql shop 'CHECKSUM TABLE orders, order_item, payment, integration_outbox EXTENDED;'
    )
    if ($rows.Count -ne 14 -or @($rows | Where-Object { $_ -notmatch '^\S+\t\d+$' }).Count) {
        throw '세 MySQL의 원장 체크섬이 필요합니다.'
    }
    $rows -join [Environment]::NewLine
}

function New-FixturePasswordHash([string]$Secret) {
    $salt = [Security.Cryptography.RandomNumberGenerator]::GetBytes(16)
    $key = [Security.Cryptography.Rfc2898DeriveBytes]::Pbkdf2($Secret,$salt,310000,
        [Security.Cryptography.HashAlgorithmName]::SHA256,32)
    [Convert]::ToHexString([byte[]]($salt+$key)).ToLowerInvariant()
}

function Read-ThreadCounts([string]$Container) {
    $scrape = 'exec curl --fail --silent --user "soloerp-scrape:$(cat /run/secrets/POS_METRICS_PASSWORD)" "http://$POS_METRICS_ADDRESS:9081/actuator/prometheus"'
    $counts = @{}
    foreach ($line in (Invoke-Docker exec $Container sh -c $scrape)) {
        if ($line -match '^pos_inventory_request_threads_total\{[^}]*kind="(platform|virtual)"[^}]*\}\s+([0-9.eE+]+)\s*$') {
            $counts[$Matches[1]] = [double]::Parse($Matches[2],[Globalization.CultureInfo]::InvariantCulture)
        }
    }
    if ($counts.Count -ne 2) { throw 'POS MVC 요청 스레드 카운터가 필요합니다.' }
    $counts
}

function Save-PrometheusRange([string]$Result, [datetimeoffset]$Start, [datetimeoffset]$End) {
    $queries = [ordered]@{
        cpu = 'process_cpu_usage{job=~"pos|erp"}'
        jvmHeapBytes = 'sum by (job) (jvm_memory_used_bytes{job=~"pos|erp",area="heap"})'
        gcPauseCount = 'sum by (job) (jvm_gc_pause_seconds_count{job=~"pos|erp"})'
        gcPauseSeconds = 'sum by (job) (jvm_gc_pause_seconds_sum{job=~"pos|erp"})'
        hikariActive = 'hikaricp_connections_active{job=~"pos|erp"}'
        hikariPending = 'hikaricp_connections_pending{job=~"pos|erp"}'
        hikariWaitSeconds = 'hikaricp_connections_acquire_seconds_sum{job=~"pos|erp"}'
        http = 'sum by (job,uri,status) (http_server_requests_seconds_count{job=~"pos|erp",uri=~".*inventories.*"})'
        serverP95 = 'histogram_quantile(0.95,sum by (job,le) (rate(http_server_requests_seconds_bucket{job=~"pos|erp",uri=~".*inventories.*"}[15s])))'
        threads = 'pos_inventory_request_threads_total{job="pos"}'
    }
    $samples = [ordered]@{}
    foreach ($key in $queries.Keys) {
        $query = [Uri]::EscapeDataString($queries[$key])
        $url = "http://127.0.0.1:9090/api/v1/query_range?query=$query&start=$($Start.ToUnixTimeSeconds())&end=$($End.ToUnixTimeSeconds())&step=5"
        $response = (Invoke-Docker exec $prometheus wget -qO- $url) | ConvertFrom-Json -AsHashtable
        if ($response.status -ne 'success') { throw "Prometheus 지표 조회 실패. $key" }
        $samples[$key] = @{ query = $queries[$key]; series = $response.data.result }
    }
    $samples | ConvertTo-Json -Depth 18 | Set-Content -LiteralPath (Join-Path $Result 'prometheus.json')
    if ($samples.threads.series.Count -ne 2 -or !$samples.cpu.series.Count -or !$samples.hikariPending.series.Count) {
        throw '측정 구간의 POS 스레드·CPU·DB 연결 지표가 필요합니다.'
    }
}

$identity = Invoke-Docker network inspect --format '{{index .Labels "com.docker.compose.project"}} {{.Internal}}' $network
if ($identity -ne "$Project true") { throw 'D-13 전용 내부 네트워크가 필요합니다.' }
$db = @{}
foreach ($system in @('erp','pos','shop')) { $db[$system] = Get-VerifiedContainer "$system-db" }
$erp = Get-VerifiedContainer 'erp-backend'
$shop = Get-VerifiedContainer 'shop-backend'
$prometheus = Get-VerifiedContainer 'prometheus'
$initialPos = Get-VerifiedContainer 'pos-backend'
$clientId = 'd13-t21-pos'
$client = Invoke-Docker exec $initialPos sh -c 'printf "%s" "$ERP_POS_CLIENT_ID"'
$secret = Invoke-Docker exec $initialPos sh -c 'printf "%s" "$ERP_POS_CLIENT_SECRET"'
if ($client -ne $clientId -or $secret -notmatch '^[a-fA-F0-9]{64}$') { throw '전용 POS 서비스 자격증명이 필요합니다.' }
if ((Invoke-FixtureSql erp 'SELECT COUNT(*) FROM sales WHERE recognized_at IS NOT NULL;') -ne '10000') {
    throw 'D-13 검수 시드를 확인해 주세요.'
}
$stock = @(Invoke-FixtureSql erp @'
SELECT v.sku_code,i.on_hand_quantity-i.reserved_quantity,
       (i.on_hand_quantity>i.reserved_quantity AND NOT i.reservation_on_hold)
FROM inventory i JOIN location l ON l.id=i.location_id JOIN product_variant v ON v.id=i.product_variant_id
WHERE l.code='D13-STORE-1' ORDER BY v.sku_code;
'@)
if ($stock.Count -ne 300) { throw '검수 매장의 SKU 300개가 필요합니다.' }
$contract = foreach ($item in $stock) {
    $sku,$quantity,$reservable = $item -split "\t"
    ,@($sku,[int]$quantity,($reservable -eq '1'))
}
$before = Get-LedgerSnapshot
$staffSecret = [guid]::NewGuid().ToString('N')
$staffHash = New-FixturePasswordHash $staffSecret
$clientHash = New-FixturePasswordHash $secret
$runId = [guid]::NewGuid().ToString('N').Substring(0,8)
$root = (New-Item -ItemType Directory -Path (Join-Path $ResultRoot "$Project-$runId")).FullName
$script = Join-Path $PSScriptRoot 'pos-thread-compare.js'
$sequence = if ($Smoke) { @('platform','virtual') } else { @('platform','virtual','virtual','platform','platform','virtual') }
$rates = if ($Smoke) { @(2) } else { @(10,50,100) }
$warmup = if ($Smoke) { 5 } else { 10 }
$measurement = if ($Smoke) { 10 } else { 20 }
$posImage = Invoke-Docker inspect --format '{{.Image}}' $initialPos
[ordered]@{
    commit = (git -C $repo rev-parse HEAD)
    posImage = $posImage
    posJava = (& docker exec $initialPos java -version 2>&1 | ForEach-Object ToString)
    mysql = (Invoke-Docker exec $db.pos mysql --version)
    docker = (Invoke-Docker version --format '{{.Server.Version}}')
    host = (Invoke-Docker info --format '{{.NCPU}} logical CPU, {{.MemTotal}} bytes')
    posLimits = (Invoke-Docker inspect --format '{{.HostConfig.NanoCpus}} nano CPUs, {{.HostConfig.Memory}} bytes' $initialPos)
    k6 = '2.4.0'
    warmupSeconds = $warmup
    measurementSeconds = $measurement
} | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $root 'environment.json')

$prior = $env:T21_POS_VIRTUAL
$results = [Collections.Generic.List[object]]::new()
try {
    # 시드 직원과 실제 ERP OAuth2의 두 읽기 권한을 검수 시간에만 활성화한다.
    Invoke-FixtureSql erp @"
START TRANSACTION;
INSERT INTO integration_client(client_id,secret_hash,source_system) VALUES ('$clientId','$clientHash','POS')
ON DUPLICATE KEY UPDATE secret_hash='$clientHash',active=1;
INSERT IGNORE INTO integration_client_scope(integration_client_id,scope)
SELECT id,'pos-staff:read' FROM integration_client WHERE client_id='$clientId'
UNION ALL SELECT id,'inventory:read' FROM integration_client WHERE client_id='$clientId';
INSERT IGNORE INTO integration_client_location(integration_client_id,location_id)
SELECT c.id,l.id FROM integration_client c CROSS JOIN location l WHERE c.client_id='$clientId' AND l.code='D13-STORE-1';
COMMIT;
"@
    Invoke-FixtureSql pos @"
INSERT INTO user_account(employee_id,login_id,password_hash)
SELECT id,'d13-t21-staff','$staffHash' FROM employee WHERE erp_employee_code='D13-STORE-1-EMP'
ON DUPLICATE KEY UPDATE password_hash='$staffHash',active=1;
"@
    $env:T21_STAFF_SECRET = $staffSecret
    $env:T21_STOCK = ConvertTo-Json -InputObject @($contract) -Compress
    $env:T21_WARMUP_SECONDS = "$warmup"
    $env:T21_MEASUREMENT_SECONDS = "$measurement"

    for ($index=0; $index -lt $sequence.Count; $index++) {
        $mode = $sequence[$index]
        $env:T21_POS_VIRTUAL = ($mode -eq 'virtual').ToString().ToLowerInvariant()
        # 각 반복에서 POS 프로세스만 바꾸고 ERP·Shop과 시드 볼륨을 공유한다.
        Invoke-Docker compose @compose up -d --no-deps --no-build --force-recreate --wait pos-backend | Out-Null
        $pos = Get-VerifiedContainer 'pos-backend'
        if ((Invoke-Docker inspect --format '{{.Image}}' $pos) -ne $posImage -or
            (Get-VerifiedContainer 'erp-backend') -ne $erp -or (Get-VerifiedContainer 'shop-backend') -ne $shop) {
            throw 'POS 이미지 또는 고정 백엔드가 달라졌습니다.'
        }
        foreach ($rate in $rates) {
            $env:T21_RATE = "$rate"
            $name = "t21-$runId-$index-$mode-$rate"
            $folder = (New-Item -ItemType Directory -Path (Join-Path $root $name)).FullName
            $first = Read-ThreadCounts $pos
            $start = [datetimeoffset]::UtcNow
            $container = @('run','-d','--name',$name,'--label',"com.soloerp.load.project=$Project",
                '--network',$network,'--env','K6_NO_USAGE_REPORT=true','--env','T21_RATE','--env','T21_WARMUP_SECONDS',
                '--env','T21_MEASUREMENT_SECONDS','--env','T21_STAFF_SECRET','--env','T21_STOCK',
                '--mount',"type=bind,source=$script,target=/scripts/t21.js,readonly",
                '--mount',"type=bind,source=$folder,target=/results",
                'grafana/k6:2.4.0','run','--quiet','--out','json=/results/raw.jsonl','/scripts/t21.js')
            $k6 = Invoke-Docker @container
            try {
                $stats = [Collections.Generic.List[object]]::new()
                while ((Invoke-Docker inspect --format '{{.State.Running}}' $k6) -eq 'true') {
                    $sample = @(Invoke-Docker stats --no-stream --format '{{json .}}' $k6 $pos $erp |
                        ForEach-Object { $_ | ConvertFrom-Json })
                    $stats.Add(@{ utc = [datetimeoffset]::UtcNow; containers = $sample })
                    foreach ($item in $sample) {
                        if (($item.MemPerc.TrimEnd('%') -as [double]) -gt 90) {
                            throw '컨테이너 메모리 사용률이 90%를 넘어 검수를 중단했습니다.'
                        }
                    }
                    Start-Sleep -Seconds 3
                }
                $status = Invoke-Docker inspect --format '{{.State.ExitCode}}' $k6
                Invoke-Docker logs $k6 2>&1 | Set-Content -LiteralPath (Join-Path $folder 'k6.log')
                $stats | ConvertTo-Json -Depth 8 | Set-Content -LiteralPath (Join-Path $folder 'containers.json')
            } finally {
                Invoke-Docker rm -f $k6 | Out-Null
            }
            $end = [datetimeoffset]::UtcNow
            $last = Read-ThreadCounts $pos
            $summary = Join-Path $folder 'summary.json'
            if (!(Test-Path -LiteralPath $summary)) { throw "k6 요약을 확인해 주세요. $folder" }
            $metrics = (Get-Content -LiteralPath $summary -Raw | ConvertFrom-Json -AsHashtable).metrics
            $raw = @(Get-Content -LiteralPath (Join-Path $folder 'raw.jsonl') | ForEach-Object {
                $entry = $_ | ConvertFrom-Json -AsHashtable
                if ($entry.type -eq 'Point' -and $entry.metric -eq 'http_req_duration' -and $entry.data.tags.name -eq 'pos-inventory') {
                    $entry.data
                }
            })
            $points = @($raw | Where-Object { $_.tags.scenario -eq 'measurement' } |
                ForEach-Object { [datetimeoffset]$_.time } | Sort-Object)
            if ($points.Count -lt 2) { throw "측정 요청 기록이 부족합니다. $folder" }
            $other = if ($mode -eq 'platform') { 'virtual' } else { 'platform' }
            $intendedThreads = $last[$mode]-$first[$mode]
            $otherThreads = $last[$other]-$first[$other]
            $ledgerOk = $before -ceq (Get-LedgerSnapshot)
            $sampleResult = [ordered]@{
                mode = $mode
                run = $index+1
                targetRps = $rate
                measuredRequests = $points.Count
                actualRps = [math]::Round(($points.Count-1)/($points[-1]-$points[0]).TotalSeconds,2)
                startUtc = $start
                endUtc = $end
                measuredFirstUtc = $points[0]
                measuredLastUtc = $points[-1]
                latencyMs = $metrics['http_req_duration{scenario:measurement}'].values
                failureRate = $metrics['t21_system_failure{scenario:measurement}'].values.rate
                dropped = $metrics['dropped_iterations{scenario:measurement}'].values.count ?? 0
                tracedRequestsIncludingWarmup = $raw.Count
                intendedThreadRequests = $intendedThreads
                otherThreadRequests = $otherThreads
                unchangedLedgers = $ledgerOk
                exit = $status
            }
            $sampleResult | ConvertTo-Json -Depth 6 | Set-Content -LiteralPath (Join-Path $folder 'verification.json')
            Save-PrometheusRange $folder $points[0] $end
            $results.Add($sampleResult)
            $sampleResult | ConvertTo-Json -Compress -Depth 6
            if ($status -ne '0' -or $intendedThreads -ne $raw.Count -or $otherThreads -ne 0 -or !$ledgerOk) {
                throw "T-21 검수 기준 위반. $folder"
            }
        }
    }
} finally {
    Remove-Item Env:T21_STAFF_SECRET,Env:T21_STOCK,Env:T21_RATE,Env:T21_WARMUP_SECONDS,Env:T21_MEASUREMENT_SECONDS -ErrorAction SilentlyContinue
    $env:T21_POS_VIRTUAL = $prior
    Invoke-FixtureSql pos "UPDATE user_account SET active=0 WHERE login_id='d13-t21-staff';"
    Invoke-FixtureSql erp "UPDATE integration_client SET active=0 WHERE client_id='$clientId';"
    ConvertTo-Json -InputObject @($results) -Depth 8 | Set-Content -LiteralPath (Join-Path $root 'runs.json')
    "결과 폴더 $root"
}
