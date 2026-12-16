-- 같은 인정 반품 품목은 완료 환불을 한 번만 기록한다.
ALTER TABLE sales_return_refund_item
    ADD UNIQUE KEY uk_refund_return_item (sales_return_item_id);
