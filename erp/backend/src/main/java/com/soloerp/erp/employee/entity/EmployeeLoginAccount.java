package com.soloerp.erp.employee.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "user_account")
public class EmployeeLoginAccount {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(name = "employee_id", nullable = false)
    private Long employeeId;

    @Column(name = "login_id", nullable = false, length = 160)
    private String loginId;

    @Column(name = "password_hash", nullable = false, length = 255)
    private String passwordHash;

    @Column(nullable = false)
    private boolean active;

    protected EmployeeLoginAccount() {
    }

    public EmployeeLoginAccount(long employeeId, String loginId, String passwordHash) {
        this.employeeId = employeeId;
        this.loginId = loginId;
        this.passwordHash = passwordHash;
        this.active = true;
    }
}
