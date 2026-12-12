package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.ActivityService;
import com.akarlova.hogwartshousecup.service.CompetitionService;
import com.akarlova.hogwartshousecup.service.HouseService;
import com.akarlova.hogwartshousecup.service.UserService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import jakarta.validation.constraints.PositiveOrZero;
import jakarta.validation.constraints.Size;

import java.util.List;
import java.util.Map;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin")
class ActivityPages {
    private final CompetitionService competitions;
    private final ActivityService activities;
    private final HouseService houses;
    private final UserService users;

    ActivityPages(CompetitionService competitions, ActivityService activities, HouseService houses, UserService users) {
        this.competitions = competitions;
        this.activities = activities;
        this.houses = houses;
        this.users = users;
    }

    record Details(@NotBlank @Size(max = 120) String name, @Size(max = 2000) String description,
                   @NotNull @Positive Integer maxPointsPerHouse) {
        ActivityService.Details command() {
            return new ActivityService.Details(name, description, maxPointsPerHouse);
        }
    }

    record Plan(@NotNull @Valid Details details, @NotEmpty List<@NotNull @Positive Long> houseIds,
                List<@NotNull @Positive Long> professorIds) {
    }

    record TieBreaker(@NotNull @Valid Details details, List<@NotNull @Positive Long> professorIds) {
    }

    record Participants(@NotEmpty List<@NotNull @Positive Long> houseIds) {
    }

    record Assignments(List<@NotNull @Positive Long> professorIds) {
        List<Long> selected() {
            return professorIds == null ? List.of() : professorIds;
        }
    }

    record Results(@NotEmpty Map<@Positive Long, @NotNull @PositiveOrZero Integer> scores,
                   @Size(max = 1000) String comment) {
        Results {
            if (scores == null) {
                scores = Map.of();
            }
        }
    }

    @GetMapping("/competitions/{competitionId}/activities")
    String list(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        model.addAttribute("activities", activities.list(actor.actorId(), competitionId));
        return "activity/list";
    }

    @GetMapping("/competitions/{competitionId}/activities/{id}")
    String detail(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @PathVariable long id, Model model) {
        activityPage(actor, competitionId, id, model);
        return "activity/detail";
    }

    @GetMapping("/manage/competitions/{competitionId}/activities/new")
    String create(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        var catalog = houses.list();
        model.addAttribute("form", new Plan(new Details("", "", null), catalog.stream().map(HouseService.View::id).toList(), List.of()));
        return planPage(actor, competitionId, model);
    }

