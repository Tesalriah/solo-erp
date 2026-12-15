-- 출고 해시는 멱등 응답 보관 기한 이후에도 같은 이동의 출고를 중복 처리하지 않게 한다.
ALTER TABLE stock_transfer ADD COLUMN dispatch_hash CHAR(64) NULL;

INSERT INTO permission (code,name) VALUES ('inventory:transfer-dispatch','담당 출발 장소 재고 이동 출고')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='INVENTORY_OPERATOR' AND p.code='inventory:transfer-dispatch'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
