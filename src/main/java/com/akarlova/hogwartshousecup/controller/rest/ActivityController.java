package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.ActivityService.Details;
import com.akarlova.hogwartshousecup.service.ActivityService.Result;
import com.akarlova.hogwartshousecup.service.ActivityService.Summary;
import com.akarlova.hogwartshousecup.service.ActivityService.View;
import com.akarlova.hogwartshousecup.service.ActivityService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.net.URI;
import java.util.List;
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
@RequestMapping("/api")
@Tag(name = "Activities")
class ActivityController {

    private final ActivityService activities;

    ActivityController(ActivityService activities) {
        this.activities = activities;
    }

    record Creation(@NotNull @Valid Details details, List<@NotNull @Positive Long> houseIds,
                    List<@NotNull @Positive Long> professorIds) {
    }

    record TieBreaker(@NotNull @Valid Details details, List<@NotNull @Positive Long> professorIds) {
    }

    record Participants(@NotEmpty List<@NotNull @Positive Long> houseIds) {
    }

    record Assignments(@NotNull List<@NotNull @Positive Long> professorIds) {
    }

    record Score(@NotNull @Positive Long houseId, @NotNull @PositiveOrZero Integer points) {
    }

    record Results(@NotEmpty List<@NotNull @Valid Score> scores, @Size(max = 1000) String comment) {
    }

    @GetMapping("/competitions/{competitionId}/activities")
    @Operation(summary = "List competition activities")
    List<Summary> list(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long competitionId) {
        return activities.list(actor.actorId(), competitionId);
    }

    @PostMapping("/competitions/{competitionId}/activities")
    @Operation(summary = "Create a planned activity")
    ResponseEntity<View> create(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long competitionId,
            @Valid @RequestBody Creation input) {
        return created(activities.create(actor.actorId(), competitionId, input.details(), input.houseIds(), input.professorIds()));
    }

    @PostMapping("/competitions/{competitionId}/tie-breakers")
    @Operation(summary = "Create a tie-breaker for tied leaders")
    ResponseEntity<View> tieBreaker(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long competitionId,
            @Valid @RequestBody TieBreaker input) {
        return created(activities.createTieBreaker(actor.actorId(), competitionId, input.details(), input.professorIds()));
    }

    @GetMapping("/activities/{id}")
    @Operation(summary = "Read activity and assignments")
    View read(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId) {
        return activities.read(actor.actorId(), competitionId, id);
    }

    @PutMapping("/activities/{id}")
    @Operation(summary = "Edit a planned activity")
    View update(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId,
            @Valid @RequestBody Details input) {
        return activities.update(actor.actorId(), competitionId, id, input);
    }

    @DeleteMapping("/activities/{id}")
    @Operation(summary = "Delete an eligible activity")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId) {
        activities.delete(actor.actorId(), competitionId, id);
    }

    @PutMapping("/activities/{id}/participants")
    @Operation(summary = "Replace activity participants")
    View participants(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId,
            @Valid @RequestBody Participants input) {
        return activities.assignHouses(actor.actorId(), competitionId, id, input.houseIds());
    }

    @PutMapping("/activities/{id}/professors")
    @Operation(summary = "Replace professor assignments")
    View professors(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId,
            @Valid @RequestBody Assignments input) {
        return activities.assignProfessors(actor.actorId(), competitionId, id, input.professorIds());
    }

    @PostMapping("/activities/{id}/start")
    @Operation(summary = "Start an activity")
    View start(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId) {
        return activities.start(actor.actorId(), competitionId, id);
    }

    @PostMapping("/activities/{id}/results")
    @Operation(summary = "Submit all participant scores atomically")
    View submit(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId,
            @Valid @RequestBody Results input) {
        var results = input.scores().stream().map(score -> new Result(score.houseId(), score.points())).toList();
        return activities.submit(actor.actorId(), competitionId, id, results, input.comment());
    }

    private static ResponseEntity<View> created(View view) {
        var activity = view.activity();
        return ResponseEntity.created(URI.create("/api/activities/" + activity.id()
                + "?competitionId=" + activity.competitionId())).body(view);
    }

}
