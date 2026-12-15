package com.soloerp.erp.catalog.repository;

import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.stream.Collectors;

import com.soloerp.erp.catalog.dto.CatalogInput.ProductSearch;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.entity.Category;
import com.soloerp.erp.catalog.entity.Product;
import com.soloerp.erp.catalog.entity.ProductSku;
import com.soloerp.erp.catalog.entity.ReferenceCode;
import com.soloerp.erp.catalog.entity.Season;
import com.soloerp.erp.catalog.entity.Supplier;

import jakarta.persistence.EntityManager;
import jakarta.persistence.LockModeType;

import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

@Repository
public class CatalogRepository {
    private final EntityManager entities;
    private final JdbcClient jdbc;

    CatalogRepository(EntityManager entities, JdbcClient jdbc) {
        this.entities = entities;
        this.jdbc = jdbc;
    }

    /** 테이블 이름은 내부 열거형으로만 선택한다. */
    public enum ReferenceKind {
        CATEGORY("category", Category.class, Category::new),
        SEASON("season", Season.class, Season::new),
        SUPPLIER("supplier", Supplier.class, Supplier::new);

        private final String table;
        private final Class<? extends ReferenceCode> type;
        private final BiFunction<String, String, ReferenceCode> factory;

        ReferenceKind(String table, Class<? extends ReferenceCode> type,
                      BiFunction<String, String, ReferenceCode> factory) {
            this.table = table;
            this.type = type;
            this.factory = factory;
        }

        public ReferenceCode create(String code, String name) {
            return factory.apply(code, name);
        }
    }

    // 로그인 당시 권한이 이후 회수되거나 사원 계정이 비활성화된 경우도 차단한다.
    public boolean hasActivePermission(long employeeId, String permission) {
        return jdbc.sql("""
                SELECT EXISTS (
                    SELECT 1
                    FROM employee e
                    JOIN user_account u ON u.employee_id = e.id
                    JOIN employee_role er ON er.employee_id = e.id
                    JOIN role_permission rp ON rp.role_id = er.role_id
                    JOIN permission p ON p.id = rp.permission_id
                    WHERE e.id = :employeeId AND e.employment_status = 'ACTIVE'
                        AND u.active = true AND p.code = :permission
                )
                """).param("employeeId", employeeId).param("permission", permission).query(Boolean.class).single();
    }

    public List<ReferenceCode> references(ReferenceKind kind, Search search) {
        String sql = "SELECT * FROM " + kind.table;
        if (search.q() != null) {
            sql += " WHERE (LOWER(name) LIKE :term ESCAPE '!' OR LOWER(code) LIKE :term ESCAPE '!')";
        }
        var query = entities.createNativeQuery(sql + " ORDER BY name, id LIMIT :limit OFFSET :offset", kind.type);
        if (search.q() != null) {
            query.setParameter("term", search.likePattern());
        }
        List<?> rows = query.setParameter("limit", search.size() + 1).setParameter("offset", search.offset()).getResultList();
        return rows.stream().map(ReferenceCode.class::cast).toList();
    }

    public ReferenceCode reference(ReferenceKind kind, long id, boolean forUpdate) {
        return entities.find(kind.type, id, forUpdate ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE);
    }

    // SKU 검색은 EXISTS로 처리해 SKU가 여러 개 일치해도 상품 행과 페이지 크기가 늘어나지 않는다.
    public List<Product> products(ProductSearch input) {
        return products(input, false, null);
    }

    // 채널 검색은 활성 상품과 활성 SKU를 대상으로 하며 바코드는 완전 일치로 찾는다.
    public List<Product> channelProducts(Search search, Long categoryId, String barcode) {
        return products(new ProductSearch(search, categoryId, null, true), true, barcode);
    }

    private List<Product> products(ProductSearch input, boolean channel, String barcode) {
        var search = input.search();
        var sql = new StringBuilder("SELECT p.* FROM product p WHERE 1 = 1");
        if (channel) {
            sql.append("""
                     AND EXISTS (SELECT 1 FROM product_variant v WHERE v.product_id = p.id AND v.active = TRUE
                    """);
            if (barcode != null) {
                sql.append(" AND v.barcode = :barcode");
            }
            sql.append(")");
        }
        if (search.q() != null) {
            sql.append("""
                     AND (LOWER(p.name) LIKE :term ESCAPE '!' OR EXISTS (
                        SELECT 1 FROM product_variant v WHERE v.product_id = p.id
                    """);
            if (channel) {
                sql.append(" AND v.active = TRUE");
            }
            sql.append("""
                            AND (LOWER(v.sku_code) LIKE :term ESCAPE '!' OR LOWER(v.barcode) LIKE :term ESCAPE '!')
                    ))
                    """);
        }
        if (input.categoryId() != null) {
            sql.append(" AND p.category_id = :categoryId");
        }
        if (input.seasonId() != null) {
            sql.append(" AND p.season_id = :seasonId");
        }
        if (input.active() != null) {
            sql.append(" AND p.active = :active");
        }
        sql.append(" ORDER BY p.name, p.id LIMIT :limit OFFSET :offset");
        var query = entities.createNativeQuery(sql.toString(), Product.class);
        if (barcode != null) {
            query.setParameter("barcode", barcode);
        }
        if (search.q() != null) {
            query.setParameter("term", search.likePattern());
        }
        if (input.categoryId() != null) {
            query.setParameter("categoryId", input.categoryId());
        }
        if (input.seasonId() != null) {
            query.setParameter("seasonId", input.seasonId());
        }
        if (input.active() != null) {
            query.setParameter("active", input.active());
        }
        List<?> rows = query.setParameter("limit", search.size() + 1).setParameter("offset", search.offset()).getResultList();
        return rows.stream().map(Product.class::cast).toList();
    }

    public Product product(long id, boolean forUpdate) {
        return entities.find(Product.class, id, forUpdate ? LockModeType.PESSIMISTIC_WRITE : LockModeType.NONE);
    }

    // 목록 페이지의 모든 SKU를 한 번에 조회한다. 첫 조회의 정렬 순서는 상품 응답에서 유지한다.
    public List<ProductSku> skus(List<Long> productIds) {
        if (productIds.isEmpty()) {
            return List.of();
        }
        return entities.createQuery("""
                SELECT sku FROM ProductSku sku WHERE sku.productId IN :productIds ORDER BY sku.id
                """, ProductSku.class).setParameter("productIds", productIds).getResultList();
    }

    public Set<String> issuedSkuCodes(String base) {
        return entities.createQuery("""
                SELECT sku.skuCode FROM ProductSku sku WHERE sku.skuCode = :base OR sku.skuCode LIKE :suffixed
                """, String.class).setParameter("base", base).setParameter("suffixed", base + "-%")
                .getResultList().stream().map(code -> code.toUpperCase(Locale.ROOT)).collect(Collectors.toSet());
    }

    // 같은 SKU에 대한 부분 수정은 행 잠금 아래에서 기존 값을 읽는다.
    public ProductSku lockSku(String code) {
        return entities.createQuery("SELECT sku FROM ProductSku sku WHERE sku.skuCode = :code", ProductSku.class)
                .setParameter("code", code).setLockMode(LockModeType.PESSIMISTIC_WRITE).getSingleResultOrNull();
    }

    public void add(Object entity) {
        entities.persist(entity);
    }
}
