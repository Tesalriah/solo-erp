-- 기존 입고 기록을 유지하고 새 입고에는 요청 ID와 확정 직원을 보존한다.
ALTER TABLE inbound
    ADD COLUMN receipt_request_id VARCHAR(64) NULL,
    ADD COLUMN request_hash CHAR(64) NULL,
    ADD COLUMN confirmed_by_employee_id BIGINT NULL,
    ADD UNIQUE KEY uk_inbound_2 (confirmed_by_employee_id, receipt_request_id),
    ADD CONSTRAINT fk_inbound_3 FOREIGN KEY (confirmed_by_employee_id) REFERENCES employee (id);

INSERT INTO permission (code, name) VALUES ('inventory:receive', '담당 장소 발주 입고 확정')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='INVENTORY_OPERATOR' AND p.code='inventory:receive'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
