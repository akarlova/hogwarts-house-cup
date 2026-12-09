package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.HouseService.Metadata;
import com.akarlova.hogwartshousecup.service.HouseService.View;
import com.akarlova.hogwartshousecup.service.HouseService;
import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.net.URI;
import java.util.List;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/houses")
@Tag(name = "Houses")
class HouseController {

    private final HouseService houses;

    HouseController(HouseService houses) {
        this.houses = houses;
    }

    record Creation(@NotNull HouseCode code, @NotNull @Valid Metadata metadata) {
    }

    @GetMapping
    @Operation(summary = "List canonical houses")
    List<View> list() {
        return houses.list();
    }

    @GetMapping("/{id}")
    @Operation(summary = "Read house details")
    View read(@PathVariable @Positive long id) {
        return houses.read(id);
    }

    @PostMapping
    @Operation(summary = "Create a missing canonical house")
    ResponseEntity<View> create(@AuthenticationPrincipal AccountPrincipal actor,
            @Valid @RequestBody Creation input) {
        var created = houses.create(actor.actorId(), input.code(), input.metadata());
        return ResponseEntity.created(URI.create("/api/houses/" + created.id())).body(created);
    }

    @PutMapping("/{id}")
    @Operation(summary = "Update house metadata")
    View update(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id,
            @Valid @RequestBody Metadata input) {
        return houses.update(actor.actorId(), id, input);
    }

    @DeleteMapping("/{id}")
    @Operation(summary = "Delete an eligible unreferenced house")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void delete(@AuthenticationPrincipal AccountPrincipal actor,
            @PathVariable @Positive long id) {
        houses.delete(actor.actorId(), id);
    }

}
