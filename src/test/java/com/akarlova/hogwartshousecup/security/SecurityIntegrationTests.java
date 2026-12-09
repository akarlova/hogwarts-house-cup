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
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

    private Browser login(String username, String password, boolean success) throws Exception {
        Browser browser = csrf(null);
        MvcResult result = mvc.perform(post("/login").cookie(browser.session())
                        .param("username", username).param("password", password).header(browser.header(), browser.token()))
                .andExpect(redirectedUrl(success ? "/api/auth/me" : "/login?error")).andReturn();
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
