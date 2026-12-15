package com.soloerp.pos.auth.security;

import java.util.List;

import com.soloerp.pos.auth.dto.PosSession;
import com.soloerp.pos.auth.repository.PosAccountRepository.Account;
import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import org.springframework.security.core.userdetails.User;

/** POS의 로그인 매장을 세션에 묶고 인증 성공 시 비밀번호 해시를 제거한다. */
public final class PosPrincipal extends User {
    private final StoreScope scope;

    PosPrincipal(Account account) {
        super(account.loginId(), account.passwordHash(), List.of());
        this.scope = account.scope();
    }

    public StoreScope scope() {
        return scope;
    }

    public PosSession session() {
        return new PosSession(Long.toString(scope.employeeId()), getUsername(),
                Long.toString(scope.storeId()), scope.erpLocationCode());
    }
}
