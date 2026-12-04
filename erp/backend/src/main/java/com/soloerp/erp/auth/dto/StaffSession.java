package com.soloerp.erp.auth.dto;

import java.io.Serializable;
import java.util.List;

/** 직원 ID는 ERP 내부 식별자를 문자열로 표현한다. 역할과 소속 장소는 각각 코드로 반환한다. */
public record StaffSession(String employeeId, String displayName, List<String> roles, List<String> locationIds)
        implements Serializable {
}
