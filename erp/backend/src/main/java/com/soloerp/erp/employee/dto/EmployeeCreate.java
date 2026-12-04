package com.soloerp.erp.employee.dto;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

/** 부서와 장소는 선택 사항이며, 장소 식별자에는 공개 장소 코드를 사용한다. */
public record EmployeeCreate(
        @NotEmpty @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String employeeCode,
        @NotEmpty @Size(max = 160) String name,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String departmentId,
        @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String locationId) {
}
