-- 판매 중지 SKU도 회원이 식별하고 장바구니에서 직접 삭제할 수 있도록 표시 정보를 보존한다.
ALTER TABLE cart_item
    ADD COLUMN product_name VARCHAR(160) NULL,
    ADD COLUMN unit_price DECIMAL(15,0) NULL,
    ADD CONSTRAINT ck_cart_item_unit_price CHECK (unit_price >= 0);
