package com.akarlova.hogwartshousecup.security;

import com.akarlova.hogwartshousecup.entity.User;
import com.akarlova.hogwartshousecup.repository.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.authentication.dao.DaoAuthenticationProvider;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.authentication.HttpStatusEntryPoint;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.AnyRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.security.web.util.matcher.RequestMatcher;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.List;

import static org.springframework.http.HttpMethod.GET;
import static org.springframework.http.HttpMethod.POST;

@Configuration(proxyBeanMethods = false)
class SecurityConfiguration {

    private static final PathPatternRequestMatcher.Builder PATHS = PathPatternRequestMatcher.withDefaults();
    private static final RequestMatcher API = PATHS.matcher("/api/**");
    private static final RequestMatcher SWAGGER = new OrRequestMatcher(PATHS.matcher("/swagger-ui/**"),
            PATHS.matcher("/swagger-ui.html"), PATHS.matcher("/v3/api-docs/**"), PATHS.matcher("/v3/api-docs.yaml"));
    private static final RequestMatcher REGISTER = PATHS.matcher(POST, "/api/auth/register");
    private static final RequestMatcher PUBLIC_PAGES = new OrRequestMatcher(
            PATHS.matcher(GET, "/"), PATHS.matcher(GET, "/houses"), PATHS.matcher(GET, "/houses/{id}"),
            PATHS.matcher(GET, "/display"), PATHS.matcher(GET, "/display/result"),
            PATHS.matcher(GET, "/display/audio/{file}"),
            PATHS.matcher(GET, "/display/preview"), PATHS.matcher(GET, "/display/result/preview"),
            PATHS.matcher(GET, "/css/**"), PATHS.matcher(GET, "/js/**"), PATHS.matcher(GET, "/images/**"),
            PATHS.matcher(GET, "/fonts/**"), PATHS.matcher(GET, "/vendor/**"), PATHS.matcher(GET, "/sounds/**"),
            PATHS.matcher(GET, "/audio/**"), PATHS.matcher(GET, "/favicon.ico"), PATHS.matcher(GET, "/login"));
    private static final RequestMatcher PASSWORD_CHANGE_ACCESS = new OrRequestMatcher(
            PATHS.matcher(GET, "/api/auth/me"), PATHS.matcher(GET, "/api/auth/csrf"),
            PATHS.matcher(POST, "/api/auth/password"), PATHS.matcher("/profile/password"), PATHS.matcher("/logout"),
            PUBLIC_PAGES);

    @Bean
    PasswordEncoder passwordEncoder() {
        BCryptPasswordEncoder bcrypt = new BCryptPasswordEncoder();
        return new PasswordEncoder() {
            @Override
            public String encode(CharSequence rawPassword) {
                return bcrypt.encode(rawPassword);
            }

            @Override
            public boolean matches(CharSequence rawPassword, String encodedPassword) {
                return AccountCredentials.fitsBcrypt(rawPassword) && bcrypt.matches(rawPassword, encodedPassword);
            }
        };
    }

    @Bean
    UserDetailsService userDetailsService(UserRepository users) {
        return username -> {
            List<User> matches = users.findByNormalizedUsername(AccountCredentials.normalizeUsername(username));
            if (matches.size() != 1) {
                throw new UsernameNotFoundException("Account unavailable");
            }
            return new AccountPrincipal(matches.getFirst());
        };
    }

