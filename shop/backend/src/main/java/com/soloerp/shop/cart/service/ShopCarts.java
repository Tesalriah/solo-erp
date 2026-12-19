package com.soloerp.shop.cart.service;

import java.math.BigDecimal;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

import com.soloerp.shop.cart.dto.Cart;
import com.soloerp.shop.cart.repository.ShopCartRepository;
import com.soloerp.shop.cart.repository.ShopCartRepository.Item;
import com.soloerp.shop.cart.repository.ShopCartRepository.State;
import com.soloerp.shop.integration.ShopErpCatalog;
import com.soloerp.shop.integration.ShopErpCatalog.Offer;
import com.soloerp.shop.integration.ShopErpInventory;
import com.soloerp.shop.web.ShopApiProblem;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

@Service
public class ShopCarts {
    private static final Pattern SKU = Pattern.compile("[A-Za-z0-9_-]{1,64}");
    private static final int MAX_DISTINCT_SKUS = 100;

    private final ShopCartRepository carts;
    private final ShopErpCatalog catalog;
    private final ShopErpInventory stock;
    private final TransactionTemplate transactions;

    ShopCarts(ShopCartRepository carts, ShopErpCatalog catalog, ShopErpInventory stock, TransactionTemplate transactions) {
        this.carts = carts;
        this.catalog = catalog;
        this.stock = stock;
        this.transactions = transactions;
    }

    public Cart get(long member) {
        State state = carts.read(member);
        if (state.updatedAt() == null) {
            state = transactions.execute(status -> {
                carts.lock(member);
                return carts.read(member);
            });
        }
        return view(Objects.requireNonNull(state), null, null);
    }

    public Cart put(long member, String sku, int quantity) {
        String normalized = normalized(sku);
        // 단가와 가용재고는 ERP 요청으로 확인하고 DB 잠금을 잡은 동안에는 외부 요청을 보내지 않는다.
        var offer = catalog.findSku(normalized).orElseThrow(ShopApiProblem.PRODUCT_NOT_FOUND::exception);
        var checked = new Observation(offer, stock.reservableQuantity(normalized));
        var saved = transactions.execute(status -> {
            long cart = carts.lock(member);
            var previous = carts.read(member);
            var existing = previous.items().stream()
                    .filter(item -> normalized.equalsIgnoreCase(item.sku())).findFirst();
            var proposed = new Item(normalized, quantity, offer.productName(), new BigDecimal(offer.unitPrice()));
            if (existing.filter(proposed::equals).isPresent()) {
                return previous;
            }
            if (existing.isEmpty() && previous.items().size() >= MAX_DISTINCT_SKUS) {
                throw ShopApiProblem.CART_LIMIT_EXCEEDED.exception();
            }
            carts.put(cart, proposed);
            return carts.read(member);
        });
        return view(Objects.requireNonNull(saved), normalized, checked);
    }

    public void delete(long member, String sku) {
        String normalized = normalized(sku);
        transactions.executeWithoutResult(status -> carts.remove(carts.lock(member), normalized));
    }

    private Cart view(State state, String observedSku, Observation observation) {
        return new Cart(state.items().stream()
                .map(item -> line(item, item.sku().equals(observedSku) ? observation : null)).toList(), state.updatedAt());
    }

    private Cart.Line line(Item item, Observation checked) {
        if (checked == null) {
            var offered = catalog.findSku(item.sku());
            if (offered.isEmpty()) {
                // 이전 버전의 장바구니에 표시 스냅샷이 없어도 SKU를 남겨 직접 삭제할 수 있게 한다.
                String label = item.name() == null ? item.sku() : item.name();
                String price = item.price() == null ? "0" : item.price().toPlainString();
                return new Cart.Line(item.sku(), label, item.quantity(), price, false);
            }
            checked = new Observation(offered.get(), stock.reservableQuantity(item.sku()));
        }
        return new Cart.Line(item.sku(), checked.offer().productName(), item.quantity(), checked.offer().unitPrice(),
                checked.quantity() >= item.quantity());
    }

    private static String normalized(String sku) {
        if (!SKU.matcher(sku).matches()) {
            throw ShopApiProblem.INVALID_CART_INPUT.exception();
        }
        return sku.toUpperCase(Locale.ROOT);
    }

    private record Observation(Offer offer, int quantity) {
    }
}