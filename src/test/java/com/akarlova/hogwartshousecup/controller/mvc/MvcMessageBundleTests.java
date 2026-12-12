package com.akarlova.hogwartshousecup.controller.mvc;

import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;

import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MvcMessageBundleTests {

    @Test
    void bothBundlesCoverTheSameKeysAndTheTemplatesUseExistingMessages() throws IOException {
        Properties english = readBundle("messages.properties");
        Properties russian = readBundle("messages_ru.properties");
        assertEquals(english.stringPropertyNames(), russian.stringPropertyNames());
        for (String key : english.stringPropertyNames()) {
            assertFalse(english.getProperty(key).isBlank(), key);
            assertFalse(russian.getProperty(key).isBlank(), key);
        }
        assertTrue(russian.getProperty("ui.log_in").codePoints().anyMatch(code ->
                Character.UnicodeScript.of(code) == Character.UnicodeScript.CYRILLIC));
        var keys = Pattern.compile("#\\{([a-z][a-z0-9._]+)");
        var templates = new PathMatchingResourcePatternResolver().getResources("classpath*:templates/**/*.html");
        assertTrue(templates.length > 0);
        for (var template : templates) {
            var matcher = keys.matcher(template.getContentAsString(StandardCharsets.UTF_8));
            while (matcher.find()) {
                assertTrue(english.containsKey(matcher.group(1)), template.getFilename() + ": " + matcher.group(1));
            }
        }
    }

    private static Properties readBundle(String name) throws IOException {
        var result = new Properties();
        try (var input = new InputStreamReader(new ClassPathResource(name).getInputStream(), StandardCharsets.UTF_8)) {
            result.load(input);
        }
        return result;
    }
}
