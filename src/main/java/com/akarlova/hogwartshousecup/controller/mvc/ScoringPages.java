package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.PointTransactionType;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.CompetitionService;
import com.akarlova.hogwartshousecup.service.HouseService;
import com.akarlova.hogwartshousecup.service.ScoringService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin")
class ScoringPages {
    private final CompetitionService competitions;
    private final ScoringService scoring;
    private final HouseService houses;

    ScoringPages(CompetitionService competitions, ScoringService scoring, HouseService houses) {
        this.competitions = competitions;
        this.scoring = scoring;
        this.houses = houses;
    }

    record Adjustment(@NotNull @Positive Long houseId, @NotNull AdjustmentType type,
                      @NotNull @Positive Long points, @NotBlank @Size(max = 1000) String reason,
                      @NotBlank @Size(max = 128) String requestId) {
    }

    enum AdjustmentType { BONUS, PENALTY, HEADMASTER_BONUS }

    record Correction(@NotNull Long signedPoints, @NotBlank @Size(max = 1000) String reason) {
    }

    record Cancellation(@NotBlank @Size(max = 1000) String reason) {
    }

    @GetMapping("/competitions/{competitionId}/points")
    String history(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                   @RequestParam(required = false) Long houseId,
                   @RequestParam(defaultValue = "0") int page, @RequestParam(defaultValue = "id") String sort, Model model) {
        var fields = List.of("id", "createdAt", "deltaPoints", "type");
        var pageable = MvcForms.page(page, sort, Set.copyOf(fields));
        model.addAttribute("page", houseId == null ? scoring.history(actor.actorId(), competitionId, pageable)
                : scoring.houseHistory(actor.actorId(), competitionId, houseId, pageable));
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        model.addAttribute("houses", houses.list());
        model.addAttribute("houseId", houseId);
        pagination(model, sort, fields, path(competitionId));
        return "scoring/history";
    }

    @GetMapping("/competitions/{competitionId}/points/{id}")
    String detail(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @PathVariable long id, Model model) {
        model.addAttribute("point", scoring.read(actor.actorId(), competitionId, id));
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        return "scoring/detail";
    }

    @GetMapping("/competitions/{competitionId}/points/new")
    String create(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        model.addAttribute("form", new Adjustment(null, null, null, "", UUID.randomUUID().toString()));
        return createPage(actor, competitionId, model);
    }

    @PostMapping("/competitions/{competitionId}/points/new")
    String create(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @Valid @ModelAttribute("form") Adjustment form, BindingResult errors, Model model,
                  HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, createPage(actor, competitionId, model), () -> {
            long signedPoints = form.type() == AdjustmentType.PENALTY ? -form.points() : form.points();
            var result = scoring.recordStandalone(actor.actorId(), competitionId, new ScoringService.StandaloneRequest(
                    form.houseId(), PointTransactionType.valueOf(form.type().name()), signedPoints, form.reason(), form.requestId()));
            String message = result.replayed() ? "success.this_scoring_request_was_already_recorded" : "success.points_recorded";
            return MvcForms.redirect(path(competitionId), flash, message);
        });
    }

    @GetMapping("/manage/competitions/{competitionId}/points/{id}/correct")
    String correct(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                   @PathVariable long id, Model model) {
        var point = scoring.read(actor.actorId(), competitionId, id);
        model.addAttribute("form", new Correction(point.deltaPoints(), ""));
        return modification(model, point, "correct");
    }

    @PostMapping("/manage/competitions/{competitionId}/points/{id}/correct")
    String correct(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                   @PathVariable long id, @Valid @ModelAttribute("form") Correction form, BindingResult errors,
                   Model model, HttpServletResponse response, RedirectAttributes flash) {
        var point = scoring.read(actor.actorId(), competitionId, id);
        return MvcForms.save(errors, response, modification(model, point, "correct"), () -> {
            scoring.correct(actor.actorId(), competitionId, id, form.signedPoints(), form.reason());
            return MvcForms.redirect(path(competitionId) + "/" + id, flash, "success.points_corrected_the_audit_entry_was_recorded");
        });
    }

    @GetMapping("/manage/competitions/{competitionId}/points/{id}/cancel")
    String cancel(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @PathVariable long id, Model model) {
        model.addAttribute("form", new Cancellation(""));
        return modification(model, scoring.read(actor.actorId(), competitionId, id), "cancel");
    }

    @PostMapping("/manage/competitions/{competitionId}/points/{id}/cancel")
    String cancel(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @PathVariable long id, @Valid @ModelAttribute("form") Cancellation form, BindingResult errors,
                  Model model, HttpServletResponse response, RedirectAttributes flash) {
        var point = scoring.read(actor.actorId(), competitionId, id);
        return MvcForms.save(errors, response, modification(model, point, "cancel"), () -> {
            scoring.cancel(actor.actorId(), competitionId, id, form.reason());
            return MvcForms.redirect(path(competitionId), flash, "success.operation_canceled_the_audit_entry_was_retained");
        });
    }

    @GetMapping("/manage/competitions/{competitionId}/audit")
    String audit(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                 @RequestParam(defaultValue = "0") int page,
                 @RequestParam(defaultValue = "id") String sort, Model model) {
        var fields = List.of("id", "occurredAt", "action");
        model.addAttribute("page", scoring.auditHistory(actor.actorId(), competitionId,
                MvcForms.page(page, sort, Set.copyOf(fields))));
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        pagination(model, sort, fields, "/admin/manage/competitions/" + competitionId + "/audit");
        return "scoring/audit";
    }

    private String createPage(AccountPrincipal actor, long competitionId, Model model) {
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        model.addAttribute("houses", houses.list());
        model.addAttribute("action", path(competitionId) + "/new");
        return "scoring/form";
    }

    private String modification(Model model, ScoringService.PointView point, String action) {
        model.addAttribute("point", point);
        model.addAttribute("correcting", action.equals("correct"));
        model.addAttribute("action", "/admin/manage/competitions/" + point.competitionId() + "/points/" + point.id() + "/" + action);
        return "scoring/modify";
    }

    private static void pagination(Model model, String sort, List<String> fields, String path) {
        model.addAttribute("sort", sort);
        model.addAttribute("sortFields", fields);
        model.addAttribute("listPath", path);
    }

    private static String path(long competitionId) {
        return "/admin/competitions/" + competitionId + "/points";
    }
}
