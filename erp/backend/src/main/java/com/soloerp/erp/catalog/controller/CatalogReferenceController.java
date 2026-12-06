package com.soloerp.erp.catalog.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.RefCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.RefEdit;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.dto.CatalogResponse.RefCode;
import com.soloerp.erp.catalog.repository.CatalogRepository.ReferenceKind;
import com.soloerp.erp.catalog.service.CatalogAdministration;
import com.soloerp.erp.web.TraceIdFilter;

import io.swagger.v3.oas.annotations.media.Content;
import io.swagger.v3.oas.annotations.media.Schema;

import jakarta.servlet.http.HttpServletResponse;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;

import tools.jackson.databind.JsonNode;

@PreAuthorize("hasAuthority('PERMISSION_" + CatalogAdministration.MANAGE_PERMISSION + "')")
public abstract class CatalogReferenceController {
    private final CatalogAdministration catalog;
    private final ReferenceKind kind;

    CatalogReferenceController(CatalogAdministration catalog, ReferenceKind kind) {
        this.catalog = catalog;
        this.kind = kind;
    }

    // 상품 선택에 사용할 카테고리 또는 시즌을 코드·이름으로 검색한다.
    @GetMapping
    public Page<RefCode> list(@RequestParam(required = false) String q,
                              @RequestParam(required = false) String page, @RequestParam(required = false) String size,
                              @AuthenticationPrincipal StaffPrincipal staff) {
        return catalog.listReferences(kind, Search.from(q, page, size), staff.session().employeeId());
    }

    // 상품에 연결할 기준정보의 ID와 현재 활성 상태를 조회한다.
    @GetMapping("/{id}")
    public RefCode detail(@PathVariable String id,
                          @AuthenticationPrincipal StaffPrincipal staff) {
        return catalog.getReference(kind, id, staff.session().employeeId());
    }

    // 카테고리나 시즌 코드를 등록하고 상품 입력에 사용할 ID를 반환한다.
    @PostMapping(consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = RefCreate.class)))
    @ResponseStatus(HttpStatus.CREATED)
    public RefCode create(@RequestBody JsonNode body,
                          @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return catalog.createReference(kind, RefCreate.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 발급된 코드를 유지하면서 이름과 활성 상태를 변경한다.
    @PatchMapping(path = "/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = RefEdit.class)))
    public RefCode edit(@PathVariable String id, @RequestBody JsonNode body,
                        @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return catalog.editReference(kind, id, RefEdit.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
