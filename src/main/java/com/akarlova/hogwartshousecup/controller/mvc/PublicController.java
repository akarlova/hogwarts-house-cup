package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.service.DashboardService;
import com.akarlova.hogwartshousecup.service.HouseService;
import com.akarlova.hogwartshousecup.service.PublishedResults;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.server.ResponseStatusException;

@Controller

class PublicController {
    private final DashboardService dashboard;
    private final HouseService houses;
    private final PublishedResults published;

    PublicController(DashboardService dashboard, HouseService houses, PublishedResults published) {
        this.dashboard = dashboard;
        this.houses = houses;
        this.published = published;
    }

    @GetMapping("/")
    String home() {
        return "home";
    }

    @GetMapping("/houses")
    String houses(Model model) {
        model.addAttribute("houses", houses.list());
        return "house/list";
    }

    @GetMapping("/houses/{id}")
    String house(@PathVariable long id, Model model) {
        var house = houses.read(id);
        model.addAttribute("house", house);
        model.addAttribute("points", dashboard.currentSnapshot()
                .map(snapshot -> snapshot.currentScores().get(house.code())).orElse(null));
        model.addAttribute("statistics", published.publicHouseStatistics().stream()
                .filter(statistics -> statistics.house() == house.code()).findFirst().orElse(null));
        return "house/detail";
    }

    @GetMapping("/display")
    String liveDisplay(Model model) {
        model.addAttribute("liveDisplay", true);
        return "display-preview";
    }

    @GetMapping("/display/preview")
    String displayPreview() {
        return "display-preview";
    }

    @GetMapping(value = "/display/result", params = "ceremony")
    String ceremony(@RequestParam long competitionId, @RequestParam long revision,
                    @RequestParam long sequence, Model model) {
        var snapshot = dashboard.currentSnapshot()
                .filter(state -> state.competitionId() == competitionId && state.sequence() == sequence)
                .filter(state -> state.publishedResult() != null && state.publishedResult().revision() == revision)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.CONFLICT));
        model.addAttribute("competitionId", competitionId);
        model.addAttribute("revision", revision);
        CeremonyPreviewController.published(model, snapshot.publishedResult().outcome(), snapshot.gameDate().getYear(),
                snapshot.publishedResult().ceremonyLanguage());
        return "ceremony-preview :: scene";
    }

    @GetMapping("/display/result")
    String result(Model model) {
        return display(model, true);
    }

    @GetMapping("/admin")
    String management(Model model) {
        model.addAttribute("management", true);
        return display(model, false);
    }

    private String display(Model model, boolean resultOnly) {
        model.addAttribute("snapshot", dashboard.currentSnapshot().orElse(null));
        model.addAttribute("houses", houses.list());
        model.addAttribute("resultOnly", resultOnly);
        return "standings";
    }
}
