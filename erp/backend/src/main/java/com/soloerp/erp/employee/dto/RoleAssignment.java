package com.soloerp.erp.employee.dto;

import java.util.List;

import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/** 현재 역할 전체를 이 목록으로 교체한다. 빈 목록을 보내면 모든 역할을 해제한다. */
public record RoleAssignment(@NotNull List<@NotNull @Pattern(regexp = "[A-Za-z0-9_-]{1,64}") String> roleIds) {
}
