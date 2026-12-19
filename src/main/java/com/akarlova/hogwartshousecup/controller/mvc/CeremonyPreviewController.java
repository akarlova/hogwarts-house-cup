package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.HouseCode;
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
                   @RequestParam(defaultValue = "") String animation, Model model) {
        var fixture = switch (scenario) {
            case "single" -> new Fixture(List.of(430, 410, 425, 470), "");
            case "shared-two" -> new Fixture(List.of(460, 420, 435, 460), "Two houses. One shared triumph.");
            case "shared-three" -> new Fixture(List.of(455, 420, 455, 455), "Three houses. One shared triumph.");
            default -> new Fixture(List.of(150, 150, 150, 150), "FRIENDSHIP WINS");
        };
        int highest = fixture.points().stream().mapToInt(Integer::intValue).max().orElseThrow();
        var houses = IntStream.range(0, DISPLAY_ORDER.size())
                .mapToObj(index -> new PreviewHouse(DISPLAY_ORDER.get(index), fixture.points().get(index),
                        fixture.points().get(index) == highest))
                .toList();
        var winners = houses.stream().filter(PreviewHouse::winner).map(PreviewHouse::code).toList();
        var names = winners.stream().map(HouseCode::name).toList();
        int winnerCount = winners.size();
        String winnerNames = winnerCount == 1 ? names.getFirst()
                : String.join(", ", names.subList(0, winnerCount - 1)) + " AND " + names.getLast();
        boolean fullCeremony = "full".equals(animation);

        model.addAttribute("houses", houses);
        model.addAttribute("winnerCount", winnerCount);
        model.addAttribute("winnerNames", winnerNames);
        model.addAttribute("winnerHouse", winnerCount == 1 ? names.getFirst() : null);
        model.addAttribute("footer", winnerCount == 1 ? singleWinnerClosing(winners.getFirst()) : fixture.footer());
        model.addAttribute("awakening", fullCeremony || "awakening".equals(animation));
        model.addAttribute("fullCeremony", fullCeremony);
        return "ceremony-preview";
    }

    static String singleWinnerClosing(HouseCode winner) {
        return switch (winner) {
            case GRYFFINDOR -> "Courage leads to victory.";
            case HUFFLEPUFF -> "Dedication leads to victory.";
            case RAVENCLAW -> "Wisdom leads to victory.";
            case SLYTHERIN -> "Ambition leads to victory.";
        };
    }

    private record Fixture(List<Integer> points, String footer) {}

    record PreviewHouse(HouseCode code, int points, boolean winner) {
        public String slug() {
            return code.name().toLowerCase(Locale.ROOT);
        }

        public String name() {
            return code.name().charAt(0) + slug().substring(1);
        }
    }
}
