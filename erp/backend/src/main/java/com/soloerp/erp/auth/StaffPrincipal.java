package com.soloerp.erp.auth;

import java.io.Serial;
import java.util.stream.Stream;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

class StaffPrincipal extends User {

    @Serial
    private static final long serialVersionUID = 1L;

    private final StaffSession session;

    StaffPrincipal(StaffAccounts.Account account) {
        super(account.loginId(), account.passwordHash(), account.enabled(), true, true, true,
                Stream.concat(
                                account.session().roles().stream().map(code -> "ROLE_" + code),
                                account.permissions().stream().map(code -> "PERMISSION_" + code))
                        .map(SimpleGrantedAuthority::new)
                        .toList());
        this.session = account.session();
    }

    StaffSession session() {
        return session;
    }
}
