package com.soloerp.erp.catalog.dto;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

import com.soloerp.erp.location.entity.Location.Type;
import com.soloerp.erp.web.ApiProblem;

import io.swagger.v3.oas.annotations.media.Schema;

import org.springframework.http.HttpStatus;

import tools.jackson.databind.JsonNode;

/** 기준정보 API의 JSON 타입과 PATCH 필드의 포함 여부를 검증한다. */
public final class CatalogInput {
    private static final Pattern CODE = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final Pattern WON = Pattern.compile("0|[1-9][0-9]{0,14}");

    private CatalogInput() {
    }

    /** 카테고리·시즌에 발급할 업무 코드와 표시 이름을 받는다. */
    public record RefCreate(String code, String name) {
        public static RefCreate from(JsonNode json) {
            fields(json, "code", "name");
            return new RefCreate(CatalogInput.code(text(json.get("code"), "code", 64, false), "code"),
                    text(json.get("name"), "name", 160, false));
        }
    }

    /** 생략한 이름과 활성 상태는 기존 값을 유지한다. */
    public record RefEdit(String name, Boolean active) {
        public static RefEdit from(JsonNode json) {
            fields(json, "name", "active");
            return new RefEdit(optionalText(json, "name", 160), bool(json.get("active"), "active"));
        }
    }

    /** 본사·물류센터·매장에 발급할 코드와 이름, 장소 유형을 받는다. */
    public record LocationCreate(String code, String name, Type type) {
        public static LocationCreate from(JsonNode json) {
            fields(json, "code", "name", "type");
            String value = text(json.get("type"), "type", 32, false);
            Type type;
            try {
                type = Type.valueOf(value);
            } catch (IllegalArgumentException error) {
                throw invalid("type");
            }
            return new LocationCreate(CatalogInput.code(text(json.get("code"), "code", 64, false), "code"),
                    text(json.get("name"), "name", 160, false), type);
        }
    }

    /** 상품은 카테고리에 속하며 시즌 지정은 선택이다. */
    public record ProductCreate(String name, String categoryId, String seasonId) {
        public static ProductCreate from(JsonNode json) {
            fields(json, "name", "categoryId", "seasonId");
            return new ProductCreate(text(json.get("name"), "name", 160, false),
                    code(text(json.get("categoryId"), "categoryId", 64, false), "categoryId"),
                    nullableCode(json.get("seasonId"), "seasonId"));
        }
    }

    /** seasonId를 null로 보내면 기존 시즌 연결을 해제한다. */
    public record ProductEdit(String name, String categoryId, @Schema(hidden = true) boolean seasonSpecified, String seasonId, Boolean active) {
        public static ProductEdit from(JsonNode json) {
            fields(json, "name", "categoryId", "seasonId", "active");
            return new ProductEdit(optionalText(json, "name", 160), code(optionalText(json, "categoryId", 64), "categoryId"),
                    json.has("seasonId"), nullableCode(json.get("seasonId"), "seasonId"), bool(json.get("active"), "active"));
        }
    }

    /** SKU 코드는 서버가 발급하며 매입단가와 기준가격은 원 단위 문자열로 받는다. */
    public record SkuCreate(String color, String size, String barcode, @Schema(type = "string") BigDecimal purchaseCost, @Schema(type = "string") BigDecimal basePrice) {
        public static SkuCreate from(JsonNode json) {
            fields(json, "color", "size", "barcode", "purchaseCost", "basePrice");
            return new SkuCreate(text(json.get("color"), "color", 160, false),
                    text(json.get("size"), "size", 160, false), nullableText(json.get("barcode"), "barcode", 64),
                    money(json.get("purchaseCost"), "purchaseCost", false), money(json.get("basePrice"), "basePrice", false));
        }
    }

    /** barcode를 null로 보내면 연결을 해제하며 SKU 코드·색상·사이즈는 유지한다. */
    public record SkuEdit(@Schema(hidden = true) boolean barcodeSpecified, String barcode, @Schema(type = "string") BigDecimal purchaseCost, @Schema(type = "string") BigDecimal basePrice,
                          Boolean active) {
        public static SkuEdit from(JsonNode json) {
            fields(json, "barcode", "purchaseCost", "basePrice", "active");
            return new SkuEdit(json.has("barcode"), nullableText(json.get("barcode"), "barcode", 64),
                    money(json.get("purchaseCost"), "purchaseCost", true), money(json.get("basePrice"), "basePrice", true),
                    bool(json.get("active"), "active"));
        }
    }

