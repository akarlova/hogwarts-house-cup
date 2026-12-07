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
import jakarta.persistence.JoinTable;
import jakarta.persistence.ManyToMany;
import jakarta.persistence.ManyToOne;
import jakarta.persistence.Table;

import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

@Entity
@Table(name = "activities")
public class Activity {

    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    @ManyToOne(fetch = FetchType.LAZY, optional = false)
    @JoinColumn(name = "competition_id", nullable = false, updatable = false)
    private Competition competition;

    @Column(nullable = false, length = 120)
    private String name;

    @Column(length = 2000)
    private String description;

    @Column(name = "max_points_per_house", nullable = false)
    private int maxPointsPerHouse;

    @Enumerated(EnumType.STRING)
    @Column(nullable = false, length = 16)
    private ActivityStatus status = ActivityStatus.PENDING;

    @Column(name = "tie_breaker", nullable = false, updatable = false)
    private boolean tieBreaker;

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "activity_houses",
            joinColumns = @JoinColumn(name = "activity_id"),
            inverseJoinColumns = @JoinColumn(name = "house_id"))
    private Set<House> houses = new HashSet<>();

    @ManyToMany(fetch = FetchType.LAZY)
    @JoinTable(name = "activity_professors",
            joinColumns = @JoinColumn(name = "activity_id"),
            inverseJoinColumns = @JoinColumn(name = "user_id"))
    private Set<User> professors = new HashSet<>();

    protected Activity() {
    }

    public Activity(Competition competition, String name, String description, int maxPointsPerHouse,
                    Set<House> houses, Set<User> professors) {
        this(competition, name, description, maxPointsPerHouse, houses, professors, false);
    }

    public Activity(Competition competition, String name, String description, int maxPointsPerHouse,
                    Set<House> houses, Set<User> professors, boolean tieBreaker) {
        this.competition = competition;
        this.tieBreaker = tieBreaker;
        updateDetails(name, description, maxPointsPerHouse);
        this.houses.addAll(houses);
        this.professors.addAll(professors);
    }

    public void updateDetails(String name, String description, int maxPointsPerHouse) {
        this.name = name;
        this.description = description;
        this.maxPointsPerHouse = maxPointsPerHouse;
    }

    public void replaceParticipatingHouses(Set<House> houses) {
        Set<House> replacement = Set.copyOf(houses);
        this.houses.clear();
        this.houses.addAll(replacement);
    }

    public void replaceAssignedProfessors(Set<User> professors) {
        Set<User> replacement = Set.copyOf(professors);
        this.professors.clear();
        this.professors.addAll(replacement);
    }

    public void start() {
        if (status != ActivityStatus.PENDING) {
            throw new IllegalStateException("Only pending activities can start");
        }
        status = ActivityStatus.IN_PROGRESS;
    }

    public void complete() {
        if (status != ActivityStatus.IN_PROGRESS) {
            throw new IllegalStateException("Only activities in progress can be completed");
        }
        status = ActivityStatus.COMPLETED;
    }

    public Long getId() {
        return id;
    }

    public Competition getCompetition() {
        return competition;
    }

    public String getName() {
        return name;
    }

    public String getDescription() {
        return description;
    }

    public int getMaxPointsPerHouse() {
        return maxPointsPerHouse;
    }

    public ActivityStatus getStatus() {
        return status;
    }

    public boolean isTieBreaker() {
        return tieBreaker;
    }

    public Set<House> getHouses() {
        return Collections.unmodifiableSet(houses);
    }

    public Set<User> getProfessors() {
        return Collections.unmodifiableSet(professors);
    }
}
