START TRANSACTION;

INSERT INTO location (code,name,type) VALUES
('D13-WH','Load warehouse','WAREHOUSE'),('D13-STORE-1','Load store 1','STORE'),
('D13-STORE-2','Load store 2','STORE'),('D13-STORE-3','Load store 3','STORE');

INSERT INTO employee (code,name,employment_status,location_id)
SELECT CONCAT(code,'-EMP'), CONCAT(name,' staff'), 'ACTIVE', id FROM location;

INSERT INTO category (code,name) VALUES ('D13-TS','Load test shirts');

INSERT INTO product (name,category_id)
SELECT CONCAT('Load test shirt ',LPAD(n,3,'0')), c.id
FROM seed_numbers JOIN category c ON c.code='D13-TS' WHERE n<=300;

INSERT INTO product_variant (product_id,sku_code,color,size,purchase_cost,base_price)
SELECT id, CONCAT('D13-TS-',RIGHT(name,3)), 'Navy', 'M', 1000, 2500 FROM product;

INSERT INTO inventory (product_variant_id,location_id,on_hand_quantity,reserved_quantity)
SELECT v.id, l.id, 2000-COALESCE(stock.sold,0), 0
FROM product_variant v CROSS JOIN location l
LEFT JOIN (SELECT sku,location_code,COUNT(*) AS sold FROM seed_sales GROUP BY sku,location_code) stock
  ON stock.sku=v.sku_code AND stock.location_code=l.code;

INSERT INTO inventory_reservation (reservation_code,source_system,external_transaction_id,location_id,status,created_at,
                                   expires_at,confirmed_at,reservation_request_id)
SELECT s.reservation_code,s.channel,s.transaction_id,l.id,'CONSUMED',s.sold_at-INTERVAL 20 SECOND,
       IF(s.channel='SHOP',s.sold_at+INTERVAL 10 MINUTE,NULL),s.sold_at-INTERVAL 10 SECOND,CONCAT('D13-REQ-',LPAD(s.n,5,'0'))
FROM seed_sales s JOIN location l ON l.code=s.location_code;

INSERT INTO inventory_reservation_item (reservation_id,inventory_id,quantity)
SELECT r.id,i.id,1 FROM seed_sales s JOIN inventory_reservation r ON r.reservation_code=s.reservation_code
JOIN product_variant v ON v.sku_code=s.sku JOIN inventory i ON i.product_variant_id=v.id AND i.location_id=r.location_id;

INSERT INTO sales (source_system,external_transaction_id,location_id,reservation_id,recognized_at,sale_code,payment_id,
                   paid_at,confirmed_at,shipped_at)
SELECT s.channel,s.transaction_id,r.location_id,r.id,s.sold_at,s.sale_code,s.payment_code,
       IF(s.channel='SHOP',s.sold_at-INTERVAL 10 SECOND,s.sold_at),
       IF(s.channel='SHOP',s.sold_at-INTERVAL 10 SECOND,s.sold_at),IF(s.channel='SHOP',s.sold_at,NULL)
FROM seed_sales s JOIN inventory_reservation r ON r.reservation_code=s.reservation_code;

INSERT INTO sales_item (sales_id,product_variant_id,external_item_id,sku_code,product_name,quantity,
                        unit_price,discount_amount,paid_amount)
SELECT sale.id,v.id,'ITEM-1',s.sku,s.product_name,1,2500,s.discount,s.paid
FROM seed_sales s JOIN sales sale ON sale.sale_code=s.sale_code JOIN product_variant v ON v.sku_code=s.sku;

INSERT INTO outbound (reservation_id,location_id,status,confirmed_at,shipment_code,confirmed_by_employee_id)
SELECT r.id,r.location_id,'CONFIRMED',s.sold_at,s.shipment_code,e.id
FROM seed_sales s JOIN inventory_reservation r ON r.reservation_code=s.reservation_code
JOIN employee e ON e.location_id=r.location_id WHERE s.channel='SHOP';

INSERT INTO outbound_item (outbound_id,reservation_item_id,quantity)
SELECT o.id,ri.id,ri.quantity FROM outbound o JOIN inventory_reservation_item ri ON ri.reservation_id=o.reservation_id;

-- 예약 확보와 소비를 내역에 함께 남기며 현재 재고에서 마지막 소비 수량을 대조한다.
CREATE TEMPORARY TABLE seed_inventory_events AS
SELECT s.*,ri.inventory_id,
       2001-ROW_NUMBER() OVER (PARTITION BY ri.inventory_id ORDER BY s.n) AS before_qty
FROM seed_sales s JOIN inventory_reservation r ON r.reservation_code=s.reservation_code
JOIN inventory_reservation_item ri ON ri.reservation_id=r.id;

INSERT INTO inventory_history (inventory_id,event_type,reference_id,occurred_at,on_hand_before,on_hand_after,
                               reserved_before,reserved_after,defective_before,defective_after)
SELECT inventory_id,'RESERVATION_CREATE',reservation_code,sold_at-INTERVAL 20 SECOND,before_qty,before_qty,0,1,0,0
FROM seed_inventory_events;

INSERT INTO inventory_history (inventory_id,event_type,reference_id,occurred_at,on_hand_before,on_hand_after,
                               reserved_before,reserved_after,defective_before,defective_after)
SELECT inventory_id,IF(channel='POS','POS_SALE_CONSUMED','SHOP_SHIPMENT_CONSUMED'),
       IF(channel='POS',sale_code,shipment_code),sold_at,before_qty,before_qty-1,1,0,0,0
FROM seed_inventory_events;

COMMIT;