    /** 검색은 0부터 시작하는 페이지와 최대 100건의 조회 크기를 사용한다. */
    public record Search(String q, int page, int size) {
        public Search {
            if (q != null && (q.isBlank() || q.codePointCount(0, q.length()) > 100)) {
                throw invalid("q");
            }
            if (page < 0) {
                throw invalid("page");
            }
            if (size < 1 || size > 100) {
                throw invalid("size");
            }
        }

        public static Search from(String q, String page, String size) {
            return new Search(q, page == null ? 0 : integer(page, "page"), size == null ? 20 : integer(size, "size"));
        }

        // 검색어의 LIKE 특수 문자를 이스케이프해 입력한 문자열로 검색한다.
        public String likePattern() {
            return "%" + q.toLowerCase(Locale.ROOT).replace("!", "!!").replace("%", "!%").replace("_", "!_") + "%";
        }

        public long offset() {
            return (long) page * size;
        }
    }

    /** 상품 목록에서 카테고리, 시즌, 상품의 활성 상태를 조합해 검색한다. */
    public record ProductSearch(Search search, Long categoryId, Long seasonId, Boolean active) {
        public static ProductSearch from(String q, String page, String size, String categoryId, String seasonId, String active) {
            return new ProductSearch(Search.from(q, page, size),
                    categoryId == null ? null : id(categoryId, "categoryId"),
                    seasonId == null ? null : id(seasonId, "seasonId"), queryBoolean(active));
        }
    }

    public static long id(String value, String field) {
        if (!value.matches("[1-9][0-9]{0,18}")) {
            throw invalid(field);
        }
        try {
            return Long.parseLong(value);
        } catch (NumberFormatException error) {
            throw invalid(field);
        }
    }

    public static String code(String value, String field) {
        if (value != null && !CODE.matcher(value).matches()) {
            throw invalid(field);
        }
        return value;
    }

    private static String nullableCode(JsonNode node, String field) {
        return code(nullableText(node, field, 64), field);
    }

    private static void fields(JsonNode json, String... allowed) {
        if (json == null || !json.isObject()) {
            throw invalid("body");
        }
        var accepted = Set.of(allowed);
        for (String field : json.propertyNames()) {
            if (!accepted.contains(field)) {
                throw invalid(field);
            }
        }
    }

    private static String optionalText(JsonNode json, String field, int max) {
        return text(json.get(field), field, max, true);
    }

    private static String nullableText(JsonNode node, String field, int max) {
        return node == null || node.isNull() ? null : text(node, field, max, false);
    }

    private static String text(JsonNode node, String field, int max, boolean optional) {
        if (node == null && optional) {
            return null;
        }
        if (node == null || !node.isString()) {
            throw invalid(field);
        }
        String value = node.stringValue();
        if (value.isBlank() || value.codePointCount(0, value.length()) > max) {
            throw invalid(field);
        }
        return value;
    }

    private static Boolean bool(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        if (!node.isBoolean()) {
            throw invalid(field);
        }
        return node.asBoolean();
    }

    private static Boolean queryBoolean(String active) {
        if (active == null) {
            return null;
        }
        return switch (active) {
            case "true" -> true;
            case "false" -> false;
            default -> throw invalid("active");
        };
    }

    private static BigDecimal money(JsonNode node, String field, boolean optional) {
        String value = text(node, field, 15, optional);
        if (value == null) {
            return null;
        }
        if (!WON.matcher(value).matches()) {
            throw invalid(field);
        }
        return new BigDecimal(value);
    }

    private static int integer(String value, String field) {
        try {
            return Integer.parseInt(value);
        } catch (NumberFormatException error) {
            throw invalid(field);
        }
    }

    private static ApiProblem invalid(String field) {
        return new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", field + " 필드의 값을 확인해 주세요.");
    }
}
