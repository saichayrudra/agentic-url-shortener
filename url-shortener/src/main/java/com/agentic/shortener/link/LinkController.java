package com.agentic.shortener.link;

import com.agentic.shortener.web.AdminKeyGuard;
import jakarta.validation.Valid;
import java.net.URI;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/links")
public class LinkController {

    private final LinkService service;
    private final AdminKeyGuard adminKeyGuard;

    public LinkController(LinkService service, AdminKeyGuard adminKeyGuard) {
        this.service = service;
        this.adminKeyGuard = adminKeyGuard;
    }

    @PostMapping
    public ResponseEntity<LinkResponse> create(@Valid @RequestBody CreateLinkRequest request) {
        LinkResponse created = service.create(request);
        return ResponseEntity.created(URI.create("/api/v1/links/" + created.code())).body(created);
    }

    @GetMapping("/{code}")
    public LinkResponse get(@PathVariable String code) {
        return service.get(code);
    }

    @DeleteMapping("/{code}")
    public ResponseEntity<Void> deactivate(@PathVariable String code,
            @RequestHeader(name = AdminKeyGuard.HEADER, required = false) String adminKey) {
        adminKeyGuard.require(adminKey);
        service.deactivate(code);
        return ResponseEntity.noContent().build();
    }
}
