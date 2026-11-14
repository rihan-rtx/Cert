package com.certgen.v2.controller;

import com.certgen.v2.dto.CreditPackageDto;
import com.certgen.v2.service.CreditPackageService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/credit-packages")
public class CreditPackageController {

    private final CreditPackageService creditPackageService;

    public CreditPackageController(CreditPackageService creditPackageService) {
        this.creditPackageService = creditPackageService;
    }

    @GetMapping
    public ResponseEntity<List<CreditPackageDto>> getActivePackages() {
        return ResponseEntity.ok(creditPackageService.getActivePackages());
    }
}
