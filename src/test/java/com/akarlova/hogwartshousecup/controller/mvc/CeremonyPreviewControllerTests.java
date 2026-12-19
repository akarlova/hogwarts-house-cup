package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CeremonyPreviewControllerTests {
    @Test
    void eachSingleWinnerHasAnEnglishClosingMessage() {
        assertEquals("Courage leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.GRYFFINDOR));
        assertEquals("Dedication leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.HUFFLEPUFF));
        assertEquals("Wisdom leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.RAVENCLAW));
        assertEquals("Ambition leads to victory.", CeremonyPreviewController.singleWinnerClosing(HouseCode.SLYTHERIN));
    }
}
