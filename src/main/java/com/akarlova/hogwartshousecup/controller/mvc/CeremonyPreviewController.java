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
            case "single" -> new Fixture(List.of(430, 410, 425, 470), "Ambition leads to victory.");
            case "shared-two" -> new Fixture(List.of(460, 420, 435, 460), "Two houses. One shared triumph.");
            case "shared-three" -> new Fixture(List.of(455, 420, 455, 455), "Three houses. One shared triumph.");
            default -> new Fixture(List.of(150, 150, 150, 150), "FRIENDSHIP WINS");
        };
        int highest = fixture.points().stream().mapToInt(Integer::intValue).max().orElseThrow();
        var houses = IntStream.range(0, DISPLAY_ORDER.size())
                .mapToObj(index -> new PreviewHouse(DISPLAY_ORDER.get(index), fixture.points().get(index),
                        fixture.points().get(index) == highest))
                .toList();
        var winners = houses.stream().filter(PreviewHouse::winner).map(house -> house.code().name()).toList();
        int winnerCount = winners.size();
        String winnerNames = winnerCount == 1 ? winners.getFirst()
                : String.join(", ", winners.subList(0, winnerCount - 1)) + " AND " + winners.getLast();

        model.addAttribute("houses", houses);
        model.addAttribute("winnerCount", winnerCount);
        model.addAttribute("winnerNames", winnerNames);
        model.addAttribute("winnerHouse", winnerCount == 1 ? winners.getFirst() : null);
        model.addAttribute("footer", fixture.footer());
        model.addAttribute("awakening", "awakening".equals(animation));
        return "ceremony-preview";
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
