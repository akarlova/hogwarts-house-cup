package com.akarlova.hogwartshousecup.entity;

import jakarta.persistence.Column;
import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.FetchType;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.JoinColumn;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.OneToMany;
import jakarta.persistence.Table;

import java.time.Instant;
import java.time.LocalDate;
import java.util.Collections;
import java.util.HashSet;
import java.util.Objects;
import java.util.Set;

@Entity
@Table(name = "competitions")
public class Competition {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(name = "game_date", nullable = false)
    private LocalDate gameDate;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private CompetitionStatus status = CompetitionStatus.CREATED;

    @Column(name = "started_at")
    private Instant startedAt;

    @Column(name = "finished_at")
    private Instant finishedAt;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "created_by", nullable = false, updatable = false)
    private User createdBy;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "finished_by")
    private User finishedBy;

    @Column(name = "event_sequence", nullable = false)
    private long eventSequence;

    @Column(name = "latest_published_revision")
    private Long latestPublishedRevision;

    @OneToMany(mappedBy = "competition", fetch = FetchType.LAZY)
    private Set<Activity> activities = new HashSet<>();

    protected Competition() {
    }

    public Competition(String name, LocalDate gameDate, User createdBy) {
        this.name = name;
        this.gameDate = gameDate;
        this.createdBy = createdBy;
    }

    public void updateDetails(String name, LocalDate gameDate) {
        requireStatus(CompetitionStatus.CREATED);
        this.name = name;
        this.gameDate = gameDate;
    }

    public void start(Instant startedAt) {
        requireStatus(CompetitionStatus.CREATED);
        this.startedAt = Objects.requireNonNull(startedAt);
        status = CompetitionStatus.IN_PROGRESS;
    }

    public void finishScoring() {
        requireStatus(CompetitionStatus.IN_PROGRESS);
        status = CompetitionStatus.FINALIZING;
    }

    public void markFinished(Instant finishedAt, User finishedBy, long publishedRevision) {
        requireStatus(CompetitionStatus.FINALIZING);
        Objects.requireNonNull(finishedAt);
        Objects.requireNonNull(finishedBy);
        if (publishedRevision <= 0 || (latestPublishedRevision != null && publishedRevision <= latestPublishedRevision)) {
            throw new IllegalArgumentException("Published revision must advance");
        }
        this.finishedAt = finishedAt;
        this.finishedBy = finishedBy;
        latestPublishedRevision = publishedRevision;
        status = CompetitionStatus.FINISHED;
    }

    public void reopenForCorrection() {
        requireStatus(CompetitionStatus.FINISHED);
        status = CompetitionStatus.FINALIZING;
    }

    private void requireStatus(CompetitionStatus expected) {
        if (status != expected) {
            throw new IllegalStateException("Expected competition status " + expected + " but was " + status);
        }
    }

    public Long getId() {
        return id;
    }

    public String getName() {
        return name;
    }

    public LocalDate getGameDate() {
        return gameDate;
    }

    public CompetitionStatus getStatus() {
        return status;
    }

    public Instant getStartedAt() {
        return startedAt;
    }

    public Instant getFinishedAt() {
        return finishedAt;
    }

    public User getCreatedBy() {
        return createdBy;
    }

    public User getFinishedBy() {
        return finishedBy;
    }

    public long getEventSequence() {
        return eventSequence;
    }

    public long nextEventSequence() {
        eventSequence = Math.incrementExact(eventSequence);
        return eventSequence;
    }

    public Long getLatestPublishedRevision() {
        return latestPublishedRevision;
    }

    public Set<Activity> getActivities() {
        return Collections.unmodifiableSet(activities);
    }
}
