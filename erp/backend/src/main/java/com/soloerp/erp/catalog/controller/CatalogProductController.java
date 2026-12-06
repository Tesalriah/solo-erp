package com.soloerp.erp.catalog.controller;

import com.soloerp.erp.auth.security.StaffPrincipal;
import com.soloerp.erp.catalog.dto.CatalogInput.ProductCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.ProductEdit;
import com.soloerp.erp.catalog.dto.CatalogInput.ProductSearch;
import com.soloerp.erp.catalog.dto.CatalogInput.SkuCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.SkuEdit;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.dto.CatalogResponse.StaffProduct;
import com.soloerp.erp.catalog.dto.CatalogResponse.StaffSku;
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
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import tools.jackson.databind.JsonNode;

@RestController
@RequestMapping(path = "/api/v1/admin", produces = MediaType.APPLICATION_JSON_VALUE)
@PreAuthorize("hasAuthority('PERMISSION_" + CatalogAdministration.MANAGE_PERMISSION + "')")
public class CatalogProductController {
    private final CatalogAdministration catalog;

    CatalogProductController(CatalogAdministration catalog) {
        this.catalog = catalog;
    }

    // 상품명·SKU 코드·바코드 검색 결과를 카테고리·시즌·활성 상태로 좁힌다.
    @GetMapping("/products")
    public Page<StaffProduct> list(@RequestParam(required = false) String q, @RequestParam(required = false) String page,
                                   @RequestParam(required = false) String size, @RequestParam(required = false) String categoryId,
                                   @RequestParam(required = false) String seasonId, @RequestParam(required = false) String active,
                                   @AuthenticationPrincipal StaffPrincipal staff) {
        return catalog.listProducts(ProductSearch.from(q, page, size, categoryId, seasonId, active),
                staff.session().employeeId());
    }

    // 상품의 기준정보와 연결된 SKU·가격을 함께 조회한다.
    @GetMapping("/products/{id}")
    public StaffProduct detail(@PathVariable String id, @AuthenticationPrincipal StaffPrincipal staff) {
        return catalog.getProduct(id, staff.session().employeeId());
    }

    // 카테고리와 선택한 시즌에 상품을 등록하고 SKU 등록에 사용할 상품 ID를 반환한다.
    @PostMapping(path = "/products", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = ProductCreate.class)))
    public StaffProduct create(@RequestBody JsonNode body, @AuthenticationPrincipal StaffPrincipal staff,
                               HttpServletResponse response) {
        return catalog.createProduct(ProductCreate.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 입력한 상품 속성만 수정하며, SKU는 전용 요청에서 관리한다.
    @PatchMapping(path = "/products/{id}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = ProductEdit.class)))
    public StaffProduct edit(@PathVariable String id, @RequestBody JsonNode body,
                             @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return catalog.editProduct(id, ProductEdit.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 기존 상품의 색상·사이즈·가격을 등록하고 ERP가 발급한 SKU 코드를 반환한다.
    @PostMapping(path = "/products/{productId}/skus", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = SkuCreate.class)))
    public StaffSku createSku(@PathVariable String productId, @RequestBody JsonNode body,
                              @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return catalog.createSku(productId, SkuCreate.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }

    // 발급된 SKU 코드를 기준으로 바코드·가격·판매 활성 상태를 수정한다.
    @PatchMapping(path = "/skus/{skuId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    @io.swagger.v3.oas.annotations.parameters.RequestBody(required = true,
            content = @Content(schema = @Schema(implementation = SkuEdit.class)))
    public StaffSku editSku(@PathVariable String skuId, @RequestBody JsonNode body,
                            @AuthenticationPrincipal StaffPrincipal staff, HttpServletResponse response) {
        return catalog.editSku(skuId, SkuEdit.from(body), staff.session().employeeId(),
                response.getHeader(TraceIdFilter.TRACE_HEADER));
    }
}
