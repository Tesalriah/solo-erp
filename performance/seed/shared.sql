-- 세 MySQL에서 번호, 채널, SKU와 결제 금액을 같은 규칙으로 생성한다.
CREATE TEMPORARY TABLE seed_numbers (n INT PRIMARY KEY);
INSERT INTO seed_numbers
WITH RECURSIVE sequence_numbers AS (
    SELECT 1 AS n
    UNION ALL
    SELECT n+1 FROM sequence_numbers WHERE n<10000
)
SELECT /*+ SET_VAR(cte_max_recursion_depth = 10001) */ n FROM sequence_numbers;

CREATE TEMPORARY TABLE seed_sales AS
SELECT n,
       IF(n <= 6000, 'POS', 'SHOP') AS channel,
       IF(n <= 6000, CONCAT('D13-STORE-', 1+MOD(n-1+FLOOR((n-1)/300),3)), 'D13-WH') AS location_code,
       CONCAT('D13-TX-', LPAD(n,5,'0')) AS transaction_id,
       CONCAT('D13-RES-', LPAD(n,5,'0')) AS reservation_code,
       CONCAT('D13-SALE-', LPAD(n,5,'0')) AS sale_code,
       CONCAT('D13-PAY-', LPAD(n,5,'0')) AS payment_code,
       CONCAT('D13-SHIP-', LPAD(n,5,'0')) AS shipment_code,
       CONCAT('D13-TS-', LPAD(1+MOD(n-1,300),3,'0')) AS sku,
       CONCAT('Load test shirt ', LPAD(1+MOD(n-1,300),3,'0')) AS product_name,
       100*MOD(n,5) AS discount,
       2500-100*MOD(n,5) AS paid,
       DATE_ADD(CAST(@seed_date AS DATETIME), INTERVAL (n*55) SECOND) AS sold_at
FROM seed_numbers;
