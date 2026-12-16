-- 새 DB에서도 최초 관리자 설정 전에 역할과 권한 연결이 존재하도록 한다.
INSERT INTO `role` (code, name) VALUES ('HQ_ADMIN', '본사 관리자')
ON DUPLICATE KEY UPDATE id = id;
INSERT INTO permission (code, name) VALUES ('statistics:sales', '전사 매출 통계 조회')
ON DUPLICATE KEY UPDATE name=VALUES(name);

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='HQ_ADMIN' AND p.code='statistics:sales'
ON DUPLICATE KEY UPDATE permission_id=role_permission.permission_id;
