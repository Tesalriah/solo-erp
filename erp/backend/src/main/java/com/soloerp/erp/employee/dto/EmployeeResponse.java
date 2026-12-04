package com.soloerp.erp.employee.dto;

import java.util.List;

/** 장소는 코드로, 사원·부서·역할은 내부 식별자를 문자열로 표현한다. */
public record EmployeeResponse(String id, String employeeCode, String name, String departmentId, String locationId,
                               String employmentStatus, List<String> roleIds) {
}
