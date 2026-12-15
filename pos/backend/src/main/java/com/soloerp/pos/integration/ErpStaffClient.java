package com.soloerp.pos.integration;

import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;

@Component
public class ErpStaffClient {
    public enum Access {
        ALLOWED, DENIED, UNAVAILABLE
    }

    private final ErpClient erp;

    public ErpStaffClient(ErpClient erp) {
        this.erp = erp;
    }

    // ERP에서 직원의 재직과 매장 소속을 호출마다 확인한다. 서비스 토큰만 재사용한다.
    public Access lookup(String employeeCode, String locationId) {
        try {
            var membership = erp.get(ErpClient.STAFF_READ,
                    uri -> uri.pathSegment("api", "v1", "employees", "{employee}", "pos-access")
                            .queryParam("locationId", "{location}").build(employeeCode, locationId), Membership.class);
            if (membership == null || !employeeCode.equalsIgnoreCase(membership.employeeCode())
                    || !locationId.equalsIgnoreCase(membership.locationId())) {
                return Access.UNAVAILABLE;
            }
            return "ACTIVE".equals(membership.employmentStatus()) ? Access.ALLOWED : Access.DENIED;
        } catch (RestClientResponseException denied) {
            return HttpStatus.FORBIDDEN.equals(denied.getStatusCode()) || HttpStatus.NOT_FOUND.equals(denied.getStatusCode())
                    ? Access.DENIED : Access.UNAVAILABLE;
        } catch (RestClientException unavailable) {
            return Access.UNAVAILABLE;
        }
    }

    private record Membership(String employeeCode, String employmentStatus, String locationId) {
    }
}
