package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.entity.HouseCode;
import com.akarlova.hogwartshousecup.security.AccountPrincipal;
import com.akarlova.hogwartshousecup.service.HouseService;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;

import java.util.Arrays;
import org.springframework.beans.propertyeditors.StringTrimmerEditor;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.validation.BindingResult;
import org.springframework.web.bind.WebDataBinder;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.InitBinder;
import org.springframework.web.bind.annotation.ModelAttribute;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequestMapping("/admin/houses")
class HouseManagementController {
    private final HouseService houses;

    HouseManagementController(HouseService houses) {
        this.houses = houses;
    }

    record HouseForm(@NotNull HouseCode code, @NotNull @Valid HouseService.Metadata metadata) {
    }

    @InitBinder
    void emptyOptionalFields(WebDataBinder binder) {
        binder.registerCustomEditor(String.class, new StringTrimmerEditor(true));
    }

    @GetMapping
    String list(@AuthenticationPrincipal AccountPrincipal actor, Model model) {
        var catalog = houses.list();
        model.addAttribute("houses", catalog);
        model.addAttribute("deletableHouseIds", houses.deletableHouseIds(actor.actorId()));
        model.addAttribute("canCreate", catalog.size() < HouseCode.values().length);
        return "house/admin";
    }

    @GetMapping("/new")
    String create(Model model) {
        model.addAttribute("form", new HouseForm(null,
                new HouseService.Metadata("", "", "", "", "#163B31", "#C6A568", null, null, null, "")));
        return editor(null, model);
    }

    @PostMapping("/new")
    String create(@AuthenticationPrincipal AccountPrincipal actor, @Valid @ModelAttribute("form") HouseForm form,
                  BindingResult errors, Model model, HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, editor(null, model), () -> {
            var house = houses.create(actor.actorId(), form.code(), form.metadata());
            return MvcForms.redirect("/houses/" + house.id(), flash, "success.house_created");
        });
    }

    @GetMapping("/{id}/edit")
    String edit(@PathVariable long id, Model model) {
        var house = houses.read(id);
        model.addAttribute("form", new HouseForm(house.code(), house.metadata()));
        return editor(id, model);
    }

    @PostMapping("/{id}/edit")
    String update(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id,
                  @Valid @ModelAttribute("form") HouseForm form, BindingResult errors, Model model,
                  HttpServletResponse response, RedirectAttributes flash) {
        return MvcForms.save(errors, response, editor(id, model), () -> {
            houses.update(actor.actorId(), id, form.metadata());
            return MvcForms.redirect("/houses/" + id, flash, "success.house_details_updated");
        });
    }

    @PostMapping("/{id}/delete")
    String delete(@AuthenticationPrincipal AccountPrincipal actor, @PathVariable long id, RedirectAttributes flash) {
        houses.delete(actor.actorId(), id);
        return MvcForms.redirect("/admin/houses", flash, "success.house_deleted");
    }

    private String editor(Long id, Model model) {
        if (id == null) {
            var catalog = houses.list();
            model.addAttribute("codes", Arrays.stream(HouseCode.values())
                    .filter(code -> catalog.stream().noneMatch(house -> house.code() == code)).toList());
        }
        model.addAttribute("editing", id != null);
        model.addAttribute("action", id == null ? "/admin/houses/new" : "/admin/houses/" + id + "/edit");
        return "house/form";
    }
}
