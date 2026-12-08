package com.yigoheojang.configuration;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.List;
import java.util.Map;
import java.util.regex.Pattern;

import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.AnnotatedElementUtils;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.test.context.ContextConfigurationAttributes;
import org.springframework.test.context.ContextCustomizer;
import org.springframework.test.context.ContextCustomizerFactory;

public final class TestDatabaseContextCustomizerFactory implements ContextCustomizerFactory {

    private static final Pattern MYSQL_URL =
        Pattern.compile("(jdbc:mysql://[^/?]*)(?:/[^?]*)?(\\?.*)?");

    private static final ContextCustomizer TEST_DATABASE = (context, config) -> useTestDatabase(context);

    @Override
    public ContextCustomizer createContextCustomizer(Class<?> testClass,
        List<ContextConfigurationAttributes> configAttributes) {
        return AnnotatedElementUtils.hasAnnotation(testClass, SpringBootTest.class) ? TEST_DATABASE : null;
    }

    private static void useTestDatabase(ConfigurableApplicationContext context) {
        var environment = context.getEnvironment();
        if (environment.containsProperty("db.url")) {
            return;
        }

        // RootConfiguration이 Environment가 아닌 로컬 플레이스홀더로 db.properties를 로드하므로,
        // 테스트 DB(wallet_test) 치환을 위해 설정 파일을 직접 읽어 기존 URL을 가져온다.
        String configuredUrl;
        try {
            configuredUrl = PropertiesLoaderUtils.loadProperties(new ClassPathResource("db.properties"))
                .getProperty("db.url", "");
        } catch (IOException e) {
            throw new UncheckedIOException("Cannot read db.properties to configure wallet_test", e);
        }

        var url = MYSQL_URL.matcher(configuredUrl);
        if (!url.matches()) {
            throw new IllegalStateException("db.properties must contain a jdbc:mysql:// URL for wallet_test");
        }

        String options = url.group(2) == null ? "" : url.group(2);
        String testUrl = url.group(1) + "/wallet_test" + options;
        environment.getPropertySources().addLast(new MapPropertySource("testDatabase", Map.of("db.url", testUrl)));
    }
}
