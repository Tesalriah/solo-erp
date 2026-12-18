package com.soloerp.shop.auth.controller;

import com.soloerp.shop.auth.dto.MemberAccess;
import com.soloerp.shop.auth.dto.MemberCredentials.Login;
import com.soloerp.shop.auth.dto.MemberCredentials.Register;
import com.soloerp.shop.auth.dto.MemberIdentity;
import com.soloerp.shop.auth.service.ShopMemberAuthentication;
import jakarta.validation.Valid;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
class ShopMemberController {
    private final ShopMemberAuthentication members;

    ShopMemberController(ShopMemberAuthentication members) {
        this.members = members;
    }

    // 가입한 회원에게 Shop 고객 JWT를 발급한다.
    @PostMapping("/api/v1/members")
    ResponseEntity<MemberAccess> register(@Valid @RequestBody Register input) {
        return ResponseEntity.status(HttpStatus.CREATED).cacheControl(CacheControl.noStore()).body(members.register(input));
    }

    // 이메일과 비밀번호를 검증해 접근 토큰을 반환한다.
    @PostMapping("/api/v1/auth/sessions")
    ResponseEntity<MemberAccess> login(@Valid @RequestBody Login input) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(members.login(input));
    }

    // 요청 토큰이 가리키는 본인 회원 정보만 반환한다.
    @GetMapping("/api/v1/auth/session")
    ResponseEntity<MemberIdentity> current(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(members.current(jwt));
    }

    // 현재 토큰을 폐기해 만료 시각까지 다시 사용할 수 없게 한다.
    @DeleteMapping("/api/v1/auth/session")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void logout(@AuthenticationPrincipal Jwt jwt) {
        members.logout(jwt);
    }
}