param(
    [Parameter(Mandatory)]
    [ValidatePattern('^soloerp-d13-[a-z0-9][a-z0-9-]*$')]
    [string]$Project,
    [datetime]$SeedDate = [datetime]::UtcNow.Date.AddDays(-7)
)

$ErrorActionPreference = 'Stop'
$seedDay = $SeedDate.ToString('yyyy-MM-dd', [Globalization.CultureInfo]::InvariantCulture)
$services = [ordered]@{ erp = 'location'; pos = 'store'; shop = 'member' }
$containers = @{}

# Compose 프로젝트와 서비스 라벨이 일치하는 격리 DB만 사용한다.
foreach ($system in $services.Keys) {
    $ids = @(docker ps --quiet --filter "label=com.docker.compose.project=$Project" --filter "label=com.docker.compose.service=$system-db")
    if ($LASTEXITCODE -ne 0 -or $ids.Count -ne 1 -or $ids[0] -notmatch '^[a-f0-9]{12,64}$') {
        throw "격리 Compose 프로젝트 $Project 의 $system-db 컨테이너를 하나 실행해 주세요."
    }
    $containers[$system] = $ids[0]
}

function Invoke-SeedSql([string]$System, [string]$Sql) {
    $reader = 'MYSQL_PWD="$MYSQL_PASSWORD" exec mysql --batch --skip-column-names --user "$MYSQL_USER" "$MYSQL_DATABASE"'
    $result = $Sql | docker exec -i $containers[$System] sh -c $reader
    if ($LASTEXITCODE -ne 0) {
        throw "$System MySQL 명령이 실패했습니다. 격리 검수의 시드 적용 상태를 확인해 주세요."
    }
    $result
}

# 세 DB의 초기 상태를 모두 확인한 뒤 쓰기를 시작한다.
foreach ($system in $services.Keys) {
    $table = $services[$system]
    $result = @(Invoke-SeedSql $system "SELECT DATABASE(), (SELECT COUNT(*) FROM $table);")
    if ($result.Count -ne 1 -or $result[0] -ne ($system + "_db`t0")) {
        throw "$system DB의 초기 업무 데이터가 비어 있을 때만 시드를 적용할 수 있습니다."
    }
}

$shared = Get-Content -LiteralPath (Join-Path $PSScriptRoot 'shared.sql') -Raw
foreach ($system in $services.Keys) {
    $sql = Get-Content -LiteralPath (Join-Path $PSScriptRoot ($system + '.sql')) -Raw
    Invoke-SeedSql $system ("SET @seed_date = '$seedDay';`n" + $shared + "`n" + $sql)
}

$erpShape = @'
SELECT
    (SELECT COUNT(*) FROM location WHERE type='WAREHOUSE'),
    (SELECT COUNT(*) FROM location WHERE type='STORE'),
    (SELECT COUNT(*) FROM product_variant),
    (SELECT COUNT(*) FROM inventory),
    (SELECT SUM(on_hand_quantity) FROM inventory),
    (SELECT SUM(reserved_quantity) FROM inventory),
    (SELECT COUNT(*) FROM inventory_history WHERE event_type IN ('POS_SALE_CONSUMED','SHOP_SHIPMENT_CONSUMED')),
    (SELECT COUNT(*) FROM outbound WHERE status='CONFIRMED'),
    (SELECT COUNT(*) FROM inventory i
     JOIN (SELECT inventory_id,MIN(on_hand_after) AS final_quantity FROM inventory_history GROUP BY inventory_id) h
       ON h.inventory_id=i.id WHERE i.on_hand_quantity<>h.final_quantity);
'@
$expected = @(1,3,300,1200,2390000,0,10000,4000,0) -join "`t"
if ((Invoke-SeedSql 'erp' $erpShape) -ne $expected) {
    throw 'ERP 시드의 장소, SKU, 재고 이동 또는 출고 수량이 D-13과 다릅니다.'
}

# 각 원장의 예약 참조, SKU, 수량, 금액과 결제 참조를 같은 순서로 해시한다.
$erpQuery = @'
SELECT COUNT(*), SUM(i.paid_amount),
       SHA2(GROUP_CONCAT(CONCAT_WS(':',s.external_transaction_id,r.reservation_code,i.sku_code,i.quantity,
            i.unit_price,i.discount_amount,i.paid_amount,s.payment_id)
            ORDER BY s.external_transaction_id SEPARATOR ';'),256)
FROM sales s JOIN sales_item i ON i.sales_id=s.id JOIN inventory_reservation r ON r.id=s.reservation_id
WHERE s.recognized_at IS NOT NULL AND r.status='CONSUMED' AND s.source_system='@CHANNEL@';
'@
$channelQuery = @'
SELECT COUNT(*), SUM(i.paid_amount),
       SHA2(GROUP_CONCAT(CONCAT_WS(':',s.external_transaction_id,s.erp_reservation_id,i.sku_code,i.quantity,
            i.unit_price,i.discount_amount,i.paid_amount,p.payment_reference)
            ORDER BY s.external_transaction_id SEPARATOR ';'),256)
FROM @TRANSACTION_TABLE@ s JOIN @ITEM_TABLE@ i ON i.@LINK@=s.id JOIN payment p ON p.@LINK@=s.id
WHERE s.status='@FINAL_STATUS@' AND s.integration_status='SUCCEEDED' AND p.status='SUCCEEDED' AND p.amount=i.paid_amount;
'@
$prefix = "SET SESSION group_concat_max_len=2000000;`n"
$channelTotals = [ordered]@{}
foreach ($channel in @('POS','SHOP')) {
    $erp = Invoke-SeedSql 'erp' ($prefix + $erpQuery.Replace('@CHANNEL@',$channel))
    if ($channel -eq 'POS') {
        $count = 6000
        $externalQuery = $channelQuery.Replace('@TRANSACTION_TABLE@','sales').Replace('@ITEM_TABLE@','sales_item').Replace('@LINK@','sales_id').Replace('@FINAL_STATUS@','COMPLETED')
    } else {
        $count = 4000
        $externalQuery = $channelQuery.Replace('@TRANSACTION_TABLE@','orders').Replace('@ITEM_TABLE@','order_item').Replace('@LINK@','order_id').Replace('@FINAL_STATUS@','SHIPPED')
    }
    $external = Invoke-SeedSql ($channel.ToLowerInvariant()) ($prefix + $externalQuery)
    $fields = $external -split "`t"
    if ($erp -ne $external -or $fields.Count -ne 3 -or $fields[0] -ne [string]$count -or $fields[1] -ne [string]($count*2300)) {
        throw "$channel 채널의 거래 원장이 ERP와 일치하지 않습니다."
    }
    $channelTotals[$channel] = @{ sales = $count; paidAmount = [int]$fields[1]; digest = $fields[2] }
}

[ordered]@{
    project = $Project
    seedDate = $seedDay
    warehouses = 1
    stores = 3
    sku = 300
    onHand = 2390000
    sales = 10000
    channels = $channelTotals
} | ConvertTo-Json -Depth 4
