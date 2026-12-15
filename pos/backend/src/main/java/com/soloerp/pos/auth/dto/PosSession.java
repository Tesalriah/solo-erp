package com.soloerp.pos.auth.dto;

/** POS 직원·매장은 로컬 식별자, 장소는 ERP 장소 코드로 응답한다. 표시명은 POS 로그인 ID다. */
public record PosSession(String employeeId, String displayName, String storeId, String locationId) {
}
