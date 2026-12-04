package com.soloerp.erp.employee.service;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationRunner;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;

@Configuration(proxyBeanMethods = false)
@Profile("local-employee-bootstrap & !prod")
class LocalAdministratorSetup {

    // 로컬 초기화 프로필을 지정했을 때만 최초 관리자 발급을 실행한다.
    @Bean
    ApplicationRunner initialAdministrator(EmployeeAdministration employees,
                                           @Value("${ERP_BOOTSTRAP_LOGIN_ID}") String loginId,
                                           @Value("${ERP_BOOTSTRAP_PASSWORD}") String password) {
        return args -> employees.prepareInitialAdmin(loginId, password);
    }
}
