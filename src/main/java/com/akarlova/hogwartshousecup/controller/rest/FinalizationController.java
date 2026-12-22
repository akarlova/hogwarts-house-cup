package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.service.PublishedResults.CeremonyLanguage;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.FinalizationService.EqualizationPreview;
import com.akarlova.hogwartshousecup.service.FinalizationService.EqualizationResult;
import com.akarlova.hogwartshousecup.service.FinalizationService.FinishResult;
import com.akarlova.hogwartshousecup.service.FinalizationService.ResultPreview;
import com.akarlova.hogwartshousecup.service.FinalizationService;
import com.akarlova.hogwartshousecup.service.PublishedResults.Revision;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/competitions/{id}")
@Tag(name = "Finalization")
class FinalizationController {

    private final FinalizationService finalization;

    FinalizationController(FinalizationService finalization) {
        this.finalization = finalization;
    }

    record Finish(@NotNull Boolean acknowledgeUnfinished) {
    }

    record Equalize(@NotNull @PositiveOrZero Long previewSequence, @NotBlank @Size(max = 1000) String reason) {
    }

    record Reveal(@NotNull @PositiveOrZero Long previewSequence, CeremonyLanguage ceremonyLanguage) {
    }

    record Reopen(@NotBlank @Size(max = 1000) String reason) {
    }

    @PostMapping("/finish-scoring")
    @Operation(summary = "Finish ordinary scoring")
    FinishResult finish(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody Finish input) {
        return finalization.finishScoring(actor.actorId(), id, input.acknowledgeUnfinished());
    }

    @GetMapping("/equalization-preview")
    @Operation(summary = "Preview equalization and its state version")
    EqualizationPreview previewEqualization(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return finalization.previewEqualization(actor.actorId(), id);
    }

    @PostMapping("/equalize")
    @Operation(summary = "Confirm equalization by preview version")
    EqualizationResult equalize(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody Equalize input) {
        return finalization.equalize(actor.actorId(), id, input.previewSequence(), input.reason());
    }

    @GetMapping("/result-preview")
    @Operation(summary = "Preview unpublished results and state version")
    ResultPreview previewResult(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return finalization.previewResult(actor.actorId(), id);
    }

    @PostMapping("/reveal")
    @Operation(summary = "Publish results by confirming the preview version")
    Revision reveal(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody Reveal input) {
        return finalization.reveal(actor.actorId(), id, input.previewSequence(), input.ceremonyLanguage());
    }

    @PostMapping("/correct-final-results")
    @Operation(summary = "Reopen a finished competition for correction")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void reopen(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody Reopen input) {
        finalization.reopen(actor.actorId(), id, input.reason());
    }

}
