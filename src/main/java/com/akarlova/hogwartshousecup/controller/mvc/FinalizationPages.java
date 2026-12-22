package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.service.PublishedResults.CeremonyLanguage;
import com.akarlova.hogwartshousecup.entity.ActivityStatus;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.ActivityService;
import com.akarlova.hogwartshousecup.service.CompetitionService;
import com.akarlova.hogwartshousecup.service.FinalizationService;
import com.akarlova.hogwartshousecup.service.HouseService;
import com.akarlova.hogwartshousecup.service.PublishedResults;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;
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
class FinalizationPages {
    private final CompetitionService competitions;
    private final ActivityService activities;
    private final FinalizationService finalization;
    private final PublishedResults published;
    private final HouseService houses;

    FinalizationPages(CompetitionService competitions, ActivityService activities, FinalizationService finalization, PublishedResults published, HouseService houses) {
        this.competitions = competitions;
        this.activities = activities;
        this.finalization = finalization;
        this.published = published;
        this.houses = houses;
    }

    record Reason(@NotBlank @Size(max = 1000) String reason) {
    }

    record Equalization(@NotNull @PositiveOrZero Long previewSequence, @NotBlank @Size(max = 1000) String reason) {
    }

    record Reveal(@NotNull @PositiveOrZero Long previewSequence, CeremonyLanguage ceremonyLanguage) {
    }

    @GetMapping("/ceremony/{competitionId}")
    String ceremony(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        var competition = competitions.read(actor.actorId(), competitionId);
        model.addAttribute("competition", competition);
        model.addAttribute("unfinished", activities.list(actor.actorId(), competitionId).stream()
                .filter(activity -> !activity.tieBreaker() && activity.status() != ActivityStatus.COMPLETED).count());
        return "finalization/ceremony";
    }

    @PostMapping("/ceremony/{competitionId}/finish")
    String finish(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @RequestParam(defaultValue = "false") boolean acknowledgeUnfinished,
                  RedirectAttributes flash) {
        finalization.finishScoring(actor.actorId(), competitionId, acknowledgeUnfinished);
        return MvcForms.redirect(ceremonyPath(competitionId), flash, "success.scoring_finished_review_the_outcome_before_publication");
    }

    @GetMapping("/ceremony/{competitionId}/equalize")
    String equalization(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        var preview = finalization.previewEqualization(actor.actorId(), competitionId);
        model.addAttribute("form", new Equalization(preview.sequence(), ""));
        return equalizationPage(preview, model);
    }

    @PostMapping("/ceremony/{competitionId}/equalize")
    String equalize(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                    @Valid @ModelAttribute("form") Equalization form, BindingResult errors, Model model,
                    HttpServletResponse response, RedirectAttributes flash) {
        var preview = finalization.previewEqualization(actor.actorId(), competitionId);
        return MvcForms.save(errors, response, equalizationPage(preview, model), () -> {
            finalization.equalize(actor.actorId(), competitionId, form.previewSequence(), form.reason());
            return MvcForms.redirect(ceremonyPath(competitionId), flash, "success.equalization_confirmed");
        });
    }

    @GetMapping("/ceremony/{competitionId}/reveal")
    String preview(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        var preview = finalization.previewResult(actor.actorId(), competitionId);
        model.addAttribute("form", new Reveal(preview.sequence(), CeremonyLanguage.EN));
        return revealPage(preview, model);
    }

    @PostMapping("/ceremony/{competitionId}/reveal")
    String reveal(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @Valid @ModelAttribute("form") Reveal form, BindingResult errors, Model model,
                  HttpServletResponse response, RedirectAttributes flash) {
        var preview = finalization.previewResult(actor.actorId(), competitionId);
        return MvcForms.save(errors, response, revealPage(preview, model), () -> {
            var revision = finalization.reveal(actor.actorId(), competitionId, form.previewSequence(), form.ceremonyLanguage());
            return MvcForms.redirect(resultsPath(competitionId) + "/" + revision.revision(), flash, "success.results_published");
        });
    }

    @GetMapping("/ceremony/{competitionId}/reopen")
    String correction(@PathVariable long competitionId, Model model) {
        model.addAttribute("form", new Reason(""));
        model.addAttribute("competitionId", competitionId);
        return "finalization/reopen";
    }

    @PostMapping("/ceremony/{competitionId}/reopen")
    String reopen(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @Valid @ModelAttribute("form") Reason form, BindingResult errors, Model model,
                  HttpServletResponse response, RedirectAttributes flash) {
        model.addAttribute("competitionId", competitionId);
        return MvcForms.save(errors, response, "finalization/reopen", () -> {
            finalization.reopen(actor.actorId(), competitionId, form.reason());
            return MvcForms.redirect(ceremonyPath(competitionId), flash, "success.competition_reopened_the_last_published_revision_remains_official");
        });
    }

    @GetMapping("/competitions/{competitionId}/results")
    String history(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                   @RequestParam(required = false) Long before, Model model) {
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        var revisions = published.readHistory(actor.actorId(), competitionId, before, 21);
        model.addAttribute("revisions", revisions.stream().limit(20).toList());
        model.addAttribute("next", revisions.size() > 20 ? revisions.get(19).revision() : null);
        return "finalization/history";
    }

    @GetMapping("/competitions/{competitionId}/results/{revision}")
    String revision(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                    @PathVariable long revision, Model model) {
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        model.addAttribute("revision", published.read(actor.actorId(), competitionId, revision));
        model.addAttribute("houses", houses.list());
        return "finalization/revision";
    }

    private String equalizationPage(FinalizationService.EqualizationPreview preview, Model model) {
        model.addAttribute("preview", preview);
        return "finalization/equalize";
    }

    private String revealPage(FinalizationService.ResultPreview preview, Model model) {
        model.addAttribute("preview", preview);
        model.addAttribute("houses", houses.list());
        return "finalization/reveal";
    }

    private static String ceremonyPath(long competitionId) {
        return "/admin/ceremony/" + competitionId;
    }

    private static String resultsPath(long competitionId) {
        return "/admin/competitions/" + competitionId + "/results";
    }
}
