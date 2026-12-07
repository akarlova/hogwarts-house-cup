package com.akarlova.hogwartshousecup.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.FetchType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.MapsId;
import jakarta.persistence.OneToOne;
import jakarta.persistence.Table;

@Entity
@Table(name = "competition_settings")
public class CompetitionSettings {

    @Id
    @Column(name = "competition_id")
    private Long id;

    @MapsId
    @OneToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "competition_id", nullable = false)
    private Competition competition;

    @Column(name = "sound_enabled", nullable = false)
    private boolean soundEnabled;

    @Column(name = "ceremony_music_enabled", nullable = false)
    private boolean ceremonyMusicEnabled;

    @Column(name = "gryffindor_team_label", length = 100)
    private String gryffindorTeamLabel;

    @Column(name = "slytherin_team_label", length = 100)
    private String slytherinTeamLabel;

    @Column(name = "ravenclaw_team_label", length = 100)
    private String ravenclawTeamLabel;

    @Column(name = "hufflepuff_team_label", length = 100)
    private String hufflepuffTeamLabel;

    protected CompetitionSettings() {
    }

    public CompetitionSettings(Competition competition) {
        this.competition = competition;
    }

    public void updatePresentation(boolean soundEnabled, boolean ceremonyMusicEnabled,
                                   String gryffindorTeamLabel, String slytherinTeamLabel,
                                   String ravenclawTeamLabel, String hufflepuffTeamLabel) {
        this.soundEnabled = soundEnabled;
        this.ceremonyMusicEnabled = ceremonyMusicEnabled;
        this.gryffindorTeamLabel = gryffindorTeamLabel;
        this.slytherinTeamLabel = slytherinTeamLabel;
        this.ravenclawTeamLabel = ravenclawTeamLabel;
        this.hufflepuffTeamLabel = hufflepuffTeamLabel;
    }

    public Long getId() {
        return id;
    }

    public Competition getCompetition() {
        return competition;
    }

    public boolean isSoundEnabled() {
        return soundEnabled;
    }

    public boolean isCeremonyMusicEnabled() {
        return ceremonyMusicEnabled;
    }

    public String getGryffindorTeamLabel() {
        return gryffindorTeamLabel;
    }

    public String getSlytherinTeamLabel() {
        return slytherinTeamLabel;
    }

    public String getRavenclawTeamLabel() {
        return ravenclawTeamLabel;
    }

    public String getHufflepuffTeamLabel() {
        return hufflepuffTeamLabel;
    }
}
