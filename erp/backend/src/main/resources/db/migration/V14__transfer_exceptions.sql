-- 이동 예외의 원인과 승인자를 보존하고 같은 업무 요청을 한 건으로 관리한다.
CREATE TABLE stock_transfer_exception (
    id BIGINT NOT NULL AUTO_INCREMENT,
    exception_code VARCHAR(64) NOT NULL,
    transfer_id BIGINT NOT NULL,
    transfer_item_id BIGINT NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    exception_type VARCHAR(32) NOT NULL,
    quantity INT UNSIGNED NOT NULL,
    reason VARCHAR(512) NOT NULL,
    status VARCHAR(32) NOT NULL,
    requested_by_employee_id BIGINT NOT NULL,
    decided_by_employee_id BIGINT NULL,
    decision_hash CHAR(64) NULL,
    requested_at DATETIME(6) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_stock_transfer_exception_1 (exception_code),
    UNIQUE KEY uk_stock_transfer_exception_2 (transfer_id, request_id),
    KEY ix_stock_transfer_exception_3 (transfer_item_id, exception_type, status),
    CONSTRAINT fk_stock_transfer_exception_1 FOREIGN KEY (transfer_id) REFERENCES stock_transfer(id),
    CONSTRAINT fk_stock_transfer_exception_2 FOREIGN KEY (transfer_item_id) REFERENCES stock_transfer_item(id),
    CONSTRAINT fk_stock_transfer_exception_3 FOREIGN KEY (requested_by_employee_id) REFERENCES employee(id),
    CONSTRAINT fk_stock_transfer_exception_4 FOREIGN KEY (decided_by_employee_id) REFERENCES employee(id),
    CHECK (quantity > 0),
    CHECK (decided_by_employee_id IS NULL OR decided_by_employee_id <> requested_by_employee_id)
) ENGINE=InnoDB;

ALTER TABLE stock_transfer_event ADD COLUMN exception_id BIGINT NULL,
    ADD CONSTRAINT fk_stock_transfer_event_5 FOREIGN KEY (exception_id) REFERENCES stock_transfer_exception(id);

INSERT INTO permission (code,name) VALUES
    ('inventory:transfer-exception','담당 도착 장소 이동 예외 요청'),
    ('inventory:transfer-exception-approve','담당 도착 장소 이동 예외 승인')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE (r.code='INVENTORY_OPERATOR' AND p.code='inventory:transfer-exception')
   OR (r.code='TRANSFER_APPROVER' AND p.code='inventory:transfer-exception-approve')
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
