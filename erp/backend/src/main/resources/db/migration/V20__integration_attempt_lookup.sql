INSERT INTO `role` (code,name) VALUES ('INTEGRATION_OPERATOR','연동 운영자')
ON DUPLICATE KEY UPDATE id=id;
INSERT INTO permission (code,name) VALUES ('integration:read','ERP 연동 시도 조회')
ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='INTEGRATION_OPERATOR' AND p.code='integration:read'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;

ALTER TABLE integration_log
    ADD KEY ix_integration_attempt_sequence (integration_client_id, operation, transaction_id, occurred_at, id);
