package com.soloerp.erp.auth;

import java.io.Serializable;
import java.util.List;

public record StaffSession(String employeeId, String displayName, List<String> roles, List<String> locationIds)
        implements Serializable {
}
