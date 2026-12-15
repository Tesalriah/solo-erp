package com.soloerp.pos.auth.service;

import com.soloerp.pos.auth.repository.PosAccountRepository;
import com.soloerp.pos.auth.repository.PosAccountRepository.StoreScope;
import com.soloerp.pos.integration.ErpStaffClient;
import com.soloerp.pos.web.PosApiProblem;

import org.springframework.stereotype.Service;

@Service
public class PosStoreAccess {
    private final PosAccountRepository accounts;
    private final ErpStaffClient erp;

    PosStoreAccess(PosAccountRepository accounts, ErpStaffClient erp) {
        this.accounts = accounts;
        this.erp = erp;
    }

    // 현재 로컬 매핑과 ERP의 재직·소속을 모두 통과해야 매장 업무를 허용한다.
    public void verify(StoreScope scope) {
        if (!accounts.isCurrent(scope)) {
            throw PosApiProblem.FORBIDDEN.exception();
        }
        switch (erp.lookup(scope.erpEmployeeCode(), scope.erpLocationCode())) {
            case ALLOWED -> { }
            case DENIED -> throw PosApiProblem.FORBIDDEN.exception();
            case UNAVAILABLE -> throw PosApiProblem.ERP_UNAVAILABLE.exception();
        }
    }
}
