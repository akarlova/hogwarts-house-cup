package com.akarlova.hogwartshousecup.security;

import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.entity.UserStatus;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import com.akarlova.hogwartshousecup.service.ServiceException;
import com.akarlova.hogwartshousecup.service.UserService;
import jakarta.servlet.http.Cookie;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.DefaultApplicationArguments;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.core.context.SecurityContext;
import org.springframework.session.FindByIndexNameSessionRepository;
import org.springframework.session.Session;
import org.springframework.session.web.http.DefaultCookieSerializer;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import tools.jackson.databind.json.JsonMapper;

import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.CONFLICT;
import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.FORBIDDEN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class SecurityIntegrationTests {

    private static final String HEADMASTER = "stage41-security-head";
    private static final String PROFESSOR = "stage41-security-prof";
    private static final String REJECTED = "stage41-security-rejected";
    private static final String INITIAL = "Synthetic-initial-1";
    private static final String UPDATED = "Synthetic-changed-2";

    private record Browser(Cookie session, String header, String token) {
    }

    @Test
    void concurrentRegistrationsShareTheNormalizedUsernameConstraint() throws Exception {
        CountDownLatch ready = new CountDownLatch(2);
        CountDownLatch go = new CountDownLatch(1);
        try (var workers = Executors.newFixedThreadPool(2)) {
            var first = workers.submit(registrationAttempt(PROFESSOR, ready, go));
            var second = workers.submit(registrationAttempt(" " + PROFESSOR.toUpperCase(java.util.Locale.ROOT), ready, go));
            boolean started = ready.await(10, TimeUnit.SECONDS);
            go.countDown();
            assertTrue(started);
            assertEquals(1, first.get(15, TimeUnit.SECONDS) + second.get(15, TimeUnit.SECONDS));
        }
        assertEquals(1, repository.findByNormalizedUsername(PROFESSOR).size());
    }

    private Callable<Integer> registrationAttempt(String username, CountDownLatch ready, CountDownLatch go) {
        return () -> {
            ready.countDown();
            assertTrue(go.await(10, TimeUnit.SECONDS));
            try {
                users.register(new UserService.Registration(username, INITIAL, INITIAL, null));
                return 1;
            } catch (ServiceException error) {
                assertEquals(CONFLICT, error.getKind());
                return 0;
            }
        };
    }

    private final MockMvc mvc;
    private final JsonMapper json;
    private final JdbcTemplate jdbc;
    private final UserRepository repository;
    private final UserService users;
    private final PasswordEncoder encoder;
    private final FindByIndexNameSessionRepository<? extends Session> sessions;
    private final Set<String> sessionIds = new HashSet<>();

    @Autowired
    SecurityIntegrationTests(MockMvc mvc, JsonMapper json, JdbcTemplate jdbc, UserRepository repository,
                             UserService users, PasswordEncoder encoder,
                             FindByIndexNameSessionRepository<? extends Session> sessions) {
        this.mvc = mvc;
        this.json = json;
        this.jdbc = jdbc;
        this.repository = repository;
        this.users = users;
        this.encoder = encoder;
        this.sessions = sessions;
    }

    @AfterEach
    void cleanup() {
        sessionIds.forEach(sessions::deleteById);
        jdbc.update("DELETE FROM users WHERE username IN (?, ?, ?)", HEADMASTER, PROFESSOR, REJECTED);
    }

    @Test
    void bootstrapAndMandatoryPasswordChangeRevokeEveryJdbcSession() throws Exception {
        var error = assertThrows(IllegalStateException.class, () -> users.initializeHeadmaster(HEADMASTER, "", true));
        assertTrue(error.getMessage().contains("HEADMASTER_PASSWORD"));
        new HeadmasterBootstrap(users, HEADMASTER, INITIAL, true).run(new DefaultApplicationArguments());
        var stored = repository.findByUsername(HEADMASTER).orElseThrow();
        assertEquals(UserRole.HEADMASTER, stored.getRole());
        assertEquals(UserStatus.APPROVED, stored.getStatus());
        assertTrue(stored.isMustChangePassword());
        assertNotEquals(INITIAL, stored.getPasswordHash());
        assertTrue(encoder.matches(INITIAL, stored.getPasswordHash()));
        new HeadmasterBootstrap(users, "unused-bootstrap-name", UPDATED, true).run(new DefaultApplicationArguments());
        assertEquals(1L, repository.countByRole(UserRole.HEADMASTER));
        assertEquals(stored.getPasswordHash(), repository.findById(stored.getId()).orElseThrow().getPasswordHash());

        Browser first = login("  STAGE41-SECURITY-HEAD  ", INITIAL, true);
        Browser second = login(HEADMASTER, INITIAL, true);
        assertEquals(2L, sessionCount(HEADMASTER));
        assertEquals(2L, jdbc.queryForObject("""
                SELECT count(*) FROM spring_session s JOIN spring_session_attributes a ON a.session_primary_id=s.primary_id
                WHERE s.principal_name = ? AND a.attribute_name = 'SPRING_SECURITY_CONTEXT'
                """, Long.class, HEADMASTER));
        sessions.findByPrincipalName(HEADMASTER).values().forEach(session -> {
            SecurityContext context = session.getAttribute("SPRING_SECURITY_CONTEXT");
            assertNull(((AccountPrincipal) context.getAuthentication().getPrincipal()).getPassword());
        });
        mvc.perform(get("/api/auth/me").cookie(first.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(stored.getId()))
                .andExpect(jsonPath("$.mustChangePassword").value(true))
                .andExpect(jsonPath("$.passwordHash").doesNotExist());
        mvc.perform(get("/api/users").cookie(first.session())).andExpect(status().isForbidden());
        change(first, Map.of("currentPassword", INITIAL, "newPassword", UPDATED,
                "passwordConfirmation", "different"), 400);
        change(first, Map.of("currentPassword", "incorrect", "newPassword", UPDATED,
                "passwordConfirmation", UPDATED), 403);
        mvc.perform(post("/api/auth/password").cookie(first.session()).contentType(MediaType.APPLICATION_JSON)
                .content(passwordChange())).andExpect(status().isForbidden());

        change(first, Map.of("currentPassword", INITIAL, "newPassword", UPDATED,
                "passwordConfirmation", UPDATED, "actorId", -1), 204);
        assertEquals(0L, sessionCount(HEADMASTER));
        mvc.perform(get("/api/auth/me").cookie(first.session())).andExpect(status().isUnauthorized());
        mvc.perform(get("/api/auth/me").cookie(second.session())).andExpect(status().isUnauthorized());
        login(HEADMASTER, INITIAL, false);
        Browser fresh = login(HEADMASTER, UPDATED, true);
        mvc.perform(get("/api/auth/me").cookie(fresh.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.mustChangePassword").value(false));
        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        assertFalse(repository.findById(stored.getId()).orElseThrow().isMustChangePassword());
        assertTrue(encoder.matches(UPDATED, repository.findById(stored.getId()).orElseThrow().getPasswordHash()));
        mvc.perform(post("/logout").cookie(fresh.session()).header(fresh.header(), fresh.token()))
                .andExpect(redirectedUrl("/login?logout"));
        assertEquals(0L, sessionCount(HEADMASTER));
        mvc.perform(get("/api/auth/me").cookie(fresh.session())).andExpect(status().isUnauthorized());
    }

    @Test
    void approvalEnablesLoginAndDisableOrDeleteRevokesPersistedSessions() throws Exception {
        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        long actorId = repository.findByUsername(HEADMASTER).orElseThrow().getId();
        mvc.perform(get("/api/users")).andExpect(status().isUnauthorized());
        remember(mvc.perform(post("/api/users/1/approve")).andExpect(status().isUnauthorized()).andReturn());
        mvc.perform(get("/admin/users")).andExpect(redirectedUrl("/login"));
        remember(mvc.perform(get("/login")).andExpect(status().isOk()).andReturn());
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env")).andExpect(redirectedUrl("/login"));

        remember(mvc.perform(post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
                .content(registration(PROFESSOR, INITIAL))).andExpect(status().isForbidden()).andReturn());
        register(" " + PROFESSOR.toUpperCase(java.util.Locale.ROOT) + " ", INITIAL, 201);
        var pending = repository.findByUsername(PROFESSOR).orElseThrow();
        assertEquals(UserStatus.PENDING_APPROVAL, pending.getStatus());
        assertEquals(UserRole.PROFESSOR, pending.getRole());
        assertTrue(encoder.matches(INITIAL, pending.getPasswordHash()));
        register(PROFESSOR, INITIAL, 409);
        register("a", "short", 400);
        login(PROFESSOR, INITIAL, false);
        register(REJECTED, INITIAL, 201);
        users.reject(actorId, repository.findByUsername(REJECTED).orElseThrow().getId());
        login(REJECTED, INITIAL, false);

        users.approve(actorId, pending.getId());
        login(PROFESSOR, "incorrect", false);
        Browser active = login(PROFESSOR, INITIAL, true);
        mvc.perform(get("/api/auth/me").cookie(active.session())).andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(pending.getId()));
        mvc.perform(get("/api/users").cookie(active.session())).andExpect(status().isForbidden());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class,
                () -> users.disable(pending.getId(), actorId)).getKind());
        assertEquals(FORBIDDEN, assertThrows(ServiceException.class, () -> users.delete(actorId, actorId)).getKind());

        users.disable(actorId, pending.getId());
        assertEquals(0L, sessionCount(PROFESSOR));
        mvc.perform(get("/api/auth/me").cookie(active.session())).andExpect(status().isUnauthorized());
        login(PROFESSOR, INITIAL, false);
        assertEquals(UserService.Deletion.DELETED, users.delete(actorId, pending.getId()));
        assertTrue(repository.findById(pending.getId()).isEmpty());

        register(PROFESSOR, INITIAL, 201);
        long recreated = repository.findByUsername(PROFESSOR).orElseThrow().getId();
        users.approve(actorId, recreated);
        Browser toDelete = login(PROFESSOR, INITIAL, true);
        assertEquals(1L, sessionCount(PROFESSOR));
        assertEquals(UserService.Deletion.DELETED, users.delete(actorId, recreated));
        assertEquals(0L, sessionCount(PROFESSOR));
        mvc.perform(get("/api/auth/me").cookie(toDelete.session())).andExpect(status().isUnauthorized());
    }

    @Test
    void rejectsAStaleSessionEvenIfItsAccountWasChangedOutsideTheRevocationFlow() throws Exception {
        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        long headmasterId = repository.findByUsername(HEADMASTER).orElseThrow().getId();
        long professorId = users.register(new UserService.Registration(PROFESSOR, INITIAL, INITIAL, null)).id();
        users.approve(headmasterId, professorId);
        Browser browser = login(PROFESSOR, INITIAL, true);

        jdbc.update("UPDATE users SET status = 'REJECTED' WHERE id = ?", professorId);
        assertEquals(1L, sessionCount(PROFESSOR));
        mvc.perform(get("/api/auth/me").cookie(browser.session())).andExpect(status().isUnauthorized());
        assertEquals(0L, sessionCount(PROFESSOR));
    }


    @Test
    void businessApiValidatesAndPublishesTheConfirmedPreviewThroughJdbcSessions() throws Exception {
        assertEquals("hogwarts_house_cup_test", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals("hogwarts_test", jdbc.queryForObject("SELECT current_user", String.class));
        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        long headmaster = repository.findByUsername(HEADMASTER).orElseThrow().getId();
        Browser restricted = login(HEADMASTER, INITIAL, true);
        mvc.perform(get("/v3/api-docs").cookie(restricted.session())).andExpect(status().isForbidden());
        mvc.perform(get("/api/competitions").cookie(restricted.session())).andExpect(status().isForbidden());
        change(restricted, Map.of("currentPassword", INITIAL, "newPassword", UPDATED,
                "passwordConfirmation", UPDATED), 204);
        Browser admin = login(HEADMASTER, UPDATED, true);
        long professorId = users.register(new UserService.Registration(PROFESSOR, INITIAL, INITIAL, null)).id();
        long competition = 0;
        try {
            api(post("/api/users/{id}/approve", professorId), admin, 200);
            Browser professor = login(PROFESSOR, INITIAL, true);
            mvc.perform(get("/v3/api-docs")).andExpect(redirectedUrl("/login"));
            mvc.perform(get("/swagger-ui/index.html").cookie(professor.session())).andExpect(status().isForbidden());
            var swagger = mvc.perform(get("/swagger-ui/index.html").cookie(admin.session()))
                    .andExpect(status().isOk()).andReturn();
            mvc.perform(get("/swagger-ui/swagger-initializer.js").cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                            .string(org.hamcrest.Matchers.containsString("SWAGGER-CSRF")));
            String swaggerToken = swagger.getResponse().getCookie("SWAGGER-CSRF").getValue();
            mvc.perform(get("/v3/api-docs.yaml").cookie(professor.session())).andExpect(status().isForbidden());
            mvc.perform(get("/v3/api-docs").cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(jsonPath("$.info.title").value("Hogwarts House Cup API"))
                    .andExpect(jsonPath("$.paths['/api/competitions/{id}/reveal'].post").exists())
                    .andExpect(jsonPath("$.paths['/api/activities/{id}/results'].post").exists())
                    .andExpect(jsonPath("$.paths['/api/point-transactions'].post.responses['201']").exists())
                    .andExpect(jsonPath("$.paths['/api/display/events'].get").exists());

            mvc.perform(get("/api/competitions")).andExpect(status().isUnauthorized());
            api(get("/api/competitions").param("sort", "createdBy.passwordHash,asc"), admin, 400);
            api(get("/api/competitions/9223372036854775807"), admin, 404);
            var details = Map.of("name", "Stage 4.2 MockMvc", "gameDate", "2026-12-24");
            api(body(post("/api/competitions"), details), professor, 403);
            mvc.perform(body(post("/api/competitions").cookie(admin.session()), details)).andExpect(status().isForbidden());
            var created = mvc.perform(body(post("/api/competitions").cookie(admin.session())
                    .header(admin.header(), swaggerToken), details)).andExpect(status().isCreated()).andReturn();
            competition = response(created).get("id").asLong();
            String path = "/api/competitions/" + competition;
            assertEquals(path, created.getResponse().getHeader("Location"));
            api(get(path), professor, 200);
            api(body(put(path), Map.of("name", "Winter Cup", "gameDate", "2026-12-24")), admin, 200);

            long draft = response(api(body(post("/api/competitions"), details), admin, 201)).get("id").asLong();
            api(delete("/api/competitions/{id}", draft), admin, 204);
            api(get("/api/competitions/{id}", draft), admin, 404);
            long house = jdbc.queryForObject("SELECT id FROM houses WHERE code = 'GRYFFINDOR'", Long.class);
            var activity = response(api(body(post(path + "/activities"), Map.of("details",
                    Map.of("name", "Winter Quiz", "maxPointsPerHouse", 10), "houseIds", java.util.List.of(house))),
                    admin, 201)).get("activity");
            String activityPath = "/api/activities/" + activity.get("id").asLong();
            api(get(path + "/start"), admin, 405);
            api(post(path + "/start"), admin, 200);
            api(post(activityPath + "/start").param("competitionId", Long.toString(competition)), professor, 200);
            var invalidScore = api(body(post(activityPath + "/results").param("competitionId", Long.toString(competition)),
                    Map.of("scores", java.util.List.of(Map.of("houseId", house)))), professor, 400);
            assertEquals("scores[0].points", response(invalidScore).get("errors").get(0).get("field").asText());
            api(body(post(activityPath + "/results").param("competitionId", Long.toString(competition)),
                    Map.of("scores", java.util.List.of(Map.of("houseId", house, "points", 0)))), professor, 200);

            api(body(post("/api/point-transactions"), adjustment(competition, house, "BONUS", "x".repeat(129), headmaster)),
                    professor, 400);
            api(body(post("/api/point-transactions"), adjustment(competition, house, "UNKNOWN", "bad-type", headmaster)),
                    professor, 400);
            api(post("/api/point-transactions").contentType(MediaType.APPLICATION_JSON).content("{"), professor, 400);
            api(body(post("/api/point-transactions"), adjustment(competition, house, "HEADMASTER_BONUS", "forbidden", headmaster)),
                    professor, 403);
            var bonus = adjustment(competition, house, "BONUS", "winter-bonus", headmaster);
            var receipt = api(body(post("/api/point-transactions"), bonus), professor, 201);
            var point = response(api(get(receipt.getResponse().getHeader("Location")), professor, 200));
            assertEquals(professorId, point.get("authorId").asLong());
            assertTrue(response(api(body(post("/api/point-transactions"), bonus), professor, 200)).get("replayed").asBoolean());

            api(body(post(path + "/finish-scoring"), Map.of("acknowledgeUnfinished", false)), professor, 403);
            api(body(post(path + "/finish-scoring"), Map.of("acknowledgeUnfinished", false)), admin, 200);
            api(get(path + "/result-preview"), professor, 403);
            long stale = response(api(get(path + "/result-preview"), admin, 200)).get("sequence").asLong();
            api(body(post("/api/point-transactions"), adjustment(competition, house, "HEADMASTER_BONUS", "final-bonus", headmaster)),
                    admin, 201);
            api(body(post(path + "/reveal"), Map.of("previewSequence", stale)), admin, 409);
            mvc.perform(get("/api/display/result").param("competitionId", Long.toString(competition)))
                    .andExpect(status().isNotFound());
            long fresh = response(api(get(path + "/result-preview"), admin, 200)).get("sequence").asLong();
            api(body(post(path + "/reveal"), Map.of("previewSequence", fresh)), admin, 200);
            api(get(path + "/results/revisions/1"), professor, 200);
            api(get("/api/statistics/houses"), professor, 200);
            mvc.perform(get("/api/display/state")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.competitionId").value(competition))
                    .andExpect(jsonPath("$.publishedResult.outcome.scores.GRYFFINDOR").value(10));
            mvc.perform(get("/api/display/events").param("competitionId", Long.toString(competition))
                            .param("after", Long.toString(fresh)).param("limit", "1")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.events[0].kind").value("RESULT_PUBLISHED"))
                    .andExpect(jsonPath("$.nextCursor").value(fresh + 1));
            api(body(post(path + "/correct-final-results"), Map.of("reason", "Correct the final tally")), admin, 204);
            mvc.perform(get("/api/display/result").param("competitionId", Long.toString(competition)))
                    .andExpect(status().isOk()).andExpect(jsonPath("$.revision").value(1));
        } finally {
            cleanCompetition(competition);
        }
    }


    @Test
    void ceremonyPreviewRendersPublicFixturesWithoutChangingCompetitionState() throws Exception {
        String route = "/display/result/preview";
        String stateBefore = mvc.perform(get("/api/display/state")).andReturn().getResponse().getContentAsString();
        String all = mvc.perform(get(route)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        assertEquals(all, mvc.perform(get(route).param("scenario", "all")).andReturn().getResponse().getContentAsString());
        assertEquals(all, mvc.perform(get(route).param("scenario", "<script>")).andReturn().getResponse().getContentAsString());
        assertEquals(all, mvc.perform(get(route).param("animation", "<script>")).andReturn().getResponse().getContentAsString());

        assertCeremony("single", "SLYTHERIN", "WINS THE HOUSE CUP!", "Ambition leads to victory.", 1,
                new int[]{430, 410, 425, 470}, new boolean[]{false, false, false, true});
        assertCeremony("shared-two", "GRYFFINDOR AND SLYTHERIN", "SHARE THE HOUSE CUP!", "Two houses. One shared triumph.", 2,
                new int[]{460, 420, 435, 460}, new boolean[]{true, false, false, true});
        assertCeremony("shared-three", "GRYFFINDOR, RAVENCLAW AND SLYTHERIN", "SHARE THE HOUSE CUP!",
                "Three houses. One shared triumph.", 3,
                new int[]{455, 420, 455, 455}, new boolean[]{true, false, true, true});
        assertCeremony("all", "Four Houses.", "One Company.", "FRIENDSHIP WINS", 4,
                new int[]{150, 150, 150, 150}, new boolean[]{true, true, true, true});
        mvc.perform(get(route)).andExpect(html("One Hogwarts."))
                .andExpect(html("The greatest magic is the magic that unites us."));

        var scenarios = java.util.List.of("single", "shared-two", "shared-three", "all");
        for (int index = 0; index < scenarios.size(); index++) {
            String page = mvc.perform(get(route).param("scenario", scenarios.get(index))
                            .param("animation", "awakening").header("Accept-Language", "ru"))
                    .andExpect(status().isOk()).andExpect(html("lang=\"en\""))
                    .andExpect(html("/css/ceremony-awakening.css")).andExpect(html("/js/ceremony-awakening.js"))
                    .andExpect(html("class=\"awakening-energy-back\"")).andExpect(html("class=\"awakening-energy-front\""))
                    .andExpect(html("The moment has come...")).andExpect(noHtml("data-awakening-phase"))
                    .andExpect(noHtml("ceremony-reveal.css")).andExpect(noHtml("data-reveal="))
                    .andReturn().getResponse().getContentAsString();
            assertEquals(index + 1L, java.util.regex.Pattern.compile("class=\"stream-halo\"")
                    .matcher(page).results().count());
        }

        mvc.perform(get(route).param("scenario", "all").param("animation", "full").param("lang", "ru"))
                .andExpect(html("data-reveal=\"four-houses\">Four Houses."))
                .andExpect(html("data-reveal=\"one-hogwarts\">One Hogwarts."))
                .andExpect(html("data-reveal=\"one-company\">One Company."))
                .andExpect(html("The greatest magic is the magic that unites us."))
                .andExpect(noHtml("data-reveal=\"decorations\""));
        mvc.perform(get("/display/result")).andExpect(status().isOk()).andExpect(noHtml("ceremony-preview.css"));
        assertEquals(stateBefore, mvc.perform(get("/api/display/state")).andReturn().getResponse().getContentAsString());
    }

    private void assertCeremony(String scenario, String announcement, String subtitle, String footer,
                                int winnerCount, int[] points, boolean[] winners) throws Exception {
        for (String animation : java.util.List.of("", "full")) {
            boolean full = "full".equals(animation);
            String page = mvc.perform(get("/display/result/preview").param("scenario", scenario)
                        .param("animation", animation).param("lang", "ru").header("Accept-Language", "ru"))
                .andExpect(status().isOk()).andExpect(html("lang=\"en\""))
                .andExpect(html("HOGWARTS HOUSE CUP 2026"))
                .andExpect(html(announcement)).andExpect(html(subtitle)).andExpect(html(footer))
                .andExpect(html("data-winner-count=\"" + winnerCount + "\""))
                .andExpect(full ? html("/js/ceremony-awakening.js") : noHtml("<script"))
                .andExpect(full ? html("/css/ceremony-reveal.css") : noHtml("data-reveal="))
                .andExpect(full && winnerCount < 4 ? html("data-reveal=\"decorations\"") : noHtml("data-reveal=\"decorations\""))
                .andExpect(noHtml("<nav"))
                .andReturn().getResponse().getContentAsString();

            var scores = java.util.regex.Pattern.compile(
                    "<li data-house=\"([A-Z]+)\" data-winner=\"(true|false)\">.*?"
                            + "<strong class=\"score-value\"[^>]*>(-?\\d+)</strong>",
                    java.util.regex.Pattern.DOTALL).matcher(page);
            var codes = java.util.List.of("GRYFFINDOR", "HUFFLEPUFF", "RAVENCLAW", "SLYTHERIN");
            for (int index = 0; index < codes.size(); index++) {
                org.junit.jupiter.api.Assertions.assertTrue(scores.find());
                assertEquals(codes.get(index), scores.group(1));
                assertEquals(Boolean.toString(winners[index]), scores.group(2));
                assertEquals(Integer.toString(points[index]), scores.group(3));
            }
            org.junit.jupiter.api.Assertions.assertFalse(scores.find());
        }
    }

    @Test
    void ceremonyPreviewLanguageIsExplicitAndOnlyTranslatesTheFourUnityLines() throws Exception {
        var path = "/display/result/preview";
        mvc.perform(get(path).param("scenario", "all").param("animation", "full")
                        .param("lang", "ru").header("Accept-Language", "ru"))
                .andExpect(status().isOk()).andExpect(html("Four Houses.")).andExpect(noHtml("Четыре факультета"));
        mvc.perform(get(path).param("scenario", "all").param("animation", "full")
                        .param("ceremonyLanguage", "RU"))
                .andExpect(status().isOk())
                .andExpect(html("Четыре факультета")).andExpect(html("Один Хогвартс"))
                .andExpect(html("Одна компания"))
                .andExpect(html("Самая великая магия — та, что объединяет нас."))
                .andExpect(html("data-shimmer-text=\"Одна компания\""))
                .andExpect(html("FRIENDSHIP WINS")).andExpect(html("HOGWARTS HOUSE CUP 2026"));
        mvc.perform(get(path).param("scenario", "single").param("ceremonyLanguage", "RU"))
                .andExpect(status().isOk()).andExpect(html("WINS THE HOUSE CUP!"))
                .andExpect(noHtml("Четыре факультета"));
        mvc.perform(get(path).param("ceremonyLanguage", "DE")).andExpect(status().isBadRequest());
    }

    @Test
    void mvcAccountsRenderFormsAndRevokeSessionsAfterMandatoryAndVoluntaryChanges() throws Exception {
        mvc.perform(get("/")).andExpect(status().isOk()).andExpect(html("Hogwarts House Cup"));
        mvc.perform(get("/houses")).andExpect(status().isOk()).andExpect(html("Gryffindor"));
        mvc.perform(get("/display")).andExpect(status().isOk()).andExpect(html("/js/display-live.js"))
                .andExpect(html("data-state-url=\"/api/display/state\"")).andExpect(html("class=\"leader-light\""))
                .andExpect(noHtml("<nav"));
        mvc.perform(get("/api/display/state")).andExpect(status().isNoContent());
        mvc.perform(get("/display/preview")).andExpect(status().isOk())
                .andExpect(html("Static preview")).andExpect(html("/js/display-preview.js"))
                .andExpect(noHtml("<nav")).andExpect(noHtml("language-switch"))
                .andExpect(noHtml("/js/display-live.js")).andExpect(noHtml("class=\"leader-light\""));
        mvc.perform(get("/admin")).andExpect(redirectedUrl("/login"));
        remember(mvc.perform(get("/login")).andExpect(status().isOk()).andExpect(html("name=\"_csrf\"")).andReturn());

        Browser visitor = csrf(null);
        api(post("/register"), visitor, 400);
        mvc.perform(post("/register").cookie(visitor.session()).header(visitor.header(), visitor.token())
                        .param("username", "preserved-name").param("password", INITIAL))
                .andExpect(status().isBadRequest()).andExpect(html("must not be blank"))
                .andExpect(html("preserved-name"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(INITIAL))));
        mvc.perform(post("/register").cookie(visitor.session()).header(visitor.header(), visitor.token())
                        .param("username", PROFESSOR).param("password", INITIAL).param("passwordConfirmation", INITIAL))
                .andExpect(redirectedUrl("/registration-pending"));
        mvc.perform(get("/registration-pending")).andExpect(status().isOk()).andExpect(html("pending approval"));
        login(PROFESSOR, INITIAL, false);
        mvc.perform(post("/register").cookie(visitor.session()).header(visitor.header(), visitor.token())
                        .param("username", PROFESSOR).param("password", INITIAL).param("passwordConfirmation", INITIAL))
                .andExpect(status().isConflict()).andExpect(html("Username is already in use"));

        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        Browser first = login(HEADMASTER, INITIAL, true);
        Browser second = login(HEADMASTER, INITIAL, true);
        mvc.perform(get("/admin/competitions").cookie(first.session())).andExpect(redirectedUrl("/profile/password"));
        mvc.perform(get("/profile/password").cookie(first.session())).andExpect(status().isOk())
                .andExpect(html("Change your initial password"))
                .andExpect(noHtml("Manage houses")).andExpect(noHtml(">Competitions<"));
        mvc.perform(get("/api/users").cookie(first.session())).andExpect(status().isForbidden());
        mvc.perform(post("/profile/password").cookie(first.session())).andExpect(status().isForbidden());
        mvc.perform(passwordForm(first, "wrong-password", UPDATED))
                .andExpect(status().isForbidden()).andExpect(html("Current password is incorrect"));
        mvc.perform(passwordForm(first, INITIAL, UPDATED, "does-not-match"))
                .andExpect(status().isBadRequest()).andExpect(html("Password confirmation does not match"));
        mvc.perform(passwordForm(first, INITIAL, UPDATED)).andExpect(redirectedUrl("/login?passwordChanged"));
        assertEquals(0L, sessionCount(HEADMASTER));
        mvc.perform(get("/profile").cookie(second.session())).andExpect(redirectedUrl("/login"));
        remember(mvc.perform(get("/login?passwordChanged")).andExpect(status().isOk())
                .andExpect(html("Password changed. Log in with your new password.")).andReturn());
        Browser admin = login(HEADMASTER, UPDATED, true);
        long professorId = repository.findByUsername(PROFESSOR).orElseThrow().getId();
        mvc.perform(get("/admin/users").cookie(admin.session())).andExpect(status().isOk()).andExpect(html(PROFESSOR));
        mvc.perform(get("/admin/users/{id}/edit", professorId).cookie(admin.session()))
                .andExpect(status().isOk()).andExpect(html("Edit professor"));
        api(post("/admin/users/{id}/edit", professorId).param("username", PROFESSOR), admin, 302);
        api(post("/admin/users/{id}/approve", professorId), admin, 302);
        Browser professor = login(PROFESSOR, INITIAL, true);
        Browser otherProfessor = login(PROFESSOR, INITIAL, true);
        mvc.perform(get("/profile").cookie(professor.session())).andExpect(status().isOk()).andExpect(html(PROFESSOR))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                        .string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString("Manage houses"))));
        mvc.perform(get("/admin/users").cookie(professor.session())).andExpect(status().isForbidden());
        mvc.perform(passwordForm(professor, INITIAL, UPDATED)).andExpect(redirectedUrl("/login?passwordChanged"));
        assertEquals(0L, sessionCount(PROFESSOR));
        mvc.perform(get("/profile").cookie(otherProfessor.session())).andExpect(redirectedUrl("/login"));
        Browser changed = login(PROFESSOR, UPDATED, true);
        mvc.perform(post("/logout").cookie(changed.session()).header(changed.header(), changed.token()))
                .andExpect(redirectedUrl("/login?logout"));
        mvc.perform(get("/profile").cookie(changed.session())).andExpect(redirectedUrl("/login"));
    }

    @Test
    void mvcCompetitionWorkflowRendersCrudScoringAndVersionedPublication() throws Exception {
        assertEquals("hogwarts_house_cup_test", jdbc.queryForObject("SELECT current_database()", String.class));
        assertEquals("hogwarts_test", jdbc.queryForObject("SELECT current_user", String.class));
        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        long adminId = repository.findByUsername(HEADMASTER).orElseThrow().getId();
        users.changePassword(adminId, new UserService.PasswordChange(INITIAL, UPDATED, UPDATED));
        Browser admin = login(HEADMASTER, UPDATED, true);
        long professorId = users.register(new UserService.Registration(PROFESSOR, INITIAL, INITIAL, null)).id();
        users.approve(adminId, professorId);
        Browser professor = login(PROFESSOR, INITIAL, true);

        String manage = "/admin/manage/competitions";
        long competition = 0;
        long discard = 0;
        try {
            mvc.perform(get("/admin").cookie(admin.session())).andExpect(status().isOk()).andExpect(html("Management dashboard"));
            mvc.perform(get("/admin/competitions").cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(html("Newest first")).andExpect(html("Game date"));
            mvc.perform(get(manage + "/new").cookie(admin.session())).andExpect(status().isOk()).andExpect(html("Game date"));
            api(post(manage + "/new").param("name", "MVC Winter Cup"), admin, 400);
            mvc.perform(post(manage + "/new").cookie(admin.session()).header(admin.header(), admin.token())
                            .param("gameDate", "2026-12-24"))
                    .andExpect(status().isBadRequest()).andExpect(html("must not be blank"));
            api(post(manage + "/new").param("name", "MVC Winter Cup").param("gameDate", "2026-12-24"), professor, 403);
            String details = api(post(manage + "/new").param("name", "MVC Winter Cup").param("gameDate", "2026-12-24"),
                    admin, 302).getResponse().getRedirectedUrl();
            competition = Long.parseLong(details.substring(details.lastIndexOf('/') + 1));
            String edit = manage + "/" + competition;
            String draft = api(post(manage + "/new").param("name", "Discard this draft").param("gameDate", "2026-12-24"),
                    admin, 302).getResponse().getRedirectedUrl();
            discard = Long.parseLong(draft.substring(draft.lastIndexOf('/') + 1));
            api(post(manage + "/" + discard + "/delete"), admin, 302);
            mvc.perform(get(draft).cookie(admin.session())).andExpect(status().isNotFound())
                    .andExpect(html("Competition not found"));
            mvc.perform(get(details).cookie(admin.session())).andExpect(status().isOk()).andExpect(html("MVC Winter Cup"));
            mvc.perform(get(edit + "/edit").cookie(admin.session())).andExpect(status().isOk()).andExpect(html("2026-12-24"));
            api(post(edit + "/edit").param("name", "Winter Quiz Cup").param("gameDate", "2026-12-24"), admin, 302);
            mvc.perform(get(edit + "/settings/edit").cookie(admin.session())).andExpect(status().isOk()).andExpect(html("Enable sound"));
            api(post(edit + "/settings/edit").param("soundEnabled", "true").param("ceremonyMusicEnabled", "true")
                    .param("gryffindorTeamLabel", "Winter Lions"),
                    admin, 302);
            mvc.perform(get(edit + "/settings").cookie(admin.session())).andExpect(status().isOk()).andExpect(html("Winter Lions"));

            long house = jdbc.queryForObject("SELECT id FROM houses WHERE code = 'GRYFFINDOR'", Long.class);
            mvc.perform(get("/houses/{id}", house)).andExpect(status().isOk()).andExpect(html("Published games"));
            mvc.perform(get("/admin/houses/{id}/edit", house).cookie(admin.session()))
                    .andExpect(status().isOk()).andExpect(html("Primary color"));
            mvc.perform(get(edit + "/activities/new").cookie(admin.session()))
                    .andExpect(status().isOk()).andExpect(html("Participating houses"));
            MvcResult missingMax = api(post(edit + "/activities/new").param("details.name", "Winter quiz")
                    .param("houseIds", Long.toString(house)), admin, 400);
            org.junit.jupiter.api.Assertions.assertTrue(missingMax.getResponse().getContentAsString().contains("must not be null"));
            String activity = api(post(edit + "/activities/new").param("details.name", "Winter quiz")
                    .param("details.maxPointsPerHouse", "20").param("houseIds", Long.toString(house)), admin, 302)
                    .getResponse().getRedirectedUrl();
            mvc.perform(get(activity).cookie(professor.session())).andExpect(status().isOk()).andExpect(html("Winter quiz"));
            String editActivity = edit + "/activities/" + activity.substring(activity.lastIndexOf('/') + 1);
            mvc.perform(get(editActivity + "/professors").cookie(admin.session()))
                    .andExpect(status().isOk()).andExpect(html(PROFESSOR));
            mvc.perform(get(editActivity + "/edit").cookie(admin.session())).andExpect(status().isOk()).andExpect(noHtml("\\n"));
            mvc.perform(get(editActivity + "/participants").cookie(admin.session()))
                    .andExpect(status().isOk()).andExpect(noHtml("\\n"));
            api(post(editActivity + "/edit").param("name", "Winter quiz").param("maxPointsPerHouse", "20"), admin, 302);
            api(post(editActivity + "/participants").param("houseIds", Long.toString(house)), admin, 302);
            api(post(editActivity + "/professors").param("professorIds", Long.toString(professorId)), admin, 302);
            mvc.perform(get(activity).cookie(professor.session())).andExpect(status().isOk()).andExpect(html(PROFESSOR));
            mvc.perform(get("/admin/houses").cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(noHtml("/admin/houses/" + house + "/delete"));
            String disposable = api(post(edit + "/activities/new").param("details.name", "Disposable activity")
                    .param("details.maxPointsPerHouse", "5").param("houseIds", Long.toString(house)), admin, 302)
                    .getResponse().getRedirectedUrl();
            api(post(edit + "/activities/" + disposable.substring(disposable.lastIndexOf('/') + 1) + "/delete"), admin, 302);
            api(get(disposable), admin, 404);
            api(post(edit + "/start"), admin, 302);
            String createActivity = edit + "/activities/new";
            mvc.perform(get(details + "/activities").cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(html(createActivity));
            mvc.perform(get(details + "/activities").cookie(professor.session())).andExpect(status().isOk())
                    .andExpect(noHtml(createActivity));
            api(post(createActivity).param("details.name", "Forbidden activity")
                    .param("details.maxPointsPerHouse", "10").param("houseIds", Long.toString(house)), professor, 403);
            String additional = api(post(createActivity).param("details.name", "Unfinished activity")
                    .param("details.maxPointsPerHouse", "10").param("houseIds", Long.toString(house))
                    .param("professorIds", Long.toString(professorId)), admin, 302).getResponse().getRedirectedUrl();
            mvc.perform(get(additional).cookie(professor.session())).andExpect(status().isOk())
                    .andExpect(html("Unfinished activity")).andExpect(html(PROFESSOR));
            api(post(additional + "/start"), professor, 302);
            String audio = edit + "/audio";
            var panel = mvc.perform(get(audio).cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(html("Play Opening Music")).andReturn();
            String version = hiddenValue(panel, "version");
            mvc.perform(post(audio).cookie(admin.session())).andExpect(status().isForbidden());
            api(post(audio).param("version", version).param("action", "OPENING")
                    .param("music", "35").param("effects", "65"), professor, 403);
            api(post(audio).param("version", version).param("action", "OPENING")
                    .param("music", "35").param("effects", "65"), admin, 302);
            api(post(audio).param("version", version).param("action", "OPENING")
                    .param("music", "35").param("effects", "65"), admin, 409);
            mvc.perform(get("/api/display/state")).andExpect(jsonPath("$.audio.command").value("OPENING"))
                    .andExpect(jsonPath("$.audio.music").value(35))
                    .andExpect(jsonPath("$.audio.ambient").doesNotExist());
            mvc.perform(get("/display/audio/fireplace-fire-crackling.mp3")).andExpect(status().isNotFound());
            mvc.perform(get("/display/audio/SOURCES.txt")).andExpect(status().isNotFound());
            mvc.perform(get("/admin/houses").cookie(admin.session())).andExpect(status().isOk()).andExpect(noHtml("Delete house"));
            api(post("/admin/houses/{id}/delete", house), admin, 409);
            api(post(activity + "/start"), professor, 302);
            mvc.perform(get(activity + "/results").cookie(professor.session()))
                    .andExpect(status().isOk()).andExpect(html("from 0 to 20"));
            mvc.perform(post(activity + "/results").cookie(professor.session()).header(professor.header(), professor.token())
                            .param("scores[" + house + "]", ""))
                    .andExpect(status().isBadRequest()).andExpect(html("Enter a score"));
            mvc.perform(post(activity + "/results").cookie(professor.session()).header(professor.header(), professor.token()))
                    .andExpect(status().isBadRequest()).andExpect(html("Enter a score"));
            mvc.perform(post(activity + "/results").cookie(professor.session()).header(professor.header(), professor.token())
                            .param("scores[" + house + "]", "21").param("comment", "Keep this comment"))
                    .andExpect(status().isBadRequest()).andExpect(html("outside the activity limit")).andExpect(html("Keep this comment"));
            api(post(activity + "/results").param("scores[" + house + "]", "0"), professor, 302);

            String pointForm = details + "/points/new";
            MvcResult newPoint = mvc.perform(get(pointForm).cookie(professor.session()))
                    .andExpect(status().isOk()).andExpect(html("Record points")).andReturn();
            String requestId = hiddenValue(newPoint, "requestId");
            mvc.perform(post(pointForm).cookie(professor.session()).header(professor.header(), professor.token())
                            .param("houseId", Long.toString(house)).param("type", "BONUS")
                            .param("points", "invalid").param("requestId", requestId))
                    .andExpect(status().isBadRequest()).andExpect(html("Enter a valid value."));
            api(post(pointForm).param("houseId", Long.toString(house)).param("type", "BONUS").param("points", "2")
                    .param("requestId", requestId), professor, 400);
            api(post(pointForm).param("houseId", Long.toString(house)).param("type", "BONUS").param("points", "2")
                    .param("reason", "Quiz bonus").param("requestId", "mvc-professor-bonus"), professor, 302);
            long bonus = jdbc.queryForObject("SELECT id FROM point_transactions WHERE competition_id = ? AND type = 'BONUS'",
                    Long.class, competition);
            String modify = edit + "/points/" + bonus;
            mvc.perform(get(details + "/points/" + bonus).cookie(admin.session())).andExpect(status().isOk()).andExpect(html("Quiz bonus"));
            mvc.perform(get(modify + "/correct").cookie(admin.session())).andExpect(status().isOk()).andExpect(html("Corrected signed points"));
            api(post(modify + "/correct").param("signedPoints", "3").param("reason", "Adjust quiz bonus"), admin, 302);
            mvc.perform(get(modify + "/cancel").cookie(admin.session())).andExpect(status().isOk()).andExpect(html("retains the audit history"));
            api(post(modify + "/cancel").param("reason", "Cancel duplicate credit"), admin, 302);
            api(get(details + "/points/" + bonus), admin, 404);
            for (int attempt = 0; attempt < 2; attempt++) {
                api(post(pointForm).param("houseId", Long.toString(house)).param("type", "PENALTY")
                        .param("points", "3").param("reason", "Quiz penalty").param("requestId", requestId), professor, 302);
            }
            mvc.perform(get("/api/display/state")).andExpect(status().isOk())
                    .andExpect(jsonPath("$.currentScores.GRYFFINDOR").value(-3));
            mvc.perform(get(details + "/points").cookie(professor.session())).andExpect(status().isOk()).andExpect(html("Penalty"));

            String ceremony = "/admin/ceremony/" + competition;
            api(post(ceremony + "/finish"), professor, 403);
            mvc.perform(get(ceremony).cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(html("1 ordinary activities are still unfinished"));
            api(post(ceremony + "/finish"), admin, 409);
            api(post(ceremony + "/finish").param("acknowledgeUnfinished", "true"), admin, 302);
            mvc.perform(get(details + "/activities").cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(noHtml(createActivity));
            api(post(createActivity).param("details.name", "Closed activity")
                    .param("details.maxPointsPerHouse", "10").param("houseIds", Long.toString(house)), admin, 409);
            var equalization = mvc.perform(get(ceremony + "/equalize").cookie(admin.session()))
                    .andExpect(status().isOk()).andExpect(html("Equalization preview")).andReturn();
            String equalizationSequence = hiddenValue(equalization, "previewSequence");
            mvc.perform(get(edit + "/audit").cookie(admin.session())).andExpect(status().isOk())
                    .andExpect(html("Standalone adjustment recorded")).andExpect(html("Activity created during scoring"));
            String oldPreview = hiddenValue(mvc.perform(get(ceremony + "/reveal").cookie(admin.session()))
                    .andExpect(status().isOk()).andExpect(html("This outcome is private")).andReturn(), "previewSequence");
            api(post(pointForm).param("houseId", Long.toString(house)).param("type", "HEADMASTER_BONUS")
                    .param("points", "5").param("reason", "Final bonus").param("requestId", "mvc-final-bonus"), admin, 302);
            mvc.perform(post(ceremony + "/equalize").cookie(admin.session()).header(admin.header(), admin.token())
                            .param("previewSequence", equalizationSequence).param("reason", "Equalize the scores"))
                    .andExpect(status().isConflict()).andExpect(html("The equalization preview is stale"));
            mvc.perform(post(ceremony + "/reveal").cookie(admin.session()).header(admin.header(), admin.token())
                            .param("previewSequence", oldPreview))
                    .andExpect(status().isConflict()).andExpect(html("The result preview is stale")).andExpect(html("Load a fresh preview"));
            mvc.perform(get("/display/result")).andExpect(status().isOk()).andExpect(html("Results have not been published yet."));
            String scene = "/display/result?ceremony&competitionId=" + competition + "&revision=";
            mvc.perform(get(scene + "1&sequence=" + oldPreview)).andExpect(status().isConflict());
            api(post(ceremony + "/reveal").param("previewSequence", oldPreview), professor, 403);
            String currentPreview = hiddenValue(mvc.perform(get(ceremony + "/reveal").cookie(admin.session()))
                    .andExpect(status().isOk()).andExpect(html("Ceremony language")).andExpect(html("Русский"))
                    .andReturn(), "previewSequence");
            api(post(ceremony + "/reveal").param("previewSequence", currentPreview)
                    .param("ceremonyLanguage", "DE"), admin, 400);
            api(post(ceremony + "/reveal").param("previewSequence", currentPreview)
                    .param("ceremonyLanguage", "RU"), admin, 302);
            mvc.perform(get("/api/display/state")).andExpect(jsonPath("$.publishedResult.ceremonyLanguage").value("RU"));
            mvc.perform(get("/display/result")).andExpect(status().isOk()).andExpect(html("House Cup winner"));
            long publishedSequence = Long.parseLong(currentPreview) + 1;
            mvc.perform(get(scene + "1&sequence=" + publishedSequence)).andExpect(status().isOk())
                    .andExpect(html("data-result-type=\"SINGLE_WINNER\"")).andExpect(html("data-revision=\"1\""))
                    .andExpect(html("GRYFFINDOR")).andExpect(html("Courage leads to victory."))
                    .andExpect(html(">2</strong>")).andExpect(noHtml("470</strong>"));
            mvc.perform(get(scene + "1&sequence=" + currentPreview)).andExpect(status().isConflict());
            Cookie russian = new Cookie("HOUSE_CUP_LANGUAGE", "ru");
            mvc.perform(get("/display/result").cookie(admin.session(), russian).param("lang", "ru"))
                    .andExpect(status().isOk()).andExpect(html("House Cup winner")).andExpect(noHtml("language-switch"));
            mvc.perform(get(details + "/results/1").cookie(professor.session(), russian))
                    .andExpect(status().isOk()).andExpect(html("Победитель Кубка факультетов"))
                    .andExpect(html("Winter Quiz Cup")).andExpect(html("Gryffindor"));
            mvc.perform(get(details + "/results/1").cookie(professor.session()))
                    .andExpect(status().isOk()).andExpect(html("Revision 1"));
            api(post(createActivity).param("details.name", "After publication")
                    .param("details.maxPointsPerHouse", "10").param("houseIds", Long.toString(house)), admin, 409);
            api(post(ceremony + "/reopen").param("reason", "Review a correction"), admin, 302);
            api(post(createActivity).param("details.name", "During correction")
                    .param("details.maxPointsPerHouse", "10").param("houseIds", Long.toString(house)), admin, 409);
            mvc.perform(get("/display/result")).andExpect(status().isOk()).andExpect(html("This revision remains official"));
            long reopened = publishedSequence + 1;
            mvc.perform(get(scene + "1&sequence=" + reopened)).andExpect(status().isOk())
                    .andExpect(html("data-revision=\"1\""));
            mvc.perform(get("/api/display/state")).andExpect(jsonPath("$.publishedResult.ceremonyLanguage").value("RU"));
            api(post(ceremony + "/reveal").param("previewSequence", Long.toString(reopened)), admin, 302);
            mvc.perform(get("/api/display/state")).andExpect(jsonPath("$.publishedResult.ceremonyLanguage").value("EN"));
            assertEquals(java.util.List.of("RU", "EN"), jdbc.queryForList("""
                    SELECT ceremony_language FROM competition_result_revisions
                    WHERE competition_id = ? ORDER BY revision
                    """, String.class, competition));
            mvc.perform(get(scene + "1&sequence=" + (reopened + 1))).andExpect(status().isConflict());
            mvc.perform(get(scene + "2&sequence=" + (reopened + 1))).andExpect(status().isOk())
                    .andExpect(html("data-revision=\"2\"")).andExpect(html(">2</strong>"));
        } finally {
            cleanCompetition(competition);
            cleanCompetition(discard);
        }
    }


    @Test
    @org.springframework.transaction.annotation.Transactional
    void mvcRestoresAndEditsAMissingCanonicalHouse() throws Exception {
        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        long adminId = repository.findByUsername(HEADMASTER).orElseThrow().getId();
        users.changePassword(adminId, new UserService.PasswordChange(INITIAL, UPDATED, UPDATED));
        Browser admin = login(HEADMASTER, UPDATED, true);
        long canonical = jdbc.queryForObject("SELECT id FROM houses WHERE code = 'HUFFLEPUFF'", Long.class);
        mvc.perform(get("/admin/houses").cookie(admin.session())).andExpect(status().isOk())
                .andExpect(html("/admin/houses/" + canonical + "/delete"));
        api(post("/admin/houses/{id}/delete", canonical), admin, 302);
        mvc.perform(get("/houses/{id}", canonical)).andExpect(status().isNotFound());
        mvc.perform(get("/admin/houses/new").cookie(admin.session())).andExpect(status().isOk())
                .andExpect(html("value=\"HUFFLEPUFF\"")).andExpect(noHtml("value=\"GRYFFINDOR\""));
        var metadata = new org.springframework.util.LinkedMultiValueMap<String, String>();
        Map.of("code", "HUFFLEPUFF", "metadata.name", "Hufflepuff", "metadata.founder", "Helga Hufflepuff",
                "metadata.motto", "Fair play", "metadata.description", "A welcoming house",
                "metadata.primaryColor", "#ECB939", "metadata.secondaryColor", "#1A1A1A",
                "metadata.gemstoneName", "Topaz").forEach(metadata::add);
        String detail = api(post("/admin/houses/new").params(metadata), admin, 302).getResponse().getRedirectedUrl();
        mvc.perform(get(detail)).andExpect(status().isOk()).andExpect(html("A welcoming house"));
        long restored = Long.parseLong(detail.substring(detail.lastIndexOf('/') + 1));
        metadata.set("metadata.description", "Updated description");
        api(post("/admin/houses/{id}/edit", restored).params(metadata), admin, 302);
        mvc.perform(get(detail)).andExpect(status().isOk()).andExpect(html("Updated description"));
    }



    @Test
    void mvcLanguagePersistsForAdministrativePagesAndIsIsolatedFromPublicRoutes() throws Exception {
        String languageCookie = "HOUSE_CUP_LANGUAGE";
        Browser visitor = csrf(null);
        mvc.perform(get("/login").cookie(visitor.session()).locale(java.util.Locale.forLanguageTag("ru")))
                .andExpect(status().isOk()).andExpect(html("Log in")).andExpect(html("lang=\"en\""));
        MvcResult russian = mvc.perform(get("/login").param("lang", "ru").cookie(visitor.session()))
                .andExpect(status().isOk()).andExpect(html("Войти")).andExpect(html("lang=\"ru\""))
                .andExpect(noHtml("??ui.")).andReturn();
        Cookie preference = russian.getResponse().getCookie(languageCookie);
        assertNotNull(preference);

        mvc.perform(get("/register").cookie(visitor.session(), preference)).andExpect(status().isOk())
                .andExpect(html("Зарегистрироваться как профессор"));
        long usersBefore = repository.count();
        mvc.perform(post("/register").cookie(visitor.session(), preference).header(visitor.header(), visitor.token())
                        .param("lang", "en").param("username", ""))
                .andExpect(status().isBadRequest()).andExpect(html("Проверьте выделенные поля"))
                .andExpect(html("не должно быть пустым"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie().doesNotExist(languageCookie));
        assertEquals(usersBefore, repository.count());
        mvc.perform(get("/register").param("lang", "de").cookie(visitor.session(), preference))
                .andExpect(status().isOk()).andExpect(html("Зарегистрироваться как профессор"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie().doesNotExist(languageCookie));

        for (String path : java.util.List.of("/", "/display", "/display/preview", "/display/result", "/houses")) {
            mvc.perform(get(path).param("lang", "ru").locale(java.util.Locale.forLanguageTag("ru"))
                            .cookie(visitor.session(), preference))
                    .andExpect(status().isOk()).andExpect(html("lang=\"en\"")).andExpect(noHtml("language-switch"))
                    .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie().doesNotExist(languageCookie));
        }
        long house = jdbc.queryForObject("SELECT id FROM houses WHERE code = 'GRYFFINDOR'", Long.class);
        mvc.perform(get("/houses/{id}", house).cookie(visitor.session(), preference).param("lang", "ru"))
                .andExpect(status().isOk()).andExpect(html("Published games")).andExpect(html("Gryffindor"));
        mvc.perform(get("/login").cookie(visitor.session(), preference)).andExpect(status().isOk()).andExpect(html("Войти"));

        users.initializeHeadmaster(HEADMASTER, INITIAL, true);
        long actor = repository.findByUsername(HEADMASTER).orElseThrow().getId();
        users.changePassword(actor, new UserService.PasswordChange(INITIAL, UPDATED, UPDATED));
        Browser admin = login(HEADMASTER, UPDATED, true);
        mvc.perform(get("/admin").cookie(admin.session(), preference)).andExpect(status().isOk())
                .andExpect(html("Панель управления")).andExpect(html("language-switch"));
        mvc.perform(get("/admin/competitions/9223372036854775807").cookie(admin.session(), preference))
                .andExpect(status().isNotFound()).andExpect(html("Соревнование не найдено"));
        mvc.perform(get("/api/competitions/9223372036854775807").cookie(admin.session(), preference).param("lang", "ru"))
                .andExpect(status().isNotFound()).andExpect(jsonPath("$.detail").value("Competition not found"));
        long competitions = jdbc.queryForObject("SELECT count(*) FROM competitions", Long.class);
        Cookie english = mvc.perform(get("/admin/manage/competitions/new").param("lang", "en")
                        .cookie(admin.session(), preference))
                .andExpect(status().isOk()).andExpect(html("Create competition")).andReturn().getResponse().getCookie(languageCookie);
        assertNotNull(english);
        assertEquals(competitions, jdbc.queryForObject("SELECT count(*) FROM competitions", Long.class));
        mvc.perform(get("/admin/competitions").param("sort", "gameDate").param("page", "0").cookie(admin.session(), english))
                .andExpect(status().isOk()).andExpect(html("Newest first")).andExpect(html("lang=\"en\""))
                .andExpect(html("?lang=ru&amp;page=0&amp;sort=gameDate"));
        mvc.perform(get("/register").cookie(visitor.session(), english)).andExpect(status().isOk())
                .andExpect(html("Register as a professor"));
        mvc.perform(post("/logout").cookie(admin.session(), preference).header(admin.header(), admin.token()))
                .andExpect(redirectedUrl("/login?logout"))
                .andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie().doesNotExist(languageCookie));
        mvc.perform(get("/login?logout").cookie(preference)).andExpect(status().isOk()).andExpect(html("Вы вышли из системы."));
    }


    private MockHttpServletRequestBuilder passwordForm(Browser browser, String current, String next) {
        return passwordForm(browser, current, next, next);
    }

    private MockHttpServletRequestBuilder passwordForm(Browser browser, String current, String next, String confirmation) {
        return post("/profile/password").cookie(browser.session()).header(browser.header(), browser.token())
                .param("currentPassword", current).param("newPassword", next).param("passwordConfirmation", confirmation);
    }

    private static org.springframework.test.web.servlet.ResultMatcher html(String expected) {
        return org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .string(org.hamcrest.Matchers.containsString(expected));
    }

    private static org.springframework.test.web.servlet.ResultMatcher noHtml(String unexpected) {
        return org.springframework.test.web.servlet.result.MockMvcResultMatchers.content()
                .string(org.hamcrest.Matchers.not(org.hamcrest.Matchers.containsString(unexpected)));
    }

    private static String hiddenValue(MvcResult result, String name) throws Exception {
        var pattern = java.util.regex.Pattern.compile("name=\"" + name + "\" value=\"([^\"]+)\"");
        var matcher = pattern.matcher(result.getResponse().getContentAsString());
        assertTrue(matcher.find(), "The rendered form must include " + name);
        return matcher.group(1);
    }

    private static Map<String, Object> adjustment(long competition, long house, String type, String requestId, long claimedActor) {
        return Map.of("competitionId", competition, "houseId", house, "type", type, "points", 5,
                "reason", "Teamwork", "requestId", requestId, "actorId", claimedActor);
    }

    private MockHttpServletRequestBuilder body(MockHttpServletRequestBuilder request, Map<String, ?> value) {
        return request.contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(value));
    }

    private MvcResult api(MockHttpServletRequestBuilder request, Browser browser, int expectedStatus) throws Exception {
        return mvc.perform(request.cookie(browser.session()).header(browser.header(), browser.token()))
                .andExpect(status().is(expectedStatus)).andReturn();
    }

    private tools.jackson.databind.JsonNode response(MvcResult result) throws Exception {
        return json.readTree(result.getResponse().getContentAsString());
    }

    private void cleanCompetition(long id) {
        if (id == 0) {
            return;
        }
        for (String table : java.util.List.of("score_events", "competition_result_revisions", "point_operation_audit",
                "point_transactions")) {
            jdbc.update("DELETE FROM " + table + " WHERE competition_id = ?", id);
        }
        jdbc.update("DELETE FROM activity_houses WHERE activity_id IN (SELECT id FROM activities WHERE competition_id = ?)", id);
        jdbc.update("DELETE FROM activity_professors WHERE activity_id IN (SELECT id FROM activities WHERE competition_id = ?)", id);
        jdbc.update("DELETE FROM activities WHERE competition_id = ?", id);
        jdbc.update("DELETE FROM competition_settings WHERE competition_id = ?", id);
        jdbc.update("DELETE FROM competitions WHERE id = ?", id);
    }

    private Browser login(String username, String password, boolean success) throws Exception {
        Browser browser = csrf(null);
        String destination = success && repository.findByNormalizedUsername(AccountCredentials.normalizeUsername(username))
                .getFirst().isMustChangePassword() ? "/profile/password" : "/admin";
        MvcResult result = mvc.perform(post("/login").cookie(browser.session())
                        .param("username", username).param("password", password).header(browser.header(), browser.token()))
                .andExpect(redirectedUrl(success ? destination : "/login?error")).andReturn();
        Cookie after = remember(result);
        if (!success) {
            return null;
        }
        assertNotNull(after);
        assertNotEquals(browser.session().getValue(), after.getValue());
        return csrf(after);
    }

    private Browser csrf(Cookie existing) throws Exception {
        var request = get("/api/auth/csrf");
        if (existing != null) {
            request.cookie(existing);
        }
        MvcResult result = mvc.perform(request).andExpect(status().isOk()).andReturn();
        var data = json.readTree(result.getResponse().getContentAsString());
        Cookie issued = remember(result);
        return new Browser(issued == null ? existing : issued, data.get("headerName").asText(), data.get("token").asText());
    }

    private Cookie remember(MvcResult result) {
        Cookie cookie = result.getResponse().getCookie("SESSION");
        if (cookie != null && !cookie.getValue().isEmpty()) {
            MockHttpServletRequest request = new MockHttpServletRequest();
            request.setCookies(cookie);
            sessionIds.addAll(new DefaultCookieSerializer().readCookieValues(request));
        }
        return cookie;
    }

    private void change(Browser browser, Map<String, ?> input, int expectedStatus) throws Exception {
        remember(mvc.perform(post("/api/auth/password").cookie(browser.session()).header(browser.header(), browser.token())
                        .contentType(MediaType.APPLICATION_JSON).content(json.writeValueAsString(input)))
                .andExpect(status().is(expectedStatus)).andReturn());
    }

    private void register(String username, String password, int expectedStatus) throws Exception {
        Browser browser = csrf(null);
        remember(mvc.perform(post("/api/auth/register").cookie(browser.session()).header(browser.header(), browser.token())
                        .contentType(MediaType.APPLICATION_JSON).content(registration(username, password)))
                .andExpect(status().is(expectedStatus)).andReturn());
    }

    private String registration(String username, String password) {
        return json.writeValueAsString(Map.of("username", username, "password", password,
                "passwordConfirmation", password, "role", "HEADMASTER", "status", "APPROVED", "id", -1));
    }

    private String passwordChange() {
        return json.writeValueAsString(Map.of("currentPassword", INITIAL, "newPassword", UPDATED,
                "passwordConfirmation", UPDATED));
    }

    private long sessionCount(String username) {
        return jdbc.queryForObject("SELECT count(*) FROM spring_session WHERE principal_name = ?", Long.class, username);
    }
}
