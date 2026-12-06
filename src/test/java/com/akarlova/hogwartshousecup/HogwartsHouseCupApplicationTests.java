package com.akarlova.hogwartshousecup;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

@SpringBootTest
@ActiveProfiles("test")
class HogwartsHouseCupApplicationTests {

    private final JdbcTemplate jdbcTemplate;

    @Autowired
    HogwartsHouseCupApplicationTests(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    @Test
    void contextLoads() {
        assertEquals(
                Map.of("database_name", "hogwarts_house_cup_test", "role_name", "hogwarts_test"),
                jdbcTemplate.queryForMap("SELECT current_database() AS database_name, session_user AS role_name")
        );
    }

}
