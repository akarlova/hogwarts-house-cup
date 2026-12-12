package com.akarlova.hogwartshousecup.controller.mvc;

import jakarta.servlet.DispatcherType;
import jakarta.servlet.RequestDispatcher;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.i18n.LocaleContext;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;
import org.springframework.web.servlet.i18n.CookieLocaleResolver;
import org.springframework.web.servlet.i18n.LocaleChangeInterceptor;
import org.springframework.web.util.UriComponentsBuilder;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

@Configuration(proxyBeanMethods = false)
class MvcLanguage implements WebMvcConfigurer {

    private static final Locale RUSSIAN = Locale.forLanguageTag("ru");

    @Bean
    CookieLocaleResolver localeResolver() {
        var resolver = new CookieLocaleResolver("HOUSE_CUP_LANGUAGE") {
            @Override
            public Locale resolveLocale(HttpServletRequest request) {
                return isAdministrative(request) && RUSSIAN.equals(super.resolveLocale(request))
                        ? RUSSIAN : Locale.ENGLISH;
            }

            @Override
            public LocaleContext resolveLocaleContext(HttpServletRequest request) {
                return () -> resolveLocale(request);
            }
        };
        resolver.setDefaultLocale(Locale.ENGLISH);
        resolver.setCookieMaxAge(Duration.ofDays(365));
        resolver.setCookieSameSite("Lax");
        resolver.setRejectInvalidCookies(false);
        return resolver;
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        var change = new LocaleChangeInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler)
                    throws ServletException {
                request.setAttribute("navigationPath",
                        request.getRequestURI().substring(request.getContextPath().length()));
                if (!isAdministrative(request)) {
                    return true;
                }
                request.setAttribute("administrativeLanguage", true);
                request.setAttribute("englishLanguageLink", languageLink(request, "en"));
                request.setAttribute("russianLanguageLink", languageLink(request, "ru"));
                return request.getDispatcherType() != DispatcherType.REQUEST
                        || super.preHandle(request, response, handler);
            }

            @Override
            protected Locale parseLocaleValue(String value) {
                return switch (value) {
                    case "en" -> Locale.ENGLISH;
                    case "ru" -> RUSSIAN;
                    default -> throw new IllegalArgumentException("Unsupported interface language");
                };
            }
        };
        change.setParamName("lang");
        change.setHttpMethods("GET");
        change.setIgnoreInvalidLocale(true);
        registry.addInterceptor(change);
    }

    private static String languageLink(HttpServletRequest request, String language) {
        var link = UriComponentsBuilder.newInstance().queryParam("lang", language);
        var values = new HashMap<String, String>();
        for (String parameter : List.of("page", "sort", "houseId", "before", "error", "logout", "passwordChanged")) {
            String value = request.getParameter(parameter);
            if (value != null) {
                link.queryParam(parameter, "{" + parameter + "}");
                values.put(parameter, value);
            }
        }
        return link.encode().buildAndExpand(values).toUriString();
    }

    private static boolean isAdministrative(HttpServletRequest request) {
        String uri = request.getRequestURI();
        if (request.getDispatcherType() == DispatcherType.ERROR
                && request.getAttribute(RequestDispatcher.ERROR_REQUEST_URI) instanceof String original) {
            uri = original;
        }
        String path = uri.substring(request.getContextPath().length());
        return path.equals("/admin") || path.startsWith("/admin/")
                || path.equals("/profile") || path.startsWith("/profile/")
                || path.equals("/login") || path.equals("/register") || path.equals("/registration-pending");
    }
}
