package com.soloerp.erp.integrationauth.security;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.oauth2.jwt.Jwt;

/** 서버 간 인증으로 확인한 장소 범위를 업무 조회에 적용한다. */
public final class ChannelAccess {
    private ChannelAccess() {
    }

    public static String requireSalesChannel(Jwt channel) {
        String source = channel.getClaimAsString("source_system");
        if (!"POS".equals(source) && !"SHOP".equals(source)) {
            throw new AccessDeniedException("업무에 등록된 서비스 채널이 필요합니다.");
        }
        return source;
    }

    public static String requireLocation(Jwt channel, String requested) {
        var locations = channel.getClaimAsStringList("locations");
        if (locations != null) {
            for (String code : locations) {
                if (code.equalsIgnoreCase(requested)) {
                    return code;
                }
            }
        }
        throw new AccessDeniedException("허용된 장소의 데이터만 조회할 수 있습니다.");
    }
}
