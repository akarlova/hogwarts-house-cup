package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.service.DashboardService.EventBatch;
import com.akarlova.hogwartshousecup.service.DashboardService.Snapshot;
import com.akarlova.hogwartshousecup.service.DashboardService;
import com.akarlova.hogwartshousecup.service.PublishedResults;
import com.akarlova.hogwartshousecup.service.ServiceException;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@RestController
@RequestMapping("/api/display")
@Tag(name = "Public display")
class DisplayController {

    private final DashboardService dashboard;

    private final PublishedResults published;

    DisplayController(DashboardService dashboard, PublishedResults published) {
        this.dashboard = dashboard;
        this.published = published;
    }

    @GetMapping("/state")
    @Operation(summary = "Discover the current competition or read a consistent snapshot")
    ResponseEntity<Snapshot> state(@RequestParam(required = false) @Positive Long competitionId) {
        if (competitionId != null) {
            return ResponseEntity.ok(dashboard.snapshot(competitionId));
        }
        return dashboard.currentSnapshot().map(ResponseEntity::ok).orElseGet(() -> ResponseEntity.noContent().build());
    }

    @GetMapping("/events")
    @Operation(summary = "Read ordered display events after a cursor")
    EventBatch events(@RequestParam @Positive long competitionId,
            @RequestParam @PositiveOrZero long after,
            @RequestParam(defaultValue = "100") @Min(1) @Max(100) int limit) {
        return dashboard.eventsAfter(competitionId, after, limit);
    }

    @GetMapping("/result")
    @Operation(summary = "Read the latest public result for a competition")
    PublishedResults.Revision result(@RequestParam @Positive long competitionId) {
        return published.latest(competitionId).orElseThrow(() -> new ServiceException(NOT_FOUND, "Published result not found"));
    }

}
