package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.Competition;
import org.springframework.data.jpa.repository.JpaRepository;

public interface CompetitionRepository extends JpaRepository<Competition, Long> {
}
