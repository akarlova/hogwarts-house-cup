package com.akarlova.hogwartshousecup.controller.rest;

import com.akarlova.hogwartshousecup.service.ServiceException;
import jakarta.validation.ConstraintViolationException;
import org.springframework.beans.TypeMismatchException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.Errors;
import org.springframework.validation.method.ParameterErrors;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.ServletRequestBindingException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;

import java.util.ArrayList;
import java.util.List;

@RestControllerAdvice(basePackageClasses = AuthController.class)
class RestErrors {

    record FieldError(String field, String message) {
    }

    @ExceptionHandler(ServiceException.class)
    ProblemDetail serviceError(ServiceException error) {
        var status = switch (error.getKind()) {
            case INVALID_INPUT -> HttpStatus.BAD_REQUEST;
            case FORBIDDEN -> HttpStatus.FORBIDDEN;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case CONFLICT -> HttpStatus.CONFLICT;
        };
        return ProblemDetail.forStatusAndDetail(status, error.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    ProblemDetail invalidBody(MethodArgumentNotValidException error) {
        return validation(fields(error.getBindingResult()));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    ProblemDetail invalidParameters(HandlerMethodValidationException error) {
        if (error.isForReturnValue()) {
            return ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR);
        }
        var errors = new ArrayList<FieldError>();
        for (var result : error.getParameterValidationResults()) {
            if (result instanceof ParameterErrors binding) {
                errors.addAll(fields(binding));
            } else {
                var name = result.getMethodParameter().getParameterName();
                result.getResolvableErrors().forEach(item -> errors.add(new FieldError(name, item.getDefaultMessage())));
            }
        }
        return validation(errors);
    }

    @ExceptionHandler(ConstraintViolationException.class)
    ProblemDetail constraintViolation(ConstraintViolationException error) {
        return validation(error.getConstraintViolations().stream()
                .map(item -> new FieldError(item.getPropertyPath().toString(), item.getMessage())).toList());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, TypeMismatchException.class,
            ServletRequestBindingException.class})
    ProblemDetail invalidInput() {
        return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Invalid or missing request data");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    ResponseEntity<ProblemDetail> unsupportedMethod(HttpRequestMethodNotSupportedException error) {
        return ResponseEntity.status(error.getStatusCode()).headers(error.getHeaders())
                .body(ProblemDetail.forStatus(error.getStatusCode()));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    ProblemDetail unsupportedMediaType() {
        return ProblemDetail.forStatus(HttpStatus.UNSUPPORTED_MEDIA_TYPE);
    }

    private static List<FieldError> fields(Errors errors) {
        return errors.getFieldErrors().stream()
                .map(item -> new FieldError(item.getField(), item.isBindingFailure() ? "Invalid value" : item.getDefaultMessage()))
                .toList();
    }

    private static ProblemDetail validation(List<FieldError> errors) {
        var problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_REQUEST, "Request validation failed");
        problem.setProperty("errors", errors);
        return problem;
    }
}
