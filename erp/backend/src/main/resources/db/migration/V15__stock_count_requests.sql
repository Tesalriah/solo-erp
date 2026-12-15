-- 기존 실사 원장을 보존하고 새 실사의 공개 코드와 업무 요청 키를 추가한다.
ALTER TABLE stock_count
    ADD COLUMN count_code VARCHAR(64) NULL,
    ADD COLUMN count_request_id VARCHAR(64) NULL,
    ADD COLUMN request_hash CHAR(64) NULL,
    ADD COLUMN reason VARCHAR(512) NULL,
    ADD UNIQUE KEY uk_stock_count_1 (count_code),
    ADD UNIQUE KEY uk_stock_count_2 (requested_by_employee_id, count_request_id),
    ADD KEY ix_stock_count_3 (location_id, recorded_at, id);

INSERT INTO permission (code,name) VALUES ('inventory:count','담당 장소 재고 실사 등록')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='INVENTORY_OPERATOR' AND p.code='inventory:count'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
