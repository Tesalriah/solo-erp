-- 발주 초안 작성과 승인·반려 권한을 분리한다.
INSERT INTO `role` (code, name) VALUES ('PURCHASE_APPROVER', '발주 승인 담당자')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO permission (code, name) VALUES ('purchase:approve', '다른 직원의 발주 승인 및 반려')
    ON DUPLICATE KEY UPDATE id=id;
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id,p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='PURCHASE_APPROVER' AND p.code='purchase:approve'
ON DUPLICATE KEY UPDATE role_permission.id=role_permission.id;
