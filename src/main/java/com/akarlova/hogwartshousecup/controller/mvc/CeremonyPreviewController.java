package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.service.PublishedResults.CeremonyLanguage;
import com.akarlova.hogwartshousecup.service.PublishedResults.Outcome;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestParam;

import java.util.List;
import java.util.Locale;
import java.util.stream.IntStream;

@Controller
class CeremonyPreviewController {
    private static final List<HouseCode> DISPLAY_ORDER = List.of(
            HouseCode.GRYFFINDOR, HouseCode.HUFFLEPUFF, HouseCode.RAVENCLAW, HouseCode.SLYTHERIN);

    @GetMapping("/display/result/preview")
    String preview(@RequestParam(defaultValue = "all") String scenario,
                   @RequestParam(defaultValue = "") String animation,
                   @RequestParam(defaultValue = "EN") CeremonyLanguage ceremonyLanguage, Model model) {
        var points = switch (scenario) {
            case "single" -> List.of(430, 410, 425, 470);
            case "shared-two" -> List.of(460, 420, 435, 460);
            case "shared-three" -> List.of(455, 420, 455, 455);
            default -> List.of(150, 150, 150, 150);
        };
        int highest = points.stream().mapToInt(Integer::intValue).max().orElseThrow();
        var houses = IntStream.range(0, DISPLAY_ORDER.size())
                .mapToObj(i -> new CeremonyHouse(DISPLAY_ORDER.get(i), points.get(i), points.get(i) == highest))
                .toList();
        populate(model, houses, 2026, animation, ceremonyLanguage);
        return "ceremony-preview";
    }

    static void published(Model model, Outcome outcome, int year, CeremonyLanguage language) {
        var houses = DISPLAY_ORDER.stream()
                .map(code -> new CeremonyHouse(code, outcome.scores().get(code), outcome.winners().contains(code)))
                .toList();
        model.addAttribute("resultType", outcome.type());
        populate(model, houses, year, "full", language);
    }

    private static void populate(Model model, List<CeremonyHouse> houses, int year, String animation,
                                 CeremonyLanguage language) {
        model.addAttribute("russianCeremony", language == CeremonyLanguage.RU);
        model.addAttribute("year", year);
        var winners = houses.stream().filter(CeremonyHouse::winner).map(CeremonyHouse::code).toList();
        var names = winners.stream().map(HouseCode::name).toList();
        int winnerCount = winners.size();
        String winnerNames = winnerCount == 1 ? names.getFirst()
                : String.join(", ", names.subList(0, winnerCount - 1)) + " AND " + names.getLast();
        boolean fullCeremony = "full".equals(animation);

        model.addAttribute("houses", houses);
        model.addAttribute("winnerCount", winnerCount);
        model.addAttribute("winnerNames", winnerNames);
        model.addAttribute("winnerHouse", winnerCount == 1 ? names.getFirst() : null);
        model.addAttribute("footer", switch (winnerCount) {
            case 1 -> singleWinnerClosing(winners.getFirst());
            case 2 -> "Two houses. One shared triumph.";
            case 3 -> "Three houses. One shared triumph.";
            case 4 -> "FRIENDSHIP WINS";
            default -> throw new IllegalArgumentException("Missing ceremony winners");
        });
        model.addAttribute("awakening", fullCeremony || "awakening".equals(animation));
        model.addAttribute("fullCeremony", fullCeremony);
    }

    static String singleWinnerClosing(HouseCode winner) {
        return switch (winner) {
            case GRYFFINDOR -> "Courage leads to victory.";
            case HUFFLEPUFF -> "Dedication leads to victory.";
            case RAVENCLAW -> "Wisdom leads to victory.";
            case SLYTHERIN -> "Ambition leads to victory.";
        };
    }

    record CeremonyHouse(HouseCode code, long points, boolean winner) {
        public String slug() {
            return code.name().toLowerCase(Locale.ROOT);
        }

        public String name() {
            return code.name().charAt(0) + slug().substring(1);
        }
    }
}
