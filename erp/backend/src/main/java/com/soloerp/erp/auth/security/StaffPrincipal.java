package com.soloerp.erp.auth.security;

import java.io.Serial;
import java.util.stream.Stream;

import com.soloerp.erp.auth.dto.StaffSession;
import com.soloerp.erp.auth.repository.StaffAccountRepository;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;

public class StaffPrincipal extends User {

    @Serial
    private static final long serialVersionUID = 1L;

    private final StaffSession session;

    StaffPrincipal(StaffAccountRepository.Account account) {
        super(account.loginId(), account.passwordHash(), account.enabled(), true, true, true,
                Stream.concat(
                                account.roles().stream().map(code -> "ROLE_" + code),
                                account.permissions().stream().map(code -> "PERMISSION_" + code))
                        .map(SimpleGrantedAuthority::new)
                        .toList());
        this.session = new StaffSession(Long.toString(account.employeeId()), account.displayName(),
                account.roles(), account.locationCodes());
    }

    public StaffSession session() {
        return session;
    }
}
