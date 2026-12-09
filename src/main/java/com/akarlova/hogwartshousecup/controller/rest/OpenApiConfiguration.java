package com.akarlova.hogwartshousecup.controller.rest;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.info.Info;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.security.SecurityRequirement;
import io.swagger.v3.oas.models.security.SecurityScheme;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.servlet.HandlerInterceptor;
import org.springframework.web.servlet.config.annotation.InterceptorRegistry;
import org.springframework.web.servlet.config.annotation.WebMvcConfigurer;

import static io.swagger.v3.oas.models.PathItem.HttpMethod.GET;
import static io.swagger.v3.oas.models.PathItem.HttpMethod.POST;

@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(name = "springdoc.swagger-ui.enabled", havingValue = "true")
class OpenApiConfiguration implements WebMvcConfigurer {

    private static final String SESSION = "browserSession";
    private static final String CSRF = "csrfToken";
    private static final String TOKEN_COOKIE = "SWAGGER-CSRF";

    @Bean
    OpenAPI houseCupApi() {
        return new OpenAPI().info(new Info().title("Hogwarts House Cup API").version("1")
                .description("Manage competitions, record house points and read published results. "
                        + "Sign in at /login with the same browser. Swagger sends the session CSRF token on write requests."))
                .components(new Components()
                        .addSecuritySchemes(SESSION, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.COOKIE).name("SESSION")
                                .description("Set by Spring Security through the standard /login page."))
                        .addSecuritySchemes(CSRF, new SecurityScheme().type(SecurityScheme.Type.APIKEY)
                                .in(SecurityScheme.In.HEADER).name("X-CSRF-TOKEN")
                                .description("Provided by Swagger UI or GET /api/auth/csrf.")));
    }

    @Bean
    OpenApiCustomizer documentHttpContract() {
        return api -> api.getPaths().forEach((path, item) -> item.readOperationsMap().forEach((method, operation) -> {
            boolean read = method == GET;
            boolean publicAccess = path.startsWith("/api/display/") || path.equals("/api/auth/csrf")
                    || path.equals("/api/auth/register")
                    || read && (path.equals("/api/houses") || path.equals("/api/houses/{id}"));
            var requirement = new SecurityRequirement();
            if (!publicAccess) {
                requirement.addList(SESSION);
            }
            if (!read) {
                requirement.addList(CSRF);
            }
            if (!requirement.isEmpty()) {
                operation.addSecurityItem(requirement);
            }

            var responses = operation.getResponses();
            responses.putIfAbsent("400", problem("Invalid request or parameters"));
            if (!publicAccess) {
                responses.putIfAbsent("401", new ApiResponse().description("Authentication required"));
            }
            if (!read || !publicAccess) {
                responses.putIfAbsent("403", new ApiResponse().description("Insufficient privileges or missing CSRF token"));
            }
            if (path.contains("{") || path.startsWith("/api/display/") && !path.equals("/api/display/state")) {
                responses.putIfAbsent("404", problem("Resource not found"));
            }
            if (!read || path.endsWith("-preview")) {
                responses.putIfAbsent("409", problem("Business state conflict"));
            }

            if (method == POST
                    && (path.equals("/api/users") || path.equals("/api/houses") || path.equals("/api/competitions")
                    || path.endsWith("/activities") || path.endsWith("/tie-breakers") || path.equals("/api/point-transactions"))) {
                var ok = responses.get("200");
                if (ok != null) {
                    var created = new ApiResponse().description("Created").content(ok.getContent())
                            .addHeaderObject("Location", new Header()
                                    .description("URI of the created resource").schema(new Schema<String>().type("string")));
                    responses.addApiResponse("201", created);
                    if (path.equals("/api/point-transactions")) {
                        ok.setDescription("Previously accepted adjustment replayed");
                    } else {
                        responses.remove("200");
                    }
                }
            }
            if (path.equals("/api/display/state")) {
                responses.addApiResponse("204", new ApiResponse().description("No competition is available"));
            }
        }));
    }

    private static ApiResponse problem(String description) {
        return new ApiResponse().description(description).content(new Content().addMediaType("application/problem+json",
                new MediaType().schema(new Schema<>().type("object")
                        .addProperty("status", new Schema<Integer>().type("integer"))
                        .addProperty("detail", new Schema<String>().type("string"))
                        .addProperty("errors", new Schema<>().type("array").items(new Schema<>().type("object")
                                .addProperty("field", new Schema<String>().type("string"))
                                .addProperty("message", new Schema<String>().type("string")))))));
    }

    @Override
    public void addInterceptors(InterceptorRegistry registry) {
        registry.addInterceptor(new HandlerInterceptor() {
            @Override
            public boolean preHandle(HttpServletRequest request, HttpServletResponse response, Object handler) {
                // Publish a masked copy for Springdoc's cookie integration. The original token stays in the session.
                CsrfToken csrf = (CsrfToken) request.getAttribute(CsrfToken.class.getName());
                response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(TOKEN_COOKIE, csrf.getToken())
                        .path(request.getContextPath() + "/swagger-ui")
                        .sameSite("Strict").secure(request.isSecure()).build().toString());
                response.setHeader(HttpHeaders.CACHE_CONTROL, "no-store");
                return true;
            }
        }).addPathPatterns("/swagger-ui/index.html");
    }
}
