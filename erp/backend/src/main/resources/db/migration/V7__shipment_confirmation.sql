-- 기존 출고 기록을 유지하면서 새 출고에 공개 코드와 확정 직원을 기록한다.
ALTER TABLE outbound
    ADD COLUMN shipment_code VARCHAR(64) NULL,
    ADD COLUMN confirmed_by_employee_id BIGINT NULL,
    ADD UNIQUE KEY uk_outbound_2 (shipment_code),
    ADD CONSTRAINT fk_outbound_3 FOREIGN KEY (confirmed_by_employee_id) REFERENCES employee (id);

INSERT INTO permission (code, name) VALUES ('inventory:ship', '담당 장소 주문 출고 확정')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='INVENTORY_OPERATOR' AND p.code='inventory:ship'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
