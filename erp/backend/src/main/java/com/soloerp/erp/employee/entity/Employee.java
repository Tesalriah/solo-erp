package com.soloerp.erp.employee.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;

@Entity
@Table(name = "employee")
public class Employee {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 64)
    private String code;

    @Column(nullable = false, length = 160)
    private String name;

    @Column(name = "employment_status", nullable = false, length = 32)
    private String employmentStatus;

    @Column(name = "department_id")
    private Long departmentId;

    @Column(name = "location_id")
    private Long locationId;

    protected Employee() {
    }

    public Employee(String code, String name, Long departmentId, Long locationId) {
        this.code = code;
        this.name = name;
        this.departmentId = departmentId;
        this.locationId = locationId;
        this.employmentStatus = "ACTIVE";
    }

    public Long id() {
        return id;
    }

    public String code() {
        return code;
    }

    public String name() {
        return name;
    }

    public String employmentStatus() {
        return employmentStatus;
    }

    public Long departmentId() {
        return departmentId;
    }

    public Long locationId() {
        return locationId;
    }
}
