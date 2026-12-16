ALTER TABLE sales_return
    ADD COLUMN inspection_note VARCHAR(512) NULL,
    ADD COLUMN inspection_hash CHAR(64) NULL,
    ADD KEY ix_sales_return_location_status (location_id, status, requested_at, id);

INSERT INTO permission (code, name) VALUES ('inventory:return-inspect', '담당 장소 반품 검수 확정')
ON DUPLICATE KEY UPDATE name=VALUES(name);

INSERT INTO role_permission (role_id, permission_id)
SELECT r.id, p.id FROM `role` r CROSS JOIN permission p
WHERE r.code='INVENTORY_OPERATOR' AND p.code='inventory:return-inspect'
ON DUPLICATE KEY UPDATE permission_id=role_permission.permission_id;
