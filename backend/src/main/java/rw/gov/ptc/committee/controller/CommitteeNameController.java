package rw.gov.ptc.committee.controller;

import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import rw.gov.ptc.committee.dto.CommitteeNameInput;
import rw.gov.ptc.committee.entity.CommitteeName;
import rw.gov.ptc.committee.service.CommitteeNameService;

import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Committee names (Settings): the CBM adds, corrects and removes unused ones. */
@RestController
@RequestMapping("/api/committee-names")
public class CommitteeNameController {

    private final CommitteeNameService service;

    public CommitteeNameController(CommitteeNameService service) {
        this.service = service;
    }

    @GetMapping
    public List<Map<String, Object>> list() {
        return service.list();
    }

    @PostMapping
    public CommitteeName create(@RequestBody CommitteeNameInput in) {
        return service.create(in);
    }

    @PutMapping("/{id}")
    public CommitteeName rename(@PathVariable UUID id, @RequestBody CommitteeNameInput in) {
        return service.rename(id, in);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@PathVariable UUID id) {
        service.delete(id);
        return ResponseEntity.noContent().build();
    }
}
