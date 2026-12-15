package com.soloerp.erp.employee.dto;

/** POS가 매장 업무에 필요한 현재 직원 코드·재직 상태·소속을 확인하는 응답이다. */
public record PosAccess(String employeeCode, String employmentStatus, String locationId) {
}
