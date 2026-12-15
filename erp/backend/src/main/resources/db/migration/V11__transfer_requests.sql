-- 기존 이동 이력을 보존하고 새 이동 요청의 업무 키를 추가한다.
ALTER TABLE stock_transfer
    ADD COLUMN transfer_request_id VARCHAR(64) NULL,
    ADD COLUMN request_hash CHAR(64) NULL,
    ADD UNIQUE KEY uk_stock_transfer_2 (requested_by_employee_id, transfer_request_id);

INSERT INTO `role` (code,name) VALUES ('TRANSFER_APPROVER','재고 이동 승인 담당자')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO permission (code,name) VALUES
    ('inventory:transfer','담당 장소 재고 이동 요청'),
    ('inventory:transfer-approve','담당 출발 장소 재고 이동 승인')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE (r.code='INVENTORY_OPERATOR' AND p.code='inventory:transfer')
   OR (r.code='TRANSFER_APPROVER' AND p.code='inventory:transfer-approve')
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
