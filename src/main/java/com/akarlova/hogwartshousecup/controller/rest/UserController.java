package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.UserService.Account;
import com.akarlova.hogwartshousecup.service.UserService.Deletion;
import com.akarlova.hogwartshousecup.service.UserService.ProfessorDetails;
import com.akarlova.hogwartshousecup.service.UserService.Registration;
import com.akarlova.hogwartshousecup.service.UserService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.Positive;

import java.net.URI;
import java.util.List;
import java.util.Set;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/users")
@Tag(name = "Users")
class UserController {

    private final UserService users;

    UserController(UserService users) {
        this.users = users;
    }

    @GetMapping
    @Operation(summary = "List accounts")
    ApiPage<Account> list(@AuthenticationPrincipal AccountPrincipal actor,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "20") @Min(1) @Max(100) int size,
            @RequestParam(defaultValue = "id,desc") String sort) {
        return ApiPage.from(users.list(actor.actorId(), ApiPage.request(page, size, sort,
                Set.of("id", "username", "role", "status", "createdAt"))));
    }

    @PostMapping
    @Operation(summary = "Create a pending professor")
    ResponseEntity<Account> create(@AuthenticationPrincipal AccountPrincipal actor,
            @Valid @RequestBody Registration input) {
        var created = users.create(actor.actorId(), input);
        return ResponseEntity.created(URI.create("/api/users/" + created.id())).body(created);
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read an account")
    Account read(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return users.read(actor.actorId(), id);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update professor details")
    Account update(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody ProfessorDetails input) {
        return users.update(actor.actorId(), id, input);
    }

    @PostMapping("/{id}/approve")
    @Operation(summary = "Approve a professor")
    Account approve(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return users.approve(actor.actorId(), id);
    }

    @PostMapping("/{id}/reject")
    @Operation(summary = "Reject a professor")
    Account reject(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return users.reject(actor.actorId(), id);
    }

    @PostMapping("/{id}/deactivate")
    @Operation(summary = "Disable a professor")
    Account disable(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return users.disable(actor.actorId(), id);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete or retain a professor as disabled")
    Deletion delete(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        return users.delete(actor.actorId(), id);
    }

}
