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
import jakarta.persistence.Table;

import java.time.Instant;

@Entity
@Table(name = "point_transactions")
public class PointTransaction {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "competition_id", nullable = false, updatable = false)
    private Competition competition;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "activity_id", updatable = false)
    private Activity activity;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "house_id", nullable = false, updatable = false)
    private House house;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "author_id", nullable = false, updatable = false)
    private User user;

    @Column(name = "delta_points", nullable = false)
    private long deltaPoints;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 20, updatable = false)
    private PointTransactionType type;

    @Column(length = 1000)
    private String comment;

    @Column(name = "created_at", nullable = false, updatable = false)
    private Instant createdAt;

    @Column(name = "updated_at")
    private Instant updatedAt;

    @ManyToOne(fetch = FetchType.LAZY)
    @JoinColumn(name = "updated_by")
    private User updatedBy;

    protected PointTransaction() {
    }

    public PointTransaction(Competition competition, Activity activity, House house, User user,
                            long deltaPoints, PointTransactionType type, String comment) {
        this.competition = competition;
        this.activity = activity;
        this.house = house;
        this.user = user;
        this.deltaPoints = deltaPoints;
        this.type = type;
        this.comment = comment;
        this.createdAt = Instant.now();
    }

    public Long getId() {
        return id;
    }

    public void recordCorrection(long deltaPoints, Instant updatedAt, User updatedBy) {
        this.deltaPoints = deltaPoints;
        this.updatedAt = updatedAt;
        this.updatedBy = updatedBy;
    }

    public Competition getCompetition() {
        return competition;
    }

    public Activity getActivity() {
        return activity;
    }

    public House getHouse() {
        return house;
    }

    public User getUser() {
        return user;
    }

    public long getDeltaPoints() {
        return deltaPoints;
    }

    public PointTransactionType getType() {
        return type;
    }

    public String getComment() {
        return comment;
    }

    public Instant getCreatedAt() {
        return createdAt;
    }

    public Instant getUpdatedAt() {
        return updatedAt;
    }

    public User getUpdatedBy() {
        return updatedBy;
    }
}
