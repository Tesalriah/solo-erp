package com.soloerp.erp.catalog.controller;

import com.soloerp.erp.catalog.repository.CatalogRepository.ReferenceKind;
import com.soloerp.erp.catalog.service.CatalogAdministration;

import org.springframework.http.MediaType;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping(path = "/api/v1/admin/suppliers", produces = MediaType.APPLICATION_JSON_VALUE)
public class SupplierController extends CatalogReferenceController {
    SupplierController(CatalogAdministration catalog) {
        super(catalog, ReferenceKind.SUPPLIER);
    }
}
