package com.soloerp.erp.returns.service;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Locale;
import java.util.function.Function;
import java.util.stream.Collectors;

import com.soloerp.erp.catalog.dto.CatalogInput;
import com.soloerp.erp.catalog.dto.CatalogInput.Search;
import com.soloerp.erp.catalog.dto.CatalogResponse.Page;
import com.soloerp.erp.idempotency.repository.OperationMemos;
import com.soloerp.erp.integrationauth.security.ChannelAccess;
import com.soloerp.erp.inventory.service.InventoryWrites;
import com.soloerp.erp.returns.dto.IntegratedReturn;
import com.soloerp.erp.returns.dto.ReturnRequest;
import com.soloerp.erp.returns.repository.ReturnRepository;
import com.soloerp.erp.returns.repository.ReturnRepository.Sale;
import com.soloerp.erp.web.ApiProblem;

import org.springframework.http.HttpStatus;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import tools.jackson.databind.ObjectMapper;

@Service
public class ChannelReturns {
    private static final String CREATE = "RETURN_CREATE";
    private final ReturnRepository returns;
    private final OperationMemos memos;
    private final InventoryWrites writes;
    private final ObjectMapper json;

    ChannelReturns(ReturnRepository returns, OperationMemos memos, InventoryWrites writes, ObjectMapper json) {
        this.returns = returns;
        this.memos = memos;
        this.writes = writes;
        this.json = json;
    }

    public IntegratedReturn create(Jwt client, String key, ReturnRequest request) {
        var source = ChannelAccess.requireSalesChannel(client);
        var idempotency = InventoryWrites.key(key);
        return writes.transact(() -> register(client, source, idempotency, request));
    }

    private IntegratedReturn register(Jwt client, String source, String key, ReturnRequest input) {
        var sale = returns.lockSale(source, input.externalTransactionId()).orElseThrow(ChannelReturns::missing);
        ChannelAccess.requireLocation(client, sale.location());
        var request = new ReturnRequest(input.externalReturnId(), sale.externalTransactionId(), input.requestedAt(),
                input.items());
        String hash = writes.hash(request);
        var memo = memos.lockMemo(source, CREATE, key, hash);
        InventoryWrites.verifyHash(hash, memo.hash());
        if (memo.result() != null) {
            return json.readValue(memo.result(), IntegratedReturn.class);
        }
        var previous = returns.byExternal(source, request.externalReturnId());
        if (previous.isPresent()) {
            var result = returns.detail(previous.get());
            InventoryWrites.verifyHash(hash, writes.hash(result.original()));
            return remember(source, key, result);
        }
        checkWindow(sale, request.requestedAt());
        var quantities = returns.quantities(sale.id()).stream()
                .collect(Collectors.toMap(line -> line.externalItemId().toUpperCase(Locale.ROOT), Function.identity()));
        for (var item : request.items()) {
            var original = quantities.get(item.externalItemId());
            if (original == null || original.committed() + item.quantity() > original.quantity()) {
                throw new ApiProblem(HttpStatus.CONFLICT, "QUANTITY_LIMIT_EXCEEDED",
                        "원판매에서 반품 가능한 품목과 수량을 확인해 주세요.");
            }
        }
        long id = returns.add(sale, source, request);
        for (var item : request.items()) {
            returns.addLine(id, quantities.get(item.externalItemId()).id(), item.quantity());
        }
        return remember(source, key, returns.byExternal(source, request.externalReturnId()).map(returns::detail).orElseThrow());
    }

    private IntegratedReturn remember(String source, String key, IntegratedReturn result) {
        memos.complete(source, CREATE, key, 201, json.writeValueAsString(result));
        return result;
    }

    private static void checkWindow(Sale sale, Instant received) {
        if (sale.eligibleAt() == null || received.isBefore(sale.eligibleAt()) || received.isAfter(Instant.now())) {
            throw new ApiProblem(HttpStatus.CONFLICT, "STATE_CONFLICT", "판매 완료 또는 출고 후 접수한 반품만 처리할 수 있습니다.");
        }
        if (received.isAfter(sale.eligibleAt().plus(7, ChronoUnit.DAYS))) {
            throw new ApiProblem(HttpStatus.CONFLICT, "RETURN_WINDOW_EXPIRED", "반품 접수 가능 기간 7일이 지났습니다.");
        }
    }

    @Transactional(readOnly = true)
    public Page<IntegratedReturn> list(Jwt client, String externalId, Search page) {
        var source = ChannelAccess.requireSalesChannel(client);
        if (externalId == null) {
            throw new ApiProblem(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "externalReturnId를 입력해 주세요.");
        }
        var reference = CatalogInput.code(externalId, "externalReturnId");
        var locations = locations(client);
        var items = page.page() > 0 ? List.<IntegratedReturn>of()
                : returns.byExternal(source, reference)
                        .filter(row -> locations.stream().anyMatch(row.location()::equalsIgnoreCase))
                        .map(returns::detail).stream().toList();
        return new Page<>(items, page.page(), page.size(), false);
    }

    @Transactional(readOnly = true)
    public IntegratedReturn detail(Jwt client, String reference) {
        var source = ChannelAccess.requireSalesChannel(client);
        var locations = locations(client);
        if (locations.isEmpty()) {
            throw missing();
        }
        return returns.byId(source, locations, identifier(reference)).map(returns::detail).orElseThrow(ChannelReturns::missing);
    }

    private static List<String> locations(Jwt client) {
        var locations = client.getClaimAsStringList("locations");
        return locations == null ? List.of() : locations;
    }

    public static long identifier(String reference) {
        if (!reference.matches("RET-[1-9][0-9]{0,18}")) {
            throw missing();
        }
        try {
            return Long.parseLong(reference.substring(4));
        } catch (NumberFormatException invalid) {
            throw missing();
        }
    }

    private static ApiProblem missing() {
        return new ApiProblem(HttpStatus.NOT_FOUND, "NOT_FOUND", "접근할 수 있는 원판매 또는 반품을 찾을 수 없습니다.");
    }
}
