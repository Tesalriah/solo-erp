-- 안전재고 변경 권한을 재고 조회 권한과 별도로 부여한다.
INSERT INTO permission (code, name) VALUES ('inventory:safety-stock', '담당 장소 안전재고 설정')
    ON DUPLICATE KEY UPDATE id = id;
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM `role` r CROSS JOIN permission p
WHERE r.code = 'INVENTORY_OPERATOR' AND p.code = 'inventory:safety-stock'
ON DUPLICATE KEY UPDATE role_permission.id = role_permission.id;
