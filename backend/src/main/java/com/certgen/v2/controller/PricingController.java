package com.certgen.v2.controller;

import com.certgen.v2.dto.PricingConfigDto;
import com.certgen.v2.security.TenantContextHolder;
import com.certgen.v2.service.PricingService;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;
import java.util.UUID;

@RestController
@RequestMapping("/api/pricing")
public class PricingController {

    private final PricingService pricingService;

    public PricingController(PricingService pricingService) {
        this.pricingService = pricingService;
    }

    @GetMapping
    public ResponseEntity<List<PricingConfigDto>> getApplicablePricing() {
        UUID organizationId = TenantContextHolder.getTenantId();
        return ResponseEntity.ok(pricingService.getApplicablePricing(organizationId));
    }
}
