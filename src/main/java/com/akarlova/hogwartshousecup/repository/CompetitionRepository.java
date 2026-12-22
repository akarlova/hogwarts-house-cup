package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.Competition;
import com.akarlova.hogwartshousecup.entity.CompetitionStatus;
import jakarta.persistence.LockModeType;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

import java.util.Collection;
import java.util.Optional;

public interface CompetitionRepository extends JpaRepository<Competition, Long> {

    default Optional<Competition> currentDisplay() {
        return findFirstByStatusIn(java.util.Set.of(CompetitionStatus.IN_PROGRESS, CompetitionStatus.FINALIZING))
                .or(this::findFirstByLatestPublishedRevisionIsNotNullOrderByFinishedAtDescIdDesc)
                .or(() -> findFirstByStatusOrderByIdDesc(CompetitionStatus.CREATED));
    }

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select c from Competition c where c.id = :id")
    Optional<Competition> findForUpdate(@Param("id") long id);

    boolean existsByStatusIn(Collection<CompetitionStatus> statuses);

    Optional<Competition> findFirstByStatusIn(Collection<CompetitionStatus> statuses);

    Optional<Competition> findFirstByLatestPublishedRevisionIsNotNullOrderByFinishedAtDescIdDesc();

    Optional<Competition> findFirstByStatusOrderByIdDesc(CompetitionStatus status);
}
