package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.CompetitionScores;
import com.akarlova.hogwartshousecup.service.CompetitionService.Details;
import com.akarlova.hogwartshousecup.service.CompetitionService.Presentation;
import com.akarlova.hogwartshousecup.service.CompetitionService.View;
import com.akarlova.hogwartshousecup.service.CompetitionService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/competitions")
@Tag(name = "Competitions")
class CompetitionController {

    private final CompetitionService competitions;

    private final CompetitionScores scores;

    CompetitionController(CompetitionService competitions, CompetitionScores scores) {
        this.competitions = competitions;
        this.scores = scores;
    }

    record SettingsUpdate(@NotNull Boolean soundEnabled, @NotNull Boolean ceremonyMusicEnabled,
                          @Size(max = 100) String gryffindorTeamLabel, @Size(max = 100) String slytherinTeamLabel,
                          @Size(max = 100) String ravenclawTeamLabel, @Size(max = 100) String hufflepuffTeamLabel) {
    }

    @GetMapping
    @Operation(summary = "List competitions")
    ApiPage<View> list(@AuthenticationPrincipal AccountPrincipal actor,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "id,desc") String sort) {
        return ApiPage.from(competitions.list(actor.actorId(), ApiPage.request(page, size, sort,
                Set.of("id", "name", "gameDate", "status"))));
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read competition details")
    View read(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return competitions.read(actor.actorId(), id);
    }

    @PostMapping
    @Operation(summary = "Create a competition with settings")
    ResponseEntity<View> create(@AuthenticationPrincipal AccountPrincipal actor,
            @Valid @RequestBody Details input) {
        var created = competitions.create(actor.actorId(), input);
        return ResponseEntity.created(URI.create("/api/competitions/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Edit a draft competition")
    View update(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody Details input) {
        return competitions.update(actor.actorId(), id, input);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete an eligible draft and its settings")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        competitions.delete(actor.actorId(), id);
    }

    @GetMapping("/{id}/settings")
    @Operation(summary = "Read competition settings")
    Presentation settings(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return competitions.readSettings(actor.actorId(), id);
    }

    @PutMapping("/{id}/settings")
    @Operation(summary = "Update draft competition settings")
    Presentation updateSettings(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody SettingsUpdate input) {
        return competitions.updateSettings(actor.actorId(), id, new Presentation(input.soundEnabled(), input.ceremonyMusicEnabled(),
                input.gryffindorTeamLabel(), input.slytherinTeamLabel(), input.ravenclawTeamLabel(), input.hufflepuffTeamLabel()));
    }

    @PostMapping("/{id}/start")
    @Operation(summary = "Start a competition")
    View start(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return competitions.start(actor.actorId(), id);
    }

    @GetMapping("/{id}/scores")
    @Operation(summary = "Read current house totals")
    List<CompetitionScores.HouseScore> scores(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return scores.read(actor.actorId(), id);
    }

}
