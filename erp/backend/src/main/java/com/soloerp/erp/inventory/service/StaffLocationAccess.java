package com.soloerp.erp.inventory.service;

import com.soloerp.erp.inventory.repository.StaffInventoryRepository;
import com.soloerp.erp.inventory.repository.StaffInventoryRepository.Assignment;

import org.springframework.security.access.AccessDeniedException;
import org.springframework.stereotype.Service;

@Service
public class StaffLocationAccess {
    private final StaffInventoryRepository inventory;

    StaffLocationAccess(StaffInventoryRepository inventory) {
        this.inventory = inventory;
    }

    // 현재 소속과 권한을 다시 확인하고 쿼리에 사용해야 하는 내부 장소 ID를 제공한다.
    public Assignment require(String employeeId, String requestedLocation, String... permissions) {
        return require(employeeId, requestedLocation, permissions.length, permissions);
    }

    // 같은 조회의 대체 업무 권한을 검사할 때 다른 도메인 권한을 부여하지 않는다.
    public Assignment requireAny(String employeeId, String requestedLocation, String... permissions) {
        return require(employeeId, requestedLocation, 1, permissions);
    }

    private Assignment require(String employeeId, String requestedLocation, int minimum, String... permissions) {
        var assignment = inventory.assignment(Long.parseLong(employeeId), minimum, permissions)
                .orElseThrow(() -> new AccessDeniedException("담당 장소의 업무 권한이 필요합니다."));
        if (requestedLocation != null && !assignment.code().equalsIgnoreCase(requestedLocation)) {
            throw new AccessDeniedException("담당 장소의 재고만 조회할 수 있습니다.");
        }
        return assignment;
    }
}
