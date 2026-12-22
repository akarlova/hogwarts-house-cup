package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.repository.CompetitionRepository;
import com.akarlova.hogwartshousecup.repository.CompetitionSettingsRepository;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.UUID;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;

@Service
public class DisplayAudioService {
    public enum Action { OPENING, CLOSING, STOP, APPLY }

    public record Controls(UUID version, UUID commandId, Action command, int music, int effects,
                           boolean muted, boolean negative, boolean leader) {}

    private final CompetitionAccess access;
    private final CompetitionRepository competitions;
    private final CompetitionSettingsRepository settings;
    private final Controls defaults = new Controls(UUID.randomUUID(), null, Action.STOP, 40, 65, false, true, false);
    private long currentId;
    private Controls current;

    DisplayAudioService(CompetitionAccess access, CompetitionRepository competitions,
                        CompetitionSettingsRepository settings) {
        this.access = access;
        this.competitions = competitions;
        this.settings = settings;
    }

    // Only the current display needs transient controls. Restarting the server clears playback requests.
    public synchronized Controls controls(long id) {
        return currentId == id && current != null ? current : defaults;
    }

    @Transactional
    public void update(long actorId, long id, UUID version, Action action, int music, int effects,
                       boolean muted, boolean negative, boolean leader) {
        access.headmaster(actorId);
        var competition = access.lock(id);
        if (competitions.currentDisplay().filter(game -> game.getId() == id).isEmpty()) {
            throw new ServiceException(CONFLICT, "Select the current display competition");
        }
        var flags = settings.findById(id).orElseThrow();
        if (music < 0 || music > 100 || effects < 0 || effects > 100) {
            throw new ServiceException(INVALID_INPUT, "Volume must be between 0 and 100");
        }
        if (action == Action.OPENING || action == Action.CLOSING) {
            if (!flags.isSoundEnabled() || !flags.isCeremonyMusicEnabled() || muted
                    || competition.getLatestPublishedRevision() != null) {
                throw new ServiceException(CONFLICT, "Music is unavailable for this competition");
            }
        }
        synchronized (this) {
            var old = controls(id);
            if (!old.version().equals(version)) {
                throw new ServiceException(CONFLICT, "Reload the audio controls");
            }
            boolean apply = action == Action.APPLY;
            current = new Controls(UUID.randomUUID(), apply ? old.commandId() : UUID.randomUUID(),
                    apply ? old.command() : action, music, effects, muted, negative, leader);
            currentId = id;
        }
    }
}
