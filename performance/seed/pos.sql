START TRANSACTION;

INSERT INTO store (code,name,erp_location_code) VALUES
('D13-STORE-1','Load store 1','D13-STORE-1'),('D13-STORE-2','Load store 2','D13-STORE-2'),
('D13-STORE-3','Load store 3','D13-STORE-3');

INSERT INTO terminal (store_id,code) SELECT id,CONCAT(code,'-T1') FROM store;
INSERT INTO employee (erp_employee_code,store_id) SELECT CONCAT(code,'-EMP'),id FROM store;

INSERT INTO sales (store_id,employee_id,terminal_id,external_transaction_id,erp_reservation_id,status,
                   integration_status,created_at,completed_at,erp_reservation_confirmed_at)
SELECT st.id,e.id,t.id,s.transaction_id,s.reservation_code,'COMPLETED','SUCCEEDED',
       s.sold_at-INTERVAL 20 SECOND,s.sold_at,s.sold_at-INTERVAL 20 SECOND
FROM seed_sales s JOIN store st ON st.erp_location_code=s.location_code
JOIN employee e ON e.store_id=st.id JOIN terminal t ON t.store_id=st.id WHERE s.channel='POS';

INSERT INTO sales_item (sales_id,external_item_id,sku_code,product_name,quantity,unit_price,discount_amount,paid_amount)
SELECT sale.id,'ITEM-1',s.sku,s.product_name,1,2500,s.discount,s.paid
FROM seed_sales s JOIN sales sale ON sale.external_transaction_id=s.transaction_id;

INSERT INTO payment (sales_id,payment_reference,amount,status,created_at,completed_at)
SELECT sale.id,s.payment_code,s.paid,'SUCCEEDED',s.sold_at,s.sold_at
FROM seed_sales s JOIN sales sale ON sale.external_transaction_id=s.transaction_id;

COMMIT;
