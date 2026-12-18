package com.soloerp.shop.auth.repository;

import java.time.Instant;
import java.util.Optional;
import java.util.UUID;

import com.soloerp.shop.auth.dto.MemberIdentity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class ShopMemberAccounts {
    private final JdbcClient jdbc;

    ShopMemberAccounts(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public void insert(String email, String displayName, String passwordHash) {
        jdbc.sql("""
                INSERT INTO member (email, display_name, password_hash, created_at)
                VALUES (:email, :displayName, :passwordHash, UTC_TIMESTAMP(6))
                """).param("email", email).param("displayName", displayName).param("passwordHash", passwordHash)
                .update();
    }

    public Optional<Account> findForLogin(String email) {
        return jdbc.sql("""
                SELECT id, email, display_name, password_hash, active FROM member WHERE email = :email
                """).param("email", email).query(Account.class).optional();
    }

    // 유효한 서명이 확인된 토큰만 현재 회원 상태와 로그아웃 기록을 대조한다.
    public boolean isActive(long memberId, UUID tokenId) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1 FROM member
                    WHERE id = :id AND active = TRUE AND NOT EXISTS (
                        SELECT 1 FROM member_token_revocation WHERE token_id = :tokenId
                    )
                )
                """).param("id", memberId).param("tokenId", tokenId.toString()).query(Boolean.class).single();
    }

    public Optional<MemberIdentity> findIdentity(long memberId) {
        return jdbc.sql("""
                SELECT id, email, display_name FROM member WHERE id = :id AND active = TRUE
                """).param("id", memberId).query((row, index) -> new MemberIdentity(
                        Long.toString(row.getLong("id")), row.getString("email"), row.getString("display_name")))
                .optional();
    }

    public void revoke(UUID tokenId, Instant expiresAt) {
        jdbc.sql("DELETE FROM member_token_revocation WHERE expires_at <= UTC_TIMESTAMP(6)").update();
        jdbc.sql("""
                INSERT INTO member_token_revocation (token_id, expires_at)
                VALUES (:tokenId, :expiresAt)
                ON DUPLICATE KEY UPDATE token_id = token_id
                """).param("tokenId", tokenId.toString()).param("expiresAt", java.sql.Timestamp.from(expiresAt)).update();
    }

    /** 해시와 활성 상태는 로그인 검증에만 사용한다. */
    public record Account(long id, String email, String displayName, String passwordHash, boolean active) {
        public MemberIdentity identity() {
            return new MemberIdentity(Long.toString(id), email, displayName);
        }
    }
}