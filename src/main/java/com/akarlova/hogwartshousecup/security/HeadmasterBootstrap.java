package com.akarlova.hogwartshousecup.security;

import com.akarlova.hogwartshousecup.service.UserService;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

@Component
class HeadmasterBootstrap implements ApplicationRunner {

    private final UserService users;
    private final String username;
    private final String password;
    private final boolean required;

    HeadmasterBootstrap(UserService users, @Value("${HEADMASTER_USERNAME:headmaster}") String username,
                        @Value("${HEADMASTER_PASSWORD:}") String password,
                        @Value("${app.headmaster-bootstrap-required:false}") boolean required) {
        this.users = users;
        this.username = username;
        this.password = password;
        this.required = required;
    }

    @Override
    public void run(ApplicationArguments arguments) {
        users.initializeHeadmaster(username, password, required);
    }
}
