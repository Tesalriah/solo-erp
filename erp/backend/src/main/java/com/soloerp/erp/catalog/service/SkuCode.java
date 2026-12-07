package com.soloerp.erp.catalog.service;

import java.text.Normalizer;
import java.util.HexFormat;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/** 상품과 판매 옵션을 읽을 수 있는 신규 SKU 코드의 형식을 정의한다. */
final class SkuCode {
    private static final Pattern OPTION_SEPARATORS = Pattern.compile("[^A-Z0-9]+");
    private static final HexFormat HEX = HexFormat.of().withUpperCase();

    private SkuCode() {
    }

    static String base(long productId, String color, String size) {
        return String.format(Locale.ROOT, "P%06d-%s-%s", productId, colorCode(color), sizeCode(size));
    }

    static String next(String base, Set<String> issued) {
        if (!issued.contains(base)) {
            return base;
        }
        // 같은 옵션 약어가 붙는 경우에만 순번을 붙여 먼저 발급된 코드를 보존한다.
        for (int sequence = 2; ; sequence++) {
            String candidate = String.format(Locale.ROOT, "%s-%02d", base, sequence);
            if (!issued.contains(candidate)) {
                return candidate;
            }
        }
    }

    private static String colorCode(String color) {
        String name = normalized(color);
        return switch (name) {
            case "네이비", "남색", "NAVY", "NV" -> "NV";
            case "블랙", "검정", "검은색", "BLACK", "BK" -> "BK";
            case "화이트", "흰색", "WHITE", "WH" -> "WH";
            case "오프화이트", "OFFWHITE", "OFF WHITE", "OFF-WHITE", "OW" -> "OW";
            case "아이보리", "IVORY", "IV" -> "IV";
            case "베이지", "BEIGE", "BE" -> "BE";
            case "회색", "그레이", "GRAY", "GREY", "GY" -> "GY";
            case "차콜", "CHARCOAL", "CH" -> "CH";
            case "파랑", "파란색", "블루", "BLUE", "BL" -> "BL";
            case "빨강", "빨간색", "레드", "RED", "RD" -> "RD";
            case "초록", "초록색", "그린", "GREEN", "GN" -> "GN";
            case "핑크", "분홍색", "PINK", "PK" -> "PK";
            case "브라운", "갈색", "BROWN", "BR" -> "BR";
            default -> optionCode(name, "C");
        };
    }

    private static String sizeCode(String size) {
        String name = normalized(size);
        return switch (name) {
            case "프리", "프리사이즈", "프리 사이즈", "FREE SIZE", "FREESIZE" -> "FREE";
            default -> optionCode(name, "S");
        };
    }

    private static String optionCode(String name, String prefix) {
        String ascii = OPTION_SEPARATORS.matcher(name).replaceAll("");
        if (ascii.isEmpty()) {
            // 정해진 약어가 없는 옵션도 등록할 수 있게 짧고 재현 가능한 값을 사용한다.
            return prefix + HEX.toHexDigits(name.hashCode());
        }
        return ascii.substring(0, Math.min(ascii.length(), 12));
    }

    private static String normalized(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFKC).strip().toUpperCase(Locale.ROOT);
    }
}
