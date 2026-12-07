package com.akarlova.hogwartshousecup.repository;

import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.Test;
import org.postgresql.util.PSQLException;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.annotation.Transactional;

import java.util.EnumSet;
import java.util.List;
import java.util.stream.Collectors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

@SpringBootTest
@ActiveProfiles("test")
class HouseRepositoryTests {

    private final HouseRepository houses;
    private final EntityManager entityManager;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    HouseRepositoryTests(HouseRepository houses, EntityManager entityManager, JdbcTemplate jdbcTemplate) {
        this.houses = houses;
        this.entityManager = entityManager;
        this.jdbcTemplate = jdbcTemplate;
    }

    @Test
    void loadsFourCanonicalHouses() {
        List<House> seededHouses = houses.findAll();
        assertEquals(4, seededHouses.size());
        assertEquals(EnumSet.allOf(HouseCode.class),
                seededHouses.stream().map(House::getCode).collect(Collectors.toSet()));

        House slytherin = houses.findByCode(HouseCode.SLYTHERIN).orElseThrow();
        assertEquals("Slytherin", slytherin.getName());
        assertEquals("Salazar Slytherin", slytherin.getFounder());
        assertEquals("Ambition · Cunning · Resourcefulness", slytherin.getMotto());
        assertEquals("Slytherin values ambition, resourcefulness, and resolve.", slytherin.getDescription());
        assertEquals("#1A472A", slytherin.getPrimaryColor());
        assertEquals("#C0C0C0", slytherin.getSecondaryColor());
        assertEquals("Emerald", slytherin.getGemstoneName());
        assertNull(slytherin.getCrestImage());
        assertNull(slytherin.getBannerImage());
        assertNull(slytherin.getGemstoneImage());
    }

    @Test
    @Transactional
    void updatesMetadataWithoutChangingIdentity() {
        House house = houses.findByCode(HouseCode.RAVENCLAW).orElseThrow();
        Long id = house.getId();

        house.updateMetadata("Ravenclaw", "Rowena Ravenclaw", "Wisdom · Wit · Learning",
                "Updated description", "#102040", "#946B2D", "/images/houses/ravenclaw.webp",
                null, null, "Sapphire");
        houses.flush();
        entityManager.clear();

        House reloaded = houses.findById(id).orElseThrow();
        assertEquals(id, reloaded.getId());
        assertEquals(HouseCode.RAVENCLAW, reloaded.getCode());
        assertEquals("Updated description", reloaded.getDescription());
        assertEquals("#102040", reloaded.getPrimaryColor());
        assertEquals("/images/houses/ravenclaw.webp", reloaded.getCrestImage());
    }

    @Test
    @Transactional
    void rejectsDuplicateHouseCode() {
        House duplicate = new House(HouseCode.GRYFFINDOR, "Gryffindor", "Godric Gryffindor",
                "Courage", "Duplicate code probe", "#740001", "#D3A625", null, null, null, "Ruby");

        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> houses.saveAndFlush(duplicate));
        PSQLException cause = assertInstanceOf(PSQLException.class, exception.getMostSpecificCause());
        assertEquals("23505", cause.getSQLState());
        assertEquals("houses_code_uk", cause.getServerErrorMessage().getConstraint());
    }

    @Test
    @Transactional
    void rejectsUnsupportedHouseCode() {
        DataIntegrityViolationException exception = assertThrows(DataIntegrityViolationException.class,
                () -> jdbcTemplate.update("""
                        INSERT INTO houses (
                            code, name, founder, motto, description, primary_color, secondary_color, gemstone_name
                        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                        """, "UNSUPPORTED", "Unknown", "Unknown", "Courage", "Invalid code probe",
                        "#740001", "#D3A625", "Ruby"));
        PSQLException cause = assertInstanceOf(PSQLException.class, exception.getMostSpecificCause());
        assertEquals("23514", cause.getSQLState());
        assertEquals("houses_code_ck", cause.getServerErrorMessage().getConstraint());
    }
}
