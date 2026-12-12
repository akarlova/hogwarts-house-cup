package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.service.ServiceException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.context.MessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

import java.util.Locale;

@ControllerAdvice(basePackageClasses = MvcErrors.class)
class MvcErrors {

    private final MessageSource messages;

    MvcErrors(MessageSource messages) {
        this.messages = messages;
    }

    @ExceptionHandler(ServiceException.class)
    ModelAndView serviceError(ServiceException error, Locale locale) {
        String fallback = messages.getMessage("business.fallback", null, locale);
        return page(MvcForms.status(error), messages.getMessage(MvcForms.businessKey(error), null, fallback, locale));
    }

    @ExceptionHandler({ConstraintViolationException.class, TypeMismatchException.class, ServletRequestBindingException.class})
    ModelAndView invalidRequest(Locale locale) {
        return page(HttpStatus.BAD_REQUEST, messages.getMessage("ui.check_the_submitted_values_and_try_again", null, locale));
    }

    private static ModelAndView page(HttpStatus status, String message) {
        var view = new ModelAndView("error");
        view.setStatus(status);
        view.addObject("status", status.value());
        view.addObject("notice", message);
        return view;
    }
}
