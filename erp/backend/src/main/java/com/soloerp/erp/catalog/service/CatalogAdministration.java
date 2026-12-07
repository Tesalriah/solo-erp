package com.soloerp.erp.catalog.service;

import java.util.List;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.soloerp.erp.audit.repository.AuditLog;
import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.ProductCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.ProductEdit;
import com.soloerp.erp.catalog.dto.CatalogInput.ProductSearch;
import com.soloerp.erp.catalog.dto.CatalogInput.RefCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.RefEdit;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogInput.SkuCreate;
import com.soloerp.erp.catalog.dto.CatalogInput.SkuEdit;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.catalog.dto.CatalogResponse.RefCode;
import com.soloerp.erp.catalog.dto.CatalogResponse.StaffProduct;
import com.soloerp.erp.catalog.dto.CatalogResponse.StaffSku;
import com.soloerp.erp.catalog.entity.Product;
import com.soloerp.erp.catalog.entity.ProductSku;
import com.soloerp.erp.catalog.entity.ReferenceCode;
import com.soloerp.erp.catalog.repository.CatalogRepository;
import com.soloerp.erp.catalog.repository.CatalogRepository.ReferenceKind;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Isolation;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class CatalogAdministration {
    public static final String MANAGE_PERMISSION = "catalog:manage";

    private final CatalogRepository catalog;
    private final AuditLog audit;

    CatalogAdministration(CatalogRepository catalog, AuditLog audit) {
        this.catalog = catalog;
        this.audit = audit;
    }

    public Page<RefCode> listReferences(ReferenceKind kind, Search search, String actor) {
        requireCurrentPermission(actor);
        return page(catalog.references(kind, search), search, CatalogAdministration::response);
    }

    public RefCode getReference(ReferenceKind kind, String id, String actor) {
        requireCurrentPermission(actor);
        return response(reference(kind, id, false));
    }

    @Transactional
    public RefCode createReference(ReferenceKind kind, RefCreate input, String actor, String traceId) {
        requireCurrentPermission(actor);
        var reference = kind.create(input.code(), input.name());
        catalog.add(reference);
        record(actor, kind.name(), "CREATE", reference.id().toString(), traceId);
        return response(reference);
    }

    @Transactional
    public RefCode editReference(ReferenceKind kind, String id, RefEdit input, String actor, String traceId) {
        requireCurrentPermission(actor);
        var reference = reference(kind, id, true);
        if (input.name() != null) {
            reference.rename(input.name());
        }
        if (input.active() != null) {
            reference.changeActive(input.active());
        }
        record(actor, kind.name(), "UPDATE", id, traceId);
        return response(reference);
    }

    public Page<StaffProduct> listProducts(ProductSearch input, String actor) {
        requireCurrentPermission(actor);
        var search = input.search();
        var products = catalog.products(input);
        var pageIds = products.stream().limit(search.size()).map(Product::id).toList();
        var skus = catalog.skus(pageIds).stream().collect(Collectors.groupingBy(ProductSku::productId));
        return page(products, search, product -> response(product, skus.getOrDefault(product.id(), List.of())));
    }

    public StaffProduct getProduct(String id, String actor) {
        requireCurrentPermission(actor);
        var product = product(id, false);
        return response(product, catalog.skus(List.of(product.id())));
    }

    @Transactional
    public StaffProduct createProduct(ProductCreate input, String actor, String traceId) {
        requireCurrentPermission(actor);
        var product = new Product(input.name(), relatedId(ReferenceKind.CATEGORY, input.categoryId(), "categoryId"),
                relatedId(ReferenceKind.SEASON, input.seasonId(), "seasonId"));
        catalog.add(product);
        record(actor, "PRODUCT", "CREATE", product.id().toString(), traceId);
        return response(product, List.of());
    }

    // 부분 수정과 감사 기록은 같은 트랜잭션에 둔다. 명시된 null만 시즌 연결을 해제한다.
    @Transactional
    public StaffProduct editProduct(String id, ProductEdit input, String actor, String traceId) {
        requireCurrentPermission(actor);
        var product = product(id, true);
        if (input.name() != null) {
            product.rename(input.name());
        }
        if (input.categoryId() != null) {
            product.changeCategory(relatedId(ReferenceKind.CATEGORY, input.categoryId(), "categoryId"));
        }
        if (input.seasonSpecified()) {
            product.changeSeason(relatedId(ReferenceKind.SEASON, input.seasonId(), "seasonId"));
        }
        if (input.active() != null) {
            product.changeActive(input.active());
        }
        record(actor, "PRODUCT", "UPDATE", id, traceId);
        return response(product, catalog.skus(List.of(product.id())));
    }

    @Transactional(isolation = Isolation.READ_COMMITTED)
    public StaffSku createSku(String productId, SkuCreate input, String actor, String traceId) {
        requireCurrentPermission(actor);
        var product = product(productId, true);
        // 상품 행을 잠근 뒤 직전 발급 결과를 읽어 같은 상품의 동시 발급을 직렬화한다.
        var base = SkuCode.base(product.id(), input.color(), input.size());
        var code = SkuCode.next(base, catalog.issuedSkuCodes(base));
        var sku = new ProductSku(product.id(), code, input.color(), input.size(), input.barcode(), input.purchaseCost(),
                input.basePrice());
        catalog.add(sku);
        record(actor, "SKU", "CREATE", code, traceId);
        return response(sku);
    }

    @Transactional
    public StaffSku editSku(String code, SkuEdit input, String actor, String traceId) {
        requireCurrentPermission(actor);
        var sku = catalog.lockSku(CatalogInput.code(code, "skuId"));
        if (sku == null) {
            throw notFound("SKU를 찾을 수 없습니다.");
        }
        if (input.barcodeSpecified()) {
            sku.changeBarcode(input.barcode());
        }
        if (input.purchaseCost() != null) {
            sku.changePurchaseCost(input.purchaseCost());
        }
        if (input.basePrice() != null) {
            sku.changeBasePrice(input.basePrice());
        }
        if (input.active() != null) {
            sku.changeActive(input.active());
        }
        record(actor, "SKU", "UPDATE", sku.skuCode(), traceId);
        return response(sku);
    }

    private void requireCurrentPermission(String actor) {
        if (!catalog.hasActivePermission(Long.parseLong(actor), MANAGE_PERMISSION)) {
            throw new AccessDeniedException("상품 기준정보 관리 권한이 필요합니다.");
        }
    }

    private ReferenceCode reference(ReferenceKind kind, String value, boolean forUpdate) {
        var reference = catalog.reference(kind, CatalogInput.id(value, "id"), forUpdate);
        if (reference == null) {
            throw notFound("기준정보를 찾을 수 없습니다.");
        }
        return reference;
    }

    private Product product(String value, boolean forUpdate) {
        var product = catalog.product(CatalogInput.id(value, "productId"), forUpdate);
        if (product == null) {
            throw notFound("상품을 찾을 수 없습니다.");
        }
        return product;
    }

    private Long relatedId(ReferenceKind kind, String value, String field) {
        if (value == null) {
            return null;
        }
        long id = CatalogInput.id(value, field);
        if (catalog.reference(kind, id, false) == null) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", field + "에 존재하는 기준정보를 지정해 주세요.");
        }
        return id;
    }

    private void record(String actor, String targetType, String action, String target, String traceId) {
        audit.recordSuccess("EMPLOYEE", actor, targetType + "_" + action, targetType, target, traceId);
    }

    private static ApiProblem notFound(String message) {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", message);
    }

    private static <T, R> Page<R> page(List<T> rows, Search search, Function<T, R> map) {
        return new Page<>(rows.stream().limit(search.size()).map(map).toList(), search.page(), search.size(),
                rows.size() > search.size());
    }

    private static RefCode response(ReferenceCode entity) {
        return new RefCode(entity.id().toString(), entity.code(), entity.name(), entity.active());
    }

    private static StaffProduct response(Product product, List<ProductSku> skus) {
        var seasonId = product.seasonId() == null ? null : product.seasonId().toString();
        return new StaffProduct(product.id().toString(), product.name(), product.categoryId().toString(), seasonId,
                product.active(), skus.stream().map(CatalogAdministration::response).toList());
    }

    private static StaffSku response(ProductSku sku) {
        return new StaffSku(sku.skuCode(), sku.barcode(), sku.color(), sku.size(), sku.purchaseCost().toPlainString(),
                sku.basePrice().toPlainString(), sku.active());
    }
}