    @Bean
    SecurityFilterChain securityFilterChain(HttpSecurity http, UserDetailsService accounts,
                                            PasswordEncoder passwords, UserRepository users) throws Exception {
        DaoAuthenticationProvider provider = new DaoAuthenticationProvider(accounts);
        provider.setPasswordEncoder(passwords);
        return http.authenticationProvider(provider)
                .authorizeHttpRequests(authorize -> authorize
                        .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                        .requestMatchers(REGISTER, PATHS.matcher(GET, "/register"), PATHS.matcher(POST, "/register")).anonymous()
                        .requestMatchers(PUBLIC_PAGES, PATHS.matcher(GET, "/registration-pending")).permitAll()
                        .requestMatchers(GET, "/api/auth/csrf", "/actuator/health",
                                "/api/display/state", "/api/display/events", "/api/display/result",
                                "/api/houses", "/api/houses/{id}").permitAll()
                        .requestMatchers("/actuator/**").denyAll()
                        .requestMatchers("/api/users/**", "/api/houses/**", "/admin/users/**", "/admin/ceremony/**",
                                "/admin/houses/**", "/admin/manage/**", "/swagger-ui/**", "/swagger-ui.html", "/v3/api-docs/**", "/v3/api-docs.yaml",
                                "/api/competitions/{id}/settings", "/api/competitions/{id}/equalization-preview",
                                "/api/competitions/{id}/result-preview", "/api/competitions/{id}/audit/**").hasRole("HEADMASTER")
                        .requestMatchers(POST, "/api/competitions/{id}/start", "/api/competitions/{id}/finish-scoring",
                                "/api/competitions/{id}/equalize", "/api/competitions/{id}/reveal",
                                "/api/competitions/{id}/correct-final-results", "/api/competitions",
                                "/api/competitions/{id}/activities").hasRole("HEADMASTER")
                        .requestMatchers(HttpMethod.PUT, "/api/competitions/{id}", "/api/activities/{id}",
                                "/api/activities/{id}/participants", "/api/activities/{id}/professors",
                                "/api/point-transactions/{id}").hasRole("HEADMASTER")
                        .requestMatchers(HttpMethod.DELETE, "/api/competitions/{id}", "/api/activities/{id}",
                                "/api/point-transactions/{id}").hasRole("HEADMASTER")
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .defaultAuthenticationEntryPointFor(new HttpStatusEntryPoint(HttpStatus.UNAUTHORIZED), API)
                        .defaultAuthenticationEntryPointFor(new LoginUrlAuthenticationEntryPoint("/login"),
                                AnyRequestMatcher.INSTANCE)
                        .accessDeniedHandler((request, response, exception) -> {
                            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
                            boolean anonymous = auth == null || auth instanceof AnonymousAuthenticationToken;
                            if (API.matches(request)) {
                                response.setStatus(!REGISTER.matches(request) && anonymous
                                        ? HttpServletResponse.SC_UNAUTHORIZED : HttpServletResponse.SC_FORBIDDEN);
                            } else {
                                response.sendError(HttpServletResponse.SC_FORBIDDEN);
                            }
                        }))
                .formLogin(form -> form.loginPage("/login").successHandler((request, response, authentication) -> {
                    var principal = (AccountPrincipal) authentication.getPrincipal();
                    response.sendRedirect(request.getContextPath()
                            + (principal.mustChangePassword() ? "/profile/password" : "/admin"));
                }).permitAll())
                .logout(logout -> logout.logoutSuccessUrl("/login?logout"))
                .requestCache(cache -> cache.disable())
                .addFilterBefore(new AccountGuard(users), AuthorizationFilter.class)
                .build();
    }

    private static final class AccountGuard extends OncePerRequestFilter {

        private final UserRepository users;
        private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

        private AccountGuard(UserRepository users) {
            this.users = users;
        }

        @Override
        protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
                throws ServletException, IOException {
            Authentication auth = SecurityContextHolder.getContext().getAuthentication();
            if (auth != null && auth.isAuthenticated() && !(auth instanceof AnonymousAuthenticationToken)) {
                AccountPrincipal principal = auth.getPrincipal() instanceof AccountPrincipal account ? account : null;
                User current = principal == null ? null : users.findById(principal.actorId()).orElse(null);
                if (current == null || !principal.matches(current)) {
                    logout.logout(request, response, auth);
                    if (API.matches(request)) {
                        response.setStatus(HttpServletResponse.SC_UNAUTHORIZED);
                        return;
                    }
                } else if (current.isMustChangePassword()) {
                    request.setAttribute("mandatoryPasswordChange", true);
                    if (PASSWORD_CHANGE_ACCESS.matches(request)) {
                        chain.doFilter(request, response);
                        return;
                    }
                    if (API.matches(request) || SWAGGER.matches(request)) {
                        response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                    } else if ("GET".equals(request.getMethod())) {
                        response.sendRedirect(request.getContextPath() + "/profile/password");
                    } else {
                        response.sendError(HttpServletResponse.SC_FORBIDDEN);
                    }
                    return;
                }
            }
            chain.doFilter(request, response);
        }
    }
}
