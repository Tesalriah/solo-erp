package com.soloerp.pos.sales.service;

import java.util.List;
import java.util.stream.Collectors;

import com.soloerp.pos.sales.dto.PosSale;
import com.soloerp.pos.sales.dto.PosSaleSearch;
import com.soloerp.pos.sales.repository.PosSaleRepository;
import com.soloerp.pos.sales.repository.PosSaleRepository.LineRow;
import com.soloerp.pos.sales.repository.PosSaleRepository.SaleRow;
import com.soloerp.pos.web.PosApiProblem;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
@Transactional(readOnly = true)
public class PosSales {
    private final PosSaleRepository sales;

    PosSales(PosSaleRepository sales) {
        this.sales = sales;
    }

    public PosSale.Page list(long storeId, PosSaleSearch search) {
        var rows = sales.list(storeId, search);
        var page = rows.stream().limit(search.size()).toList();
        var lines = sales.lines(storeId, page.stream().map(SaleRow::id).toList()).stream()
                .collect(Collectors.groupingBy(LineRow::saleId, Collectors.mapping(LineRow::line, Collectors.toList())));
        var items = page.stream().map(sale -> sale.withLines(lines.getOrDefault(sale.id(), List.of()))).toList();
        return new PosSale.Page(items, search.page(), search.size(), rows.size() > search.size());
    }

    // 매장 내 판매가 없으면 타 매장 판매와 같은 404를 반환한다.
    public PosSale detail(long storeId, String saleId) {
        var sale = sales.detail(storeId, identifier(saleId)).orElseThrow(PosApiProblem.SALE_NOT_FOUND::exception);
        return sale.withLines(sales.lines(storeId, List.of(sale.id())).stream().map(LineRow::line).toList());
    }

    private static long identifier(String saleId) {
        if (!saleId.matches("[1-9][0-9]{0,18}")) {
            throw PosApiProblem.SALE_NOT_FOUND.exception();
        }
        try {
            return Long.parseLong(saleId);
        } catch (NumberFormatException invalid) {
            throw PosApiProblem.SALE_NOT_FOUND.exception();
        }
    }
}