    @PostMapping("/manage/competitions/{competitionId}/activities/new")
    String create(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @Valid @ModelAttribute("form") Plan form, BindingResult errors, Model model,
                  HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, planPage(actor, competitionId, model), () -> {
            var created = activities.create(actor.actorId(), competitionId, form.details().command(), form.houseIds(), form.professorIds());
            return MvcForms.redirect(path(competitionId, created.activity().id()), flash, "success.activity_planned");
        });
    }

    @GetMapping("/competitions/{competitionId}/activities/tie-breaker")
    String tieBreaker(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId, Model model) {
        model.addAttribute("form", new TieBreaker(new Details("", "", null), List.of()));
        return tiePage(actor, competitionId, model);
    }

    @PostMapping("/competitions/{competitionId}/activities/tie-breaker")
    String tieBreaker(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                      @Valid @ModelAttribute("form") TieBreaker form, BindingResult errors, Model model,
                      HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, tiePage(actor, competitionId, model), () -> {
            var created = activities.createTieBreaker(actor.actorId(), competitionId, form.details().command(), form.professorIds());
            return MvcForms.redirect(path(competitionId, created.activity().id()), flash, "success.tie_breaker_created_for_the_tied_leaders");
        });
    }

    @GetMapping("/manage/competitions/{competitionId}/activities/{id}/edit")
    String edit(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                @PathVariable long id, Model model) {
        var activity = activities.read(actor.actorId(), competitionId, id).activity();
        model.addAttribute("form", new Details(activity.name(), activity.description(), activity.maxPointsPerHouse()));
        return editor(competitionId, id, "edit", model);
    }

    @PostMapping("/manage/competitions/{competitionId}/activities/{id}/edit")
    String edit(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                @PathVariable long id, @Valid @ModelAttribute("form") Details form, BindingResult errors, Model model,
                HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, editor(competitionId, id, "edit", model), () -> {
            activities.update(actor.actorId(), competitionId, id, form.command());
            return MvcForms.redirect(path(competitionId, id), flash, "success.activity_details_updated");
        });
    }

    @GetMapping("/manage/competitions/{competitionId}/activities/{id}/participants")
    String participants(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                        @PathVariable long id, Model model) {
        model.addAttribute("form", new Participants(List.copyOf(activities.read(actor.actorId(), competitionId, id).houseIds())));
        return participantsPage(competitionId, id, model);
    }

    @PostMapping("/manage/competitions/{competitionId}/activities/{id}/participants")
    String participants(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                        @PathVariable long id, @Valid @ModelAttribute("form") Participants form, BindingResult errors,
                        Model model, HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, participantsPage(competitionId, id, model), () -> {
            activities.assignHouses(actor.actorId(), competitionId, id, form.houseIds());
            return MvcForms.redirect(path(competitionId, id), flash, "success.participants_updated");
        });
    }

    @GetMapping("/manage/competitions/{competitionId}/activities/{id}/professors")
    String professors(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                      @PathVariable long id, Model model) {
        model.addAttribute("form", new Assignments(List.copyOf(activities.read(actor.actorId(), competitionId, id).professorIds())));
        return professorPage(actor, competitionId, id, model);
    }

    @PostMapping("/manage/competitions/{competitionId}/activities/{id}/professors")
    String professors(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                      @PathVariable long id, @Valid @ModelAttribute("form") Assignments form, BindingResult errors,
                      Model model, HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, professorPage(actor, competitionId, id, model), () -> {
            activities.assignProfessors(actor.actorId(), competitionId, id, form.selected());
            return MvcForms.redirect(path(competitionId, id), flash, "success.professor_assignments_updated");
        });
    }

    @PostMapping("/manage/competitions/{competitionId}/activities/{id}/delete")
    String delete(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                  @PathVariable long id, RedirectAttributes flash) {
        activities.delete(actor.actorId(), competitionId, id);
        return MvcForms.redirect("/admin/competitions/" + competitionId + "/activities", flash, "success.activity_deleted");
    }

    @PostMapping("/competitions/{competitionId}/activities/{id}/start")
    String start(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                 @PathVariable long id, RedirectAttributes flash) {
        activities.start(actor.actorId(), competitionId, id);
        return MvcForms.redirect(path(competitionId, id), flash, "success.activity_started");
    }

    @GetMapping("/competitions/{competitionId}/activities/{id}/results")
    String results(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                   @PathVariable long id, Model model) {
        model.addAttribute("form", new Results(Map.of(), ""));
        return resultsPage(actor, competitionId, id, model);
    }

    @PostMapping("/competitions/{competitionId}/activities/{id}/results")
    String results(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long competitionId,
                   @PathVariable long id, @Valid @ModelAttribute("form") Results form, BindingResult errors,
                   Model model, HttpServletResponse response, RedirectAttributes flash) {
        String view = resultsPage(actor, competitionId, id, model);
        var activity = (ActivityService.View) model.getAttribute("entry");
        for (long houseId : activity.houseIds()) {
            if (form.scores().get(houseId) == null) {
                errors.rejectValue("scores[" + houseId + "]", "required", "Enter a score, including zero where appropriate.");
            }
        }
        return MvcForms.save(errors, response, view, () -> {
            var results = form.scores().entrySet().stream()
                    .map(score -> new ActivityService.Result(score.getKey(), score.getValue())).toList();
            activities.submit(actor.actorId(), competitionId, id, results, form.comment());
            return MvcForms.redirect(path(competitionId, id), flash, "success.all_activity_results_recorded");
        });
    }

    private void activityPage(AccountPrincipal actor, long competitionId, long id, Model model) {
        var detail = activities.readDetail(actor.actorId(), competitionId, id);
        var entry = detail.entry();
        model.addAttribute("professorNames", detail.professorNames());
        model.addAttribute("competition", competitions.read(actor.actorId(), competitionId));
        model.addAttribute("entry", entry);
        model.addAttribute("participants", houses.list().stream().filter(house -> entry.houseIds().contains(house.id())).toList());
    }

    private String planPage(AccountPrincipal actor, long competitionId, Model model) {
        competitions.read(actor.actorId(), competitionId);
        model.addAttribute("houses", houses.list());
        model.addAttribute("professors", users.approvedProfessors(actor.actorId()));
        model.addAttribute("planned", true);
        model.addAttribute("action", "/admin/manage/competitions/" + competitionId + "/activities/new");
        return "activity/plan";
    }

    private String tiePage(AccountPrincipal actor, long competitionId, Model model) {
        competitions.read(actor.actorId(), competitionId);
        if (actor.getAuthorities().stream().anyMatch(authority -> authority.getAuthority().equals("ROLE_HEADMASTER"))) {
            model.addAttribute("professors", users.approvedProfessors(actor.actorId()));
        }
        model.addAttribute("planned", false);
        model.addAttribute("action", "/admin/competitions/" + competitionId + "/activities/tie-breaker");
        return "activity/plan";
    }

    private String participantsPage(long competitionId, long id, Model model) {
        model.addAttribute("houses", houses.list());
        return editor(competitionId, id, "participants", model);
    }

    private String professorPage(AccountPrincipal actor, long competitionId, long id, Model model) {
        model.addAttribute("professors", users.approvedProfessors(actor.actorId()));
        return editor(competitionId, id, "professors", model);
    }

    private String editor(long competitionId, long id, String section, Model model) {
        model.addAttribute("action", "/admin/manage/competitions/" + competitionId + "/activities/" + id + "/" + section);
        return "activity/" + section;
    }

    private String resultsPage(AccountPrincipal actor, long competitionId, long id, Model model) {
        activityPage(actor, competitionId, id, model);
        model.addAttribute("action", path(competitionId, id) + "/results");
        return "activity/results";
    }

    private static String path(long competitionId, long id) {
        return "/admin/competitions/" + competitionId + "/activities/" + id;
    }
}
