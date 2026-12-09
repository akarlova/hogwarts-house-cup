package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.PublishedResults;
import com.akarlova.hogwartshousecup.service.PublishedResults.HouseStatistics;
import com.akarlova.hogwartshousecup.service.PublishedResults.Revision;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api")
@Tag(name = "Published results")
class PublishedResultsController {

    private final PublishedResults published;

    PublishedResultsController(PublishedResults published) {
        this.published = published;
    }

    @GetMapping("/competitions/{id}/results")
    @Operation(summary = "Read the latest published revision")
    Revision latest(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable @Positive long id) {
        return published.read(actor.actorId(), id, null);
    }

    @GetMapping("/competitions/{id}/results/revisions/{revision}")
    @Operation(summary = "Read an immutable published revision")
    Revision revision(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable @Positive long id,
                      @PathVariable @Positive long revision) {
        return published.read(actor.actorId(), id, revision);
    }

    @GetMapping("/competitions/{id}/results/revisions")
    @Operation(summary = "List published revisions in descending order")
    List<Revision> history(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable @Positive long id,
                           @RequestParam(required = false) @Positive Long beforeRevision,
                           @RequestParam(defaultValue = "20") @Min(1) @Max(100) int limit) {
        return published.readHistory(actor.actorId(), id, beforeRevision, limit);
    }

    @GetMapping("/statistics/houses")
    @Operation(summary = "Read house statistics from the latest published revision of each competition")
    List<HouseStatistics> statistics(@AuthenticationPrincipal AccountPrincipal actor) {
        return published.houseStatistics(actor.actorId());
    }
}
