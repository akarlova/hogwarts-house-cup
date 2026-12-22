package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.service.PublishedResults.Outcome;
import com.akarlova.hogwartshousecup.service.PublishedResults.ResultType;
import com.akarlova.hogwartshousecup.service.PublishedResults.CeremonyLanguage;
import org.junit.jupiter.api.Test;
import org.springframework.ui.ExtendedModelMap;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CeremonyPreviewControllerTests {
    @Test
    void eachSingleWinnerHasAnEnglishClosingMessage() {
        assertEquals("Courage leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.GRYFFINDOR));
        assertEquals("Dedication leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.HUFFLEPUFF));
        assertEquals("Wisdom leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.RAVENCLAW));
        assertEquals("Ambition leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.SLYTHERIN));
    }

    @Test
    void mapsEveryPublishedWinnerCombinationInDisplayOrder() {
        var order = List.of(HouseCode.GRYFFINDOR, HouseCode.HUFFLEPUFF, HouseCode.RAVENCLAW, HouseCode.SLYTHERIN);
        for (int mask = 1; mask < 16; mask++) {
            var winners = new ArrayList<HouseCode>();
            var scores = new EnumMap<HouseCode, Long>(HouseCode.class);
            for (int i = 0; i < order.size(); i++) {
                var house = order.get(i);
                boolean winner = (mask & (1 << i)) != 0;
                if (winner) winners.addFirst(house);
                scores.put(house, winner ? (mask == 15 ? 200L : 999L) : List.of(-20L, 0L, 150L, 470L).get(i));
            }
            var type = switch (winners.size()) {
                case 1 -> ResultType.SINGLE_WINNER;
                case 4 -> ResultType.ALL_HOUSES_WIN;
                default -> ResultType.SHARED_WIN;
            };
            var model = new ExtendedModelMap();
            CeremonyPreviewController.published(model, new Outcome(type, scores, winners), 2031, CeremonyLanguage.EN);
            assertEquals(2031, model.get("year"));
            assertEquals(type, model.get("resultType"));
            assertEquals(winners.size(), model.get("winnerCount"));
            assertEquals(winners.size() == 1 ? winners.getFirst().name() : null, model.get("winnerHouse"));
            if (mask == 7) assertEquals("GRYFFINDOR, HUFFLEPUFF AND RAVENCLAW", model.get("winnerNames"));
            if (mask == 6) assertEquals("HUFFLEPUFF AND RAVENCLAW", model.get("winnerNames"));
            assertEquals(order.stream().map(house -> new CeremonyPreviewController.CeremonyHouse(
                    house, scores.get(house), winners.contains(house))).toList(), model.get("houses"));
        }
    }

    @Test
    void preservesNegativeWinnersAndFullWidthScores() {
        var scores = new EnumMap<HouseCode, Long>(HouseCode.class);
        scores.put(HouseCode.GRYFFINDOR, Long.MIN_VALUE);
        scores.put(HouseCode.HUFFLEPUFF, -250L);
        scores.put(HouseCode.RAVENCLAW, -1L);
        scores.put(HouseCode.SLYTHERIN, -999L);
        var model = new ExtendedModelMap();
        CeremonyPreviewController.published(model,
                new Outcome(ResultType.SINGLE_WINNER, scores, List.of(HouseCode.RAVENCLAW)), 2030, CeremonyLanguage.RU);
        assertEquals("RAVENCLAW", model.get("winnerNames"));
        assertEquals("Wisdom leads to victory.", model.get("footer"));
        assertEquals(new CeremonyPreviewController.CeremonyHouse(HouseCode.GRYFFINDOR, Long.MIN_VALUE, false),
                ((List<?>) model.get("houses")).getFirst());
    }
}
