package com.akarlova.hogwartshousecup.service;

import com.akarlova.hogwartshousecup.entity.House;
import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.repository.HouseRepository;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.data.domain.Sort;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.validation.annotation.Validated;

import java.util.List;
import java.util.Set;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.NOT_FOUND;

@Service
@Validated
@Transactional(readOnly = true)
public class HouseService {

    public record Metadata(@NotBlank @Size(max = 64) String name, @NotBlank @Size(max = 100) String founder,
                           @NotBlank @Size(max = 160) String motto, @NotBlank @Size(max = 1000) String description,
                           @NotBlank @Pattern(regexp = "#[0-9a-fA-F]{6}") String primaryColor,
                           @NotBlank @Pattern(regexp = "#[0-9a-fA-F]{6}") String secondaryColor,
                           @Size(max = 255) @Pattern(regexp = "/images/[a-zA-Z0-9/_-]+\\.[a-zA-Z0-9]+") String crestImage,
                           @Size(max = 255) @Pattern(regexp = "/images/[a-zA-Z0-9/_-]+\\.[a-zA-Z0-9]+") String bannerImage,
                           @Size(max = 255) @Pattern(regexp = "/images/[a-zA-Z0-9/_-]+\\.[a-zA-Z0-9]+") String gemstoneImage,
                           @NotBlank @Size(max = 64) String gemstoneName) {
    }

    public record View(long id, HouseCode code, Metadata metadata) {
    }

    private static final String UNREFERENCED = """
            NOT EXISTS (SELECT 1 FROM users WHERE house_id = h.id)
            AND NOT EXISTS (SELECT 1 FROM activity_houses WHERE house_id = h.id)
            AND NOT EXISTS (SELECT 1 FROM point_transactions WHERE house_id = h.id)
            AND NOT EXISTS (SELECT 1 FROM competition_result_revisions)
            AND NOT EXISTS (SELECT 1 FROM score_events WHERE house_code = h.code)
            AND NOT EXISTS (SELECT 1 FROM point_operation_audit
                WHERE before_values ->> 'houseId' = CAST(h.id AS text)
                   OR after_values ->> 'houseId' = CAST(h.id AS text)
                   OR before_values -> 'houseIds' @> jsonb_build_array(h.id)
                   OR after_values -> 'houseIds' @> jsonb_build_array(h.id))
            """;

    private final HouseRepository houses;
    private final CompetitionAccess access;
    private final JdbcTemplate jdbc;

    HouseService(HouseRepository houses, CompetitionAccess access, JdbcTemplate jdbc) {
        this.houses = houses;
        this.access = access;
        this.jdbc = jdbc;
    }

    public List<View> list() {
        return houses.findAll(Sort.by("code")).stream().map(HouseService::view).toList();
    }

    public View read(long id) {
        return view(findHouse(id));
    }

    @Transactional
    public View create(long actorId, @NotNull HouseCode code, @NotNull @Valid Metadata input) {
        access.headmaster(actorId);
        if (houses.findByCode(code).isPresent()) {
            throw new ServiceException(CONFLICT, "House already exists");
        }
        try {
            return view(houses.saveAndFlush(new House(code, input.name(), input.founder(), input.motto(),
                    input.description(), input.primaryColor(), input.secondaryColor(), input.crestImage(),
                    input.bannerImage(), input.gemstoneImage(), input.gemstoneName())));
        } catch (DataIntegrityViolationException exception) {
            throw new ServiceException(CONFLICT, "House already exists");
        }
    }

    @Transactional
    public View update(long actorId, long id, @NotNull @Valid Metadata input) {
        access.headmaster(actorId);
        House house = findHouse(id);
        house.updateMetadata(input.name(), input.founder(), input.motto(), input.description(), input.primaryColor(),
                input.secondaryColor(), input.crestImage(), input.bannerImage(), input.gemstoneImage(), input.gemstoneName());
        return view(house);
    }

    public Set<Long> deletableHouseIds(long actorId) {
        access.headmaster(actorId);
        if (access.hasActiveCompetition()) {
            return Set.of();
        }
        return Set.copyOf(jdbc.queryForList("SELECT h.id FROM houses h WHERE " + UNREFERENCED, Long.class));
    }

    @Transactional
    public void delete(long actorId, long id) {
        access.headmaster(actorId);
        access.lockCatalogForDeletion();
        House house = findHouse(id);
        houses.flush();
        boolean eligible = Boolean.TRUE.equals(jdbc.queryForObject(
                "SELECT " + UNREFERENCED + " FROM houses h WHERE h.id = ?", Boolean.class, id));
        if (!eligible) {
            throw new ServiceException(CONFLICT, "House is referenced by another record");
        }
        houses.delete(house);
        try {
            houses.flush();
        } catch (DataIntegrityViolationException exception) {
            throw new ServiceException(CONFLICT, "House is referenced by another record");
        }
    }

    private House findHouse(long id) {
        return houses.findById(id).orElseThrow(() -> new ServiceException(NOT_FOUND, "House not found"));
    }

    private static View view(House house) {
        return new View(house.getId(), house.getCode(), new Metadata(house.getName(), house.getFounder(),
                house.getMotto(), house.getDescription(), house.getPrimaryColor(), house.getSecondaryColor(),
                house.getCrestImage(), house.getBannerImage(), house.getGemstoneImage(), house.getGemstoneName()));
    }
}
