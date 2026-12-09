package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.entity.PointTransactionType;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.ScoringService.AuditEntry;
import com.akarlova.hogwartshousecup.service.ScoringService.PointView;
import com.akarlova.hogwartshousecup.service.ScoringService.StandaloneRequest;
import com.akarlova.hogwartshousecup.service.ScoringService.StandaloneResult;
import com.akarlova.hogwartshousecup.service.ScoringService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.media.Schema;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@Tag(name = "Scoring")
class ScoringController {

    private final ScoringService scoring;

    ScoringController(ScoringService scoring) {
        this.scoring = scoring;
    }

    enum AdjustmentType {
        BONUS, PENALTY, HEADMASTER_BONUS
    }

    record Adjustment(@NotNull @Positive Long competitionId, @NotNull @Positive Long houseId,
                      @NotNull AdjustmentType type, @NotNull @Positive Long points,
                      @NotBlank @Size(max = 1000) @Schema(example = "Outstanding teamwork") String reason,
                      @NotBlank @Size(max = 128) @Schema(example = "demo-bonus-001") String requestId) {
    }

    record Correction(@NotNull Long signedPoints, @NotBlank @Size(max = 1000) String reason) {
    }

    private static final Set<String> HISTORY_SORT = Set.of("id", "createdAt", "deltaPoints", "type");

    @GetMapping("/point-transactions")
    @Operation(summary = "List competition point transactions")
    ApiPage<PointView> history(@AuthenticationPrincipal AccountPrincipal actor,
            @RequestParam @Positive long competitionId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "id,desc") String sort) {
        return ApiPage.from(scoring.history(actor.actorId(), competitionId, ApiPage.request(page, size, sort, HISTORY_SORT)));
    }

    @GetMapping("/competitions/{competitionId}/houses/{houseId}/point-transactions")
    @Operation(summary = "List point transactions for one house")
    ApiPage<PointView> houseHistory(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long competitionId,
            @PathVariable @Positive long houseId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "id,desc") String sort) {
        return ApiPage.from(scoring.houseHistory(actor.actorId(), competitionId, houseId, ApiPage.request(page, size, sort, HISTORY_SORT)));
    }

    @GetMapping("/competitions/{competitionId}/audit")
    @Operation(summary = "List administrative scoring audit entries")
    ApiPage<AuditEntry> audit(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long competitionId,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "id,desc") String sort) {
        return ApiPage.from(scoring.auditHistory(actor.actorId(), competitionId, ApiPage.request(page, size, sort,
                Set.of("id", "occurredAt", "action"))));
    }

    @GetMapping("/point-transactions/{id}")
    @Operation(summary = "Read a point transaction")
    PointView read(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId) {
        return scoring.read(actor.actorId(), competitionId, id);
    }

    @PostMapping("/point-transactions")
    @Operation(summary = "Record a bonus or penalty using an idempotency key")
    ResponseEntity<StandaloneResult> record(@AuthenticationPrincipal AccountPrincipal actor,
            @Valid @RequestBody Adjustment input) {
        long signedPoints = input.type() == AdjustmentType.PENALTY ? -input.points() : input.points();
        var result = scoring.recordStandalone(actor.actorId(), input.competitionId(), new StandaloneRequest(input.houseId(),
                PointTransactionType.valueOf(input.type().name()), signedPoints, input.reason(), input.requestId()));
        if (result.replayed()) {
            return ResponseEntity.ok(result);
        }
        return ResponseEntity.created(URI.create("/api/point-transactions/" + result.originallyAccepted().operationId()
                + "?competitionId=" + input.competitionId())).body(result);
    }

    @PutMapping("/point-transactions/{id}")
    @Operation(summary = "Correct an eligible point transaction")
    PointView correct(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId,
            @Valid @RequestBody Correction input) {
        return scoring.correct(actor.actorId(), competitionId, id, input.signedPoints(), input.reason());
    }

    @DeleteMapping("/point-transactions/{id}")
    @Operation(summary = "Cancel an eligible point transaction with an audit reason")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void cancel(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @RequestParam @Positive long competitionId,
            @RequestHeader("X-Reason") @NotBlank @Size(max = 1000) String reason) {
        scoring.cancel(actor.actorId(), competitionId, id, reason);
    }

}
