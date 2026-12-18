package rw.gov.ptc.committee.controller;

import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import rw.gov.ptc.committee.dto.DelegationRequest;
import rw.gov.ptc.committee.entity.ChairDelegation;
import rw.gov.ptc.committee.service.ChairDelegationService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** The Chairperson's officer work handed to the Vice-Chairperson or the Secretary for a period. */
@RestController
@RequestMapping("/api")
public class ChairDelegationController {

    private final ChairDelegationService service;

    public ChairDelegationController(ChairDelegationService service) {
        this.service = service;
    }

    @GetMapping("/committees/{id}/delegations")
    public List<Map<String, Object>> list(@PathVariable UUID id) {
        return service.list(id);
    }

    @PostMapping("/committees/{id}/delegations")
    public ChairDelegation grant(@PathVariable UUID id, @RequestBody DelegationRequest req) {
        return service.grant(id, req);
    }

    @PostMapping("/committees/{id}/delegations/{delegationId}/revoke")
    public ChairDelegation revoke(@PathVariable UUID id, @PathVariable UUID delegationId) {
        return service.revoke(id, delegationId);
    }

    /** What the signed-in officer may do today, per committee. */
    @GetMapping("/me/officer-rights")
    public List<Map<String, Object>> myRights() {
        return service.myRights();
    }
}
