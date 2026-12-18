-- Shop 고객이 로그아웃한 접근 토큰의 식별자와 만료 시각을 저장한다.
CREATE TABLE member_token_revocation (
    token_id CHAR(36) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    PRIMARY KEY (token_id),
    KEY ix_member_token_revocation_expiry (expires_at)
) ENGINE=InnoDB;