-- 카테고리·시즌의 활성 상태를 저장하고 색상·사이즈 길이를 API 계약에 맞춘다.
ALTER TABLE category ADD COLUMN active TINYINT(1) NOT NULL DEFAULT 1;
ALTER TABLE season ADD COLUMN active TINYINT(1) NOT NULL DEFAULT 1;
ALTER TABLE product_variant
    MODIFY COLUMN color VARCHAR(160) NOT NULL,
    MODIFY COLUMN size VARCHAR(160) NOT NULL;

-- 관리자가 이 역할을 부여한 직원에게만 상품 기준정보 관리 권한을 부여한다.
INSERT INTO `role` (code, name) VALUES ('CATALOG_MANAGER', '기준정보 담당자')
    ON DUPLICATE KEY UPDATE id = id;
INSERT INTO permission (code, name) VALUES ('catalog:manage', '상품 기준정보 관리')
    ON DUPLICATE KEY UPDATE id = id;
INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM `role` r CROSS JOIN permission p
WHERE r.code = 'CATALOG_MANAGER' AND p.code = 'catalog:manage'
ON DUPLICATE KEY UPDATE role_permission.id = role_permission.id;
