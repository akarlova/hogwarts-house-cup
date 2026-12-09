package com.akarlova.hogwartshousecup.controller.mvc;

import com.akarlova.hogwartshousecup.service.ServiceException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.servlet.ModelAndView;

@ControllerAdvice(basePackageClasses = MvcErrors.class)
class MvcErrors {

    @ExceptionHandler(ServiceException.class)
    ModelAndView serviceError(ServiceException error) {
        return page(MvcForms.status(error), error.getMessage());
    }

    @ExceptionHandler({ConstraintViolationException.class, TypeMismatchException.class, ServletRequestBindingException.class})
    ModelAndView invalidRequest() {
        return page(HttpStatus.BAD_REQUEST, "Check the submitted values and try again.");
    }

    private static ModelAndView page(HttpStatus status, String message) {
        var view = new ModelAndView("error");
        view.setStatus(status);
        view.addObject("status", status.value());
        view.addObject("notice", message);
        return view;
    }
}
