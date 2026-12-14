-- 소속 장소의 재고를 조회할 수 있는 담당자 역할과 권한을 등록한다.
INSERT INTO `role` (code, name) VALUES ('INVENTORY_OPERATOR', '물류·재고 담당자')
    ON DUPLICATE KEY UPDATE id = id;
INSERT INTO permission (code, name) VALUES ('inventory:read', '담당 장소 재고 조회')
    ON DUPLICATE KEY UPDATE id = id;
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM `role` r CROSS JOIN permission p
WHERE r.code = 'INVENTORY_OPERATOR' AND p.code = 'inventory:read'
ON DUPLICATE KEY UPDATE role_permission.id = role_permission.id;
