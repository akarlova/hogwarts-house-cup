package com.akarlova.hogwartshousecup.entity;

public enum CompetitionStatus {
    CREATED,
    IN_PROGRESS,
    FINALIZING,
    FINISHED;

    public boolean allowsOrdinaryActivityCreation() {
        return this == CREATED || this == IN_PROGRESS;
    }
}
