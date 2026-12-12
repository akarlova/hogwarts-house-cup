package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.ActivityService;
import com.akarlova.hogwartshousecup.service.CompetitionScores;
import com.akarlova.hogwartshousecup.service.CompetitionService;
import com.akarlova.hogwartshousecup.service.HouseService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.time.LocalDate;
import java.util.EnumMap;
import java.util.List;
import java.util.Set;
import org.springframework.format.annotation.DateTimeFormat;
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
class CompetitionPages {
    record Details(@NotBlank @Size(max = 120) String name,
                   @NotNull @DateTimeFormat(iso = DateTimeFormat.ISO.DATE) LocalDate gameDate) {
        CompetitionService.Details command() {
            return new CompetitionService.Details(name, gameDate);
        }
    }

    record Settings(Boolean soundEnabled, Boolean ceremonyMusicEnabled,
                    @Size(max = 100) String gryffindorTeamLabel, @Size(max = 100) String slytherinTeamLabel,
                    @Size(max = 100) String ravenclawTeamLabel, @Size(max = 100) String hufflepuffTeamLabel) {
        CompetitionService.Presentation command() {
            return new CompetitionService.Presentation(Boolean.TRUE.equals(soundEnabled),
                    Boolean.TRUE.equals(ceremonyMusicEnabled), gryffindorTeamLabel, slytherinTeamLabel,
                    ravenclawTeamLabel, hufflepuffTeamLabel);
        }
    }

    private final CompetitionService competitions;
    private final ActivityService activities;
    private final CompetitionScores scores;
    private final HouseService houses;

    CompetitionPages(CompetitionService competitions, ActivityService activities, CompetitionScores scores, HouseService houses) {
        this.competitions = competitions;
        this.activities = activities;
        this.scores = scores;
        this.houses = houses;
    }

    @GetMapping("/competitions")
    String list(@AuthenticationPrincipal AccountPrincipal actor, @RequestParam(defaultValue = "0") int page,
                @RequestParam(defaultValue = "id") String sort, Model model) {
        var fields = List.of("id", "name", "gameDate", "status");
        model.addAttribute("page", competitions.list(actor.actorId(), MvcForms.page(page, sort, Set.copyOf(fields))));
        model.addAttribute("sort", sort);
        model.addAttribute("sortFields", fields);
        model.addAttribute("listPath", "/admin/competitions");
        return "competition/list";
    }

    @GetMapping("/competitions/{competitionId}")
    String detail(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        model.addAttribute("activities", activities.list(actor.actorId(), competitionId));
        var totals = new EnumMap<HouseCode, Long>(HouseCode.class);
        scores.read(actor.actorId(), competitionId).forEach(score -> totals.put(score.house(), score.points()));
        model.addAttribute("scores", totals);
        model.addAttribute("houses", houses.list());
        return "competition/detail";
    }

    @GetMapping("/manage/competitions/new")
    String create(Model model) {
        model.addAttribute("form", new Details("", null));
        return editor(null, model);
    }

    @PostMapping("/manage/competitions/new")
    String create(@AuthenticationPrincipal AccountPrincipal actor, @Valid @ModelAttribute("form") Details form,
                  BindingResult errors, Model model, HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, editor(null, model), () -> {
            var competition = competitions.create(actor.actorId(), form.command());
            return MvcForms.redirect("/admin/competitions/" + competition.id(), flash, "success.competition_created_with_default_settings");
        });
    }

    @GetMapping("/manage/competitions/{competitionId}/edit")
    String edit(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        var competition = competitions.read(actor.actorId(), competitionId);
        model.addAttribute("form", new Details(competition.name(), competition.gameDate()));
        return editor(competitionId, model);
    }

    @PostMapping("/manage/competitions/{competitionId}/edit")
    String update(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @Valid @ModelAttribute("form") Details form, BindingResult errors,
                  Model model, HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, editor(competitionId, model), () -> {
            competitions.update(actor.actorId(), competitionId, form.command());
            return MvcForms.redirect("/admin/competitions/" + competitionId, flash, "success.competition_updated");
        });
    }

    @PostMapping("/manage/competitions/{competitionId}/delete")
    String delete(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  RedirectAttributes flash) {
        competitions.delete(actor.actorId(), competitionId);
        return MvcForms.redirect("/admin/competitions", flash, "success.draft_competition_and_its_settings_deleted");
    }

    @PostMapping("/manage/competitions/{competitionId}/start")
    String start(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                 RedirectAttributes flash) {
        competitions.start(actor.actorId(), competitionId);
        return MvcForms.redirect("/admin/competitions/" + competitionId, flash, "success.competition_started");
    }

    @GetMapping("/manage/competitions/{competitionId}/settings")
    String settings(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        model.addAttribute("settings", competitions.readSettings(actor.actorId(), competitionId));
        return "competition/settings";
    }

    @GetMapping("/manage/competitions/{competitionId}/settings/edit")
    String editSettings(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        var settings = competitions.readSettings(actor.actorId(), competitionId);
        model.addAttribute("form", new Settings(settings.soundEnabled(), settings.ceremonyMusicEnabled(),
                settings.gryffindorTeamLabel(), settings.slytherinTeamLabel(),
                settings.ravenclawTeamLabel(), settings.hufflepuffTeamLabel()));
        return settingsForm(competitionId, model);
    }

    @PostMapping("/manage/competitions/{competitionId}/settings/edit")
    String updateSettings(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                          @Valid @ModelAttribute("form") Settings form, BindingResult errors,
                          Model model, HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, settingsForm(competitionId, model), () -> {
            competitions.updateSettings(actor.actorId(), competitionId, form.command());
            return MvcForms.redirect("/admin/manage/competitions/" + competitionId + "/settings", flash, "success.competition_settings_updated");
        });
    }

    private String editor(Long id, Model model) {
        model.addAttribute("editing", id != null);
        model.addAttribute("action", id == null ? "/admin/manage/competitions/new" : "/admin/manage/competitions/" + id + "/edit");
        return "competition/form";
    }

    private String settingsForm(long id, Model model) {
        model.addAttribute("competitionId", id);
        return "competition/settings-form";
    }
}
