INSERT INTO `role` (code,name) VALUES ('AUDIT_READER','감사 조회 담당자')
ON DUPLICATE KEY UPDATE id=id;

INSERT INTO permission (code,name) VALUES ('audit:read','ERP 감사 로그 조회')
ON DUPLICATE KEY UPDATE id=id;

INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='AUDIT_READER' AND p.code='audit:read'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
