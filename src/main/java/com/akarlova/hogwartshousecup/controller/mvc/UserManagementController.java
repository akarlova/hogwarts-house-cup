package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.UserRole;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.HouseService;
import com.akarlova.hogwartshousecup.service.ServiceException;
import com.akarlova.hogwartshousecup.service.UserService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;

import java.util.List;
import java.util.Set;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/users")
class UserManagementController {
    private final UserService users;
    private final HouseService houses;

    UserManagementController(UserService users, HouseService houses) {
        this.users = users;
        this.houses = houses;
    }

    private static final String ROOT = "/admin/users";

    @GetMapping
    String list(@AuthenticationPrincipal AccountPrincipal actor, @RequestParam(defaultValue = "0") int page,
                @RequestParam(defaultValue = "id") String sort, Model model) {
        var fields = List.of("id", "username", "role", "status", "createdAt");
        model.addAttribute("page", users.list(actor.actorId(), MvcForms.page(page, sort, Set.copyOf(fields))));
        model.addAttribute("sort", sort);
        model.addAttribute("sortFields", fields);
        model.addAttribute("listPath", ROOT);
        return "user/list";
    }

    @GetMapping("/{id}")
    String detail(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, Model model) {
        model.addAttribute("account", users.read(actor.actorId(), id));
        return "user/detail";
    }

    @GetMapping("/{id}/edit")
    String edit(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, Model model) {
        var account = users.read(actor.actorId(), id);
        if (account.role() != UserRole.PROFESSOR) {
            throw new ServiceException(ServiceException.Kind.FORBIDDEN, "Only professor details can be edited.");
        }
        model.addAttribute("form", new UserService.ProfessorDetails(account.username(), account.houseId()));
        return editor(id, model);
    }

    @PostMapping("/{id}/edit")
    String update(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id,
                  @Valid @ModelAttribute("form") UserService.ProfessorDetails form, BindingResult errors,
                  Model model, HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, editor(id, model), () -> {
            users.update(actor.actorId(), id, form);
            return MvcForms.redirect(ROOT + "/" + id, flash, "success.professor_details_updated");
        });
    }

    @PostMapping("/{id}/approve")
    String approve(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, RedirectAttributes flash) {
        users.approve(actor.actorId(), id);
        return MvcForms.redirect(ROOT + "/" + id, flash, "success.professor_approved");
    }

    @PostMapping("/{id}/reject")
    String reject(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, RedirectAttributes flash) {
        users.reject(actor.actorId(), id);
        return MvcForms.redirect(ROOT + "/" + id, flash, "success.professor_rejected");
    }

    @PostMapping("/{id}/disable")
    String disable(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, RedirectAttributes flash) {
        users.disable(actor.actorId(), id);
        return MvcForms.redirect(ROOT + "/" + id, flash, "success.professor_disabled");
    }

    @PostMapping("/{id}/delete")
    String delete(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, RedirectAttributes flash) {
        var outcome = users.delete(actor.actorId(), id);
        if (outcome == UserService.Deletion.RETAINED_DISABLED) {
            return MvcForms.redirect(ROOT + "/" + id, flash, "success.professor_disabled_because_historical_records_reference_this_account");
        }
        return MvcForms.redirect(ROOT, flash, "success.professor_deleted");
    }

    private String editor(long id, Model model) {
        model.addAttribute("houses", houses.list());
        model.addAttribute("action", ROOT + "/" + id + "/edit");
        return "user/form";
    }
}
