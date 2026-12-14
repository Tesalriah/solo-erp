-- 발주 초안 재요청은 작성 직원과 업무 요청 ID로 식별하며 기존 발주를 유지한다.
ALTER TABLE purchase_order
    ADD COLUMN purchase_request_id VARCHAR(64) NULL,
    ADD COLUMN request_hash CHAR(64) NULL,
    ADD UNIQUE KEY uk_purchase_order_2 (requested_by_employee_id, purchase_request_id);

INSERT INTO `role` (code, name) VALUES ('PURCHASE_OPERATOR', '구매 담당자')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO permission (code, name) VALUES ('purchase:manage', '발주 작성 및 조회')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='PURCHASE_OPERATOR' AND p.code='purchase:manage'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
