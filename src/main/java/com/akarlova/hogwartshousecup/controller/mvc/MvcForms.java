package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.service.ServiceException;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.ConstraintViolationException;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.http.HttpStatus;
import org.springframework.validation.BindingResult;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.util.Set;
import java.util.function.Supplier;

import static com.akarlova.hogwartshousecup.service.ServiceException.Kind.INVALID_INPUT;

final class MvcForms {

    private MvcForms() {
    }

    static HttpStatus status(ServiceException error) {
        return switch (error.getKind()) {
            case INVALID_INPUT -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
    }

    static String save(BindingResult errors, HttpServletResponse response, String view, Supplier<String> action) {
        if (errors.hasErrors()) {
            response.setStatus(400);
            return view;
        }
        try {
            return action.get();
        } catch (ServiceException error) {
            response.setStatus(status(error).value());
            errors.reject("business", error.getMessage());
        } catch (ConstraintViolationException error) {
            response.setStatus(400);
            for (var violation : error.getConstraintViolations()) {
                errors.reject("constraint", violation.getMessage());
            }
        }
        return view;
    }

    static String redirect(String path, RedirectAttributes flash, String message) {
        flash.addFlashAttribute("success", message);
        return "redirect:" + path;
    }

    static PageRequest page(int page, String sort, Set<String> fields) {
        if (page < 0 || !fields.contains(sort)) {
            throw new ServiceException(INVALID_INPUT, "Choose a supported sort field and a nonnegative page.");
        }
        Sort order = sort.equals("id") ? Sort.by(Sort.Direction.DESC, "id") : Sort.by(sort).and(Sort.by("id"));
        return PageRequest.of(page, 15, order);
    }
}
