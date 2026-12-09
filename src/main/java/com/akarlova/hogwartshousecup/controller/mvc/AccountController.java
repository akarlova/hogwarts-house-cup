package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.HouseService;
import com.akarlova.hogwartshousecup.service.UserService;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.web.authentication.logout.SecurityContextLogoutHandler;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PostMapping;

@Controller

class AccountController {
    private final UserService users;
    private final HouseService houses;

    AccountController(UserService users, HouseService houses) {
        this.users = users;
        this.houses = houses;
    }

    private final SecurityContextLogoutHandler logout = new SecurityContextLogoutHandler();

    @GetMapping("/login")
    String login() {
        return "account/login";
    }

    @GetMapping("/register")
    String registration(Model model) {
        model.addAttribute("form", new UserService.Registration("", "", "", null));
        return registrationPage(model);
    }

    @PostMapping("/register")
    String register(@Valid @ModelAttribute("form") UserService.Registration form, BindingResult errors, Model model,
                    HttpServletResponse response) {
        String view = registrationPage(model);
        return MvcForms.save(errors, response, view, () -> {
            users.register(form);
            return "redirect:/registration-pending";
        });
    }

    @GetMapping("/registration-pending")
    String pending() {
        return "account/pending";
    }

    @GetMapping("/profile")
    String profile(@AuthenticationPrincipal AccountPrincipal actor, Model model) {
        model.addAttribute("account", users.current(actor.actorId()));
        return "account/profile";
    }

    @GetMapping("/profile/password")
    String password(@AuthenticationPrincipal AccountPrincipal actor, Model model) {
        model.addAttribute("form", new UserService.PasswordChange("", "", ""));
        return passwordPage(actor, model);
    }

    @PostMapping("/profile/password")
    String change(@AuthenticationPrincipal AccountPrincipal actor, Authentication authentication,
                  @Valid @ModelAttribute("form") UserService.PasswordChange form, BindingResult errors, Model model,
                  HttpServletRequest request, HttpServletResponse response) {
        String view = passwordPage(actor, model);
        return MvcForms.save(errors, response, view, () -> {
            users.changePassword(actor.actorId(), form);
            logout.logout(request, response, authentication);
            return "redirect:/login?passwordChanged";
        });
    }

    private String registrationPage(Model model) {
        model.addAttribute("houses", houses.list());
        return "account/register";
    }

    private String passwordPage(AccountPrincipal actor, Model model) {
        model.addAttribute("mandatory", users.current(actor.actorId()).mustChangePassword());
        return "account/password";
    }
}
