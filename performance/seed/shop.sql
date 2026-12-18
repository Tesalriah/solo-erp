START TRANSACTION;

INSERT INTO member (email,password_hash,display_name,active,created_at)
SELECT CONCAT('d13-member-',n,'@example.invalid'),'NO_LOGIN_FIXTURE',CONCAT('Load member ',n),0,CAST(@seed_date AS DATETIME)
FROM seed_numbers WHERE n<=100;

INSERT INTO orders (member_id,external_transaction_id,erp_reservation_id,status,integration_status,created_at,paid_at,shipped_at)
SELECT m.id,s.transaction_id,s.reservation_code,'SHIPPED','SUCCEEDED',
       s.sold_at-INTERVAL 20 SECOND,s.sold_at-INTERVAL 10 SECOND,s.sold_at
FROM seed_sales s JOIN member m ON m.email=CONCAT('d13-member-',1+MOD(s.n-1,100),'@example.invalid')
WHERE s.channel='SHOP';

INSERT INTO order_item (order_id,external_item_id,sku_code,product_name,quantity,unit_price,discount_amount,paid_amount)
SELECT o.id,'ITEM-1',s.sku,s.product_name,1,2500,s.discount,s.paid
FROM seed_sales s JOIN orders o ON o.external_transaction_id=s.transaction_id;

INSERT INTO payment (order_id,payment_reference,amount,status,created_at,completed_at)
SELECT o.id,s.payment_code,s.paid,'SUCCEEDED',s.sold_at-INTERVAL 10 SECOND,s.sold_at-INTERVAL 10 SECOND
FROM seed_sales s JOIN orders o ON o.external_transaction_id=s.transaction_id;

COMMIT;
