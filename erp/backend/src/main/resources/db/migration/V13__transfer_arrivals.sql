-- 도착 시도별 업무 요청 키를 보존하고 실측 이력을 연결한다.
CREATE TABLE stock_transfer_arrival (
    id BIGINT NOT NULL AUTO_INCREMENT,
    transfer_id BIGINT NOT NULL,
    request_id VARCHAR(64) NOT NULL,
    request_hash CHAR(64) NOT NULL,
    PRIMARY KEY (id),
    UNIQUE KEY uk_stock_transfer_arrival_1 (transfer_id, request_id),
    CONSTRAINT fk_stock_transfer_arrival_1 FOREIGN KEY (transfer_id) REFERENCES stock_transfer(id)
) ENGINE=InnoDB;

ALTER TABLE stock_transfer_event ADD COLUMN arrival_id BIGINT NULL,
    ADD CONSTRAINT fk_stock_transfer_event_4 FOREIGN KEY (arrival_id) REFERENCES stock_transfer_arrival(id);

INSERT INTO permission (code,name) VALUES ('inventory:transfer-receive','담당 도착 장소 재고 이동 입고')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='INVENTORY_OPERATOR' AND p.code='inventory:transfer-receive'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
