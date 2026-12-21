package com.automation.demo.controller;

import com.automation.demo.service.PlacementService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.*;

import java.util.List;

@RestController
@RequestMapping("/api/demo/placements")
@RequiredArgsConstructor
public class PlacementController {

    private final PlacementService placementService;

    @PostMapping("/bind")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PlacementService.BindPlacementResponse> bind(
            @RequestBody PlacementService.BindPlacementRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(placementService.bind(request, authentication.getName()));
    }

    @PostMapping("/unbind")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PlacementService.BindPlacementResponse> unbind(
            @RequestBody PlacementService.UnbindPlacementRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(placementService.unbind(request, authentication.getName()));
    }

    @PostMapping("/auto-bind")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<PlacementService.AutoBindResponse> autoBind(
            @RequestBody PlacementService.AutoBindRequest request,
            Authentication authentication) {
        return ResponseEntity.ok(placementService.autoBind(request, authentication.getName()));
    }

    @GetMapping("/class/{classCode}")
    public ResponseEntity<List<PlacementService.PlacementGridSlot>> getClassGrid(@PathVariable String classCode) {
        return ResponseEntity.ok(placementService.getClassGrid(classCode));
    }
}
