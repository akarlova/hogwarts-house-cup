package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.CompetitionService;
import com.akarlova.hogwartshousecup.service.DisplayAudioService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.io.FileSystemResource;
import org.springframework.core.io.Resource;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Set;
import java.util.UUID;

@Controller
class DisplayAudioController {
    private static final String PANEL = "/admin/manage/competitions/{id}/audio";
    private static final Set<String> FILES = Set.of("theme_01_Main.mp3", "theme_02_final.m4a",
            "marbles-bounce.mp3", "coins-dropping-in-glass.mp3", "negative.mp3", "dark-boom.mp3",
            "magical-sparkle-whoosh.mp3", "whoosh-magic.mp3", "fireball-whoosh.mp3",
            "theme_03_ceremony.mp3", "magic-spell-02.mp3", "twinklesparkle.mp3");

    private final DisplayAudioService audio;
    private final CompetitionService competitions;
    private final Path directory;

    DisplayAudioController(DisplayAudioService audio, CompetitionService competitions,
                           @Value("${app.audio.directory:}") String directory) {
        this.audio = audio;
        this.competitions = competitions;
        this.directory = directory.isBlank() ? null : Path.of(directory);
    }

    @GetMapping("/display/audio/{file}")
    ResponseEntity<Resource> asset(@PathVariable String file) {
        if (directory == null || !FILES.contains(file)) return ResponseEntity.notFound().build();
        var path = directory.resolve(file);
        if (!Files.isRegularFile(path) || Files.isSymbolicLink(path)) return ResponseEntity.notFound().build();
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .contentType(MediaType.parseMediaType(file.endsWith(".m4a") ? "audio/mp4" : "audio/mpeg"))
                .body(new FileSystemResource(path));
    }

    @GetMapping(PANEL)
    String panel(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, Model model) {
        model.addAttribute("settings", competitions.readSettings(actor.actorId(), id));
        model.addAttribute("competition", competitions.read(actor.actorId(), id));
        model.addAttribute("audio", audio.controls(id));
        return "competition/audio";
    }

    @PostMapping(PANEL)
    String update(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id,
                  @RequestParam UUID version, @RequestParam DisplayAudioService.Action action,
                  @RequestParam int music, @RequestParam int effects,
                  @RequestParam(defaultValue = "false") boolean muted,
                  @RequestParam(defaultValue = "false") boolean negative,
                  @RequestParam(defaultValue = "false") boolean leader, RedirectAttributes flash) {
        audio.update(actor.actorId(), id, version, action, music, effects, muted, negative, leader);
        return MvcForms.redirect("/admin/manage/competitions/" + id + "/audio", flash, "audio.sent");
    }
}
