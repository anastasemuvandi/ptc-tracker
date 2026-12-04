package rw.gov.ptc.contract.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import rw.gov.ptc.contract.dto.FinancingAgencyRequest;
import rw.gov.ptc.contract.entity.FinancingAgency;
import rw.gov.ptc.contract.service.FinancingAgencyService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

@RestController
@RequestMapping("/api/financing-agencies")
public class FinancingAgencyController {

    private final FinancingAgencyService agencies;

    public FinancingAgencyController(FinancingAgencyService agencies) {
        this.agencies = agencies;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return agencies.list();
    }

    @PostMapping
    public FinancingAgency create(@RequestBody FinancingAgencyRequest req) {
        return agencies.create(req);
    }

    @PutMapping("/{id}")
    public FinancingAgency update(@PathVariable UUID id, @RequestBody FinancingAgencyRequest req) {
        return agencies.update(id, req);
    }
}
