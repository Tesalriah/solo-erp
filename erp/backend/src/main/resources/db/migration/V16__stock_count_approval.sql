-- 실사 조정 결정의 업무 해시와 별도 승인 권한을 추가한다.
ALTER TABLE stock_count ADD COLUMN decision_hash CHAR(64) NULL;

INSERT INTO `role` (code,name) VALUES ('STOCK_COUNT_APPROVER','재고 실사 조정 승인 담당자')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO permission (code,name) VALUES ('inventory:count-approve','담당 장소 재고 실사 조정 승인')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id,permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='STOCK_COUNT_APPROVER' AND p.code='inventory:count-approve'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
