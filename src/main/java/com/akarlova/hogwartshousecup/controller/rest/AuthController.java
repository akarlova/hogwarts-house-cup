package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.Parameter;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.http.HttpStatus;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@Tag(name = "Authentication")
class AuthController {

    record Csrf(String headerName, String parameterName, String token) {
    }

    private final UserService users;
    private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

    AuthController(UserService users) {
        this.users = users;
    }

    @PostMapping("/register")
    @Operation(summary = "Register a pending professor")
    @ResponseStatus(HttpStatus.CREATED)
    UserService.Account register(@Valid @RequestBody UserService.Registration input) {
        return users.register(input);
    }

    @GetMapping("/me")
    @Operation(summary = "Read the current account")
    UserService.Account me(@AuthenticationPrincipal AccountPrincipal principal) {
        return users.current(principal.actorId());
    }

    @GetMapping("/csrf")
    @Operation(summary = "Get the CSRF token for the current browser session")
    Csrf csrf(@Parameter(hidden = true) CsrfToken token) {
        return new Csrf(token.getHeaderName(), token.getParameterName(), token.getToken());
    }

    @PostMapping("/password")
    @Operation(summary = "Change the current password and revoke sessions")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void changePassword(@AuthenticationPrincipal AccountPrincipal principal, Authentication authentication,
                        @Valid @RequestBody UserService.PasswordChange input, HttpServletRequest request,
                        HttpServletResponse response) {
        users.changePassword(principal.actorId(), input);
        logout.logout(request, response, authentication);
    }
}
