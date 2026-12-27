package com.soloerp.pos.sales.service;

import java.math.BigDecimal;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import java.util.Optional;

import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import com.soloerp.pos.catalog.dto.PosCatalogResponse.Product;
import com.soloerp.pos.catalog.dto.PosCatalogResponse.Sku;
import com.soloerp.pos.catalog.dto.PosCatalogSearch;
import com.soloerp.pos.catalog.service.PosCatalog;
import com.soloerp.pos.integration.ErpReservationClient;
import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleCreate;
import com.soloerp.pos.sales.dto.PosSaleCreate.Item;
import com.soloerp.pos.sales.repository.PosSaleCreationRepository;
import com.soloerp.pos.sales.repository.PosSaleCreationRepository.Command;
import com.soloerp.pos.web.PosApiProblem;

import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

import tools.jackson.databind.ObjectMapper;

@Service
public class PosSaleCreation {
    private static final BigDecimal MAX_MONEY = new BigDecimal("999999999999999");

    private final PosSaleCreationRepository commands;
    private final PosSales sales;
    private final PosCatalog catalog;
    private final ErpReservationClient erp;
    private final TransactionTemplate transactions;
    private final ObjectMapper json;

    PosSaleCreation(PosSaleCreationRepository commands, PosSales sales, PosCatalog catalog,
                    ErpReservationClient erp, TransactionTemplate transactions, ObjectMapper json) {
        this.commands = commands;
        this.sales = sales;
        this.catalog = catalog;
        this.erp = erp;
        this.transactions = transactions;
        this.json = json;
    }

    public List<String> activeTerminals(StoreScope store) {
        return commands.activeTerminalCodes(store.storeId());
    }

    public PosSale create(StoreScope store, String key, PosSaleCreate request) {
        String hash = hash(request);
        var command = existing(store, key, request, hash).orElseGet(() -> start(store, key, request, hash));
        if (command.reservationId() == null) {
            // 외부 ERP 예약 호출 동안 POS DB의 로컬 트랜잭션을 유지하지 않는다.
            String reservation = erp.reserve(command.saleId(), request.clientSaleId(), command.locationCode(),
                    request.items());
            transactions.executeWithoutResult(status -> commands.confirm(command, reservation));
            return original(sales.detail(store.storeId(), Long.toString(command.saleId())));
        }
        var current = sales.detail(store.storeId(), Long.toString(command.saleId()));
        return command.replay() ? original(current) : current;
    }

    private Command start(StoreScope store, String key, PosSaleCreate request, String hash) {
        commands.terminal(store.storeId(), request.terminalId());
        var lines = prices(request.items());
        try {
            return Objects.requireNonNull(transactions.execute(status -> commands.insert(store, request, key, hash, lines)));
        } catch (DuplicateKeyException duplicate) {
            return existing(store, key, request, hash).orElseThrow(PosApiProblem.SALE_CONFLICT::exception);
        }
    }

    private Optional<Command> existing(StoreScope store, String key, PosSaleCreate request, String hash) {
        var currentKey = commands.byKey(store.storeId(), key);
        if (currentKey.isPresent()) {
            return currentKey.map(command -> verify(store, hash, command));
        }
        var currentSale = commands.byTransaction(request.clientSaleId()).map(command -> verify(store, hash, command));
        if (currentSale.isPresent()) {
            try {
                commands.register(key, currentSale.get());
            } catch (DuplicateKeyException duplicate) {
                var winner = commands.byKey(store.storeId(), key).orElseThrow(PosApiProblem.SALE_CONFLICT::exception);
                return Optional.of(verify(store, hash, winner));
            }
        }
        return currentSale;
    }

    private static Command verify(StoreScope store, String hash, Command command) {
        if (store.storeId() != command.storeId() || !hash.equals(command.hash())) {
            throw PosApiProblem.SALE_CONFLICT.exception();
        }
        if (!store.erpLocationCode().equalsIgnoreCase(command.locationCode())) {
            throw PosApiProblem.FORBIDDEN.exception();
        }
        return command;
    }

    // ERP 판매 기준가로 품목의 스냅샷을 만든다. 결제액은 현재 POS 금액 컬럼의 범위를 확인한다.
    private List<PosSale.Line> prices(List<Item> items) {
        var lines = new ArrayList<PosSale.Line>();
        var total = BigDecimal.ZERO;
        for (var item : items) {
            var match = findSku(item.skuId());
            var unit = new BigDecimal(match.sku().basePrice());
            var amount = unit.multiply(BigDecimal.valueOf(item.quantity()));
            total = total.add(amount);
            if (unit.signum() < 0 || unit.scale() != 0 || total.compareTo(MAX_MONEY) > 0) {
                throw PosApiProblem.INVALID_REQUEST.exception();
            }
            lines.add(new PosSale.Line("LINE-" + (lines.size() + 1), match.sku().skuId(), match.product().name(),
                    item.quantity(), unit.toPlainString(), "0", amount.toPlainString()));
        }
        return lines;
    }

    private PricedSku findSku(String skuId) {
        int page = 0;
        PosSaleCreation.PricedSku match = null;
        boolean hasNext;
        do {
            var result = catalog.products(new PosCatalogSearch(skuId, null, page++, 100));
            for (var product : result.items()) {
                match = product.skus().stream().filter(sku -> skuId.equalsIgnoreCase(sku.skuId()))
                        .findFirst().map(sku -> new PricedSku(product, sku)).orElse(null);
                if (match != null) {
                    return match;
                }
            }
            hasNext = result.hasNext();
        } while (hasNext);
        throw PosApiProblem.RESERVATION_REJECTED.exception();
    }

    private String hash(PosSaleCreate request) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(json.writeValueAsBytes(request)));
        } catch (NoSuchAlgorithmException unavailable) {
            throw new IllegalStateException("판매 요청 해시를 계산하지 못했습니다.", unavailable);
        }
    }

    private static PosSale original(PosSale sale) {
        return new PosSale(sale.saleId(), sale.clientSaleId(), sale.storeId(), "PENDING_PAYMENT", "PENDING",
                null, sale.items());
    }

    private record PricedSku(Product product, Sku sku) {
    }
}
