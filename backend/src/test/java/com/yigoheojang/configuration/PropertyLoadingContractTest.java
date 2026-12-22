package com.yigoheojang.configuration;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.URL;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.zaxxer.hikari.HikariDataSource;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.SpringApplication;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.support.PropertySourcesPlaceholderConfigurer;
import org.springframework.core.env.MapPropertySource;
import org.springframework.core.env.SystemEnvironmentPropertySource;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.DefaultResourceLoader;
import org.springframework.core.io.support.PropertiesLoaderUtils;
import org.springframework.mock.env.MockEnvironment;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.context.support.StandardServletEnvironment;

import com.wallet.auth.jwt.JwtTokenProvider;
import com.wallet.boot.RootConfiguration;
import com.wallet.boot.WalletApplication;

import redis.clients.jedis.HostAndPort;
import redis.clients.jedis.JedisPool;

class PropertyLoadingContractTest {
    private static final Set<String> HIDDEN_FILES = Set.of("db.properties", "redis.properties", "jwt.properties");
    private static final Pattern MYSQL_URL = Pattern.compile("(jdbc:mysql://[^/?,]+)(?:/[^?]*)?(\\?.*)?");

    @Test
    void orderedFilesAndAllWildcardJwtResourcesAreLoaded() throws Exception {
        try (var context = context(new MockEnvironment(), true, Probe.class)) {
            context.refresh();
            var probe = context.getBean(Probe.class);
            assertThat(probe.layer).isEqualTo("jwt-second");
            assertThat(probe.dbOnly).isEqualTo("db");
            assertThat(probe.redisOnly).isEqualTo("redis");
            assertThat(probe.jwtFirstOnly).isEqualTo("jwt-first");
            assertThat(probe.origin).isEqualTo("http://localhost:5173");
            assertThat(context.getBeansOfType(PropertySourcesPlaceholderConfigurer.class)).hasSize(1);
        }
    }

    @Test
    void externalPropertiesAndEnvironmentSecretsStayAheadOfClasspathFiles() throws Exception {
        var environment = new MockEnvironment();
        environment.getPropertySources().addFirst(new SystemEnvironmentPropertySource("systemEnvironment",
            Map.of("JWT_ACCESS_TOKEN_SECRET", "environment-access-secret-at-least-32-bytes",
                "APP_CORS_ALLOWED_ORIGIN", "https://frontend.example.invalid")));
        try (var context = context(environment, true, Probe.class, JwtTokenProvider.class)) {
            context.refresh();
            assertThat(context.getBean(Probe.class).origin).isEqualTo("https://frontend.example.invalid");
            assertThat(context.getBean(Probe.class).secret).isEqualTo("environment-access-secret-at-least-32-bytes");
            assertThat(context.getBean(JwtTokenProvider.class)).isNotNull();
        }
        environment.getPropertySources().addFirst(new MapPropertySource("systemProperties",
            Map.of("JWT_ACCESS_TOKEN_SECRET", "system-property-secret-at-least-32-bytes")));
        try (var context = context(environment, true, Probe.class)) {
            context.refresh();
            assertThat(context.getBean(Probe.class).secret).isEqualTo("system-property-secret-at-least-32-bytes");
        }
        environment.getPropertySources().addFirst(new MapPropertySource("commandLineArgs",
            Map.of("JWT_ACCESS_TOKEN_SECRET", "command-line-secret-at-least-32-bytes")));
        try (var context = context(environment, true, Probe.class)) {
            context.refresh();
            assertThat(context.getBean(Probe.class).secret).isEqualTo("command-line-secret-at-least-32-bytes");
        }
    }

    @Test
    void absentWildcardJwtFileRequiresExternalAccessTokenSecret() throws Exception {
        try (var context = context(new MockEnvironment(), false, JwtTokenProvider.class)) {
            assertThatThrownBy(context::refresh).hasStackTraceContaining("JWT_ACCESS_TOKEN_SECRET");
        }
        try (var context = context(accessTokenSecret(), false, JwtTokenProvider.class)) {
            context.refresh();
            assertThat(context.getBean(JwtTokenProvider.class)).isNotNull();
        }
    }

    @Test
    @DisplayName("공백 또는 32바이트 미만의 외부 Secret이면 컨텍스트 기동에 실패한다")
    void refresh_rejectsBlankOrShortExternalSecrets() throws Exception {
        for (String invalid : List.of("", "too-short", "x".repeat(31))) {
            var environment = accessTokenSecret().withProperty("JWT_ACCESS_TOKEN_SECRET", invalid);
            try (var context = context(environment, false, JwtTokenProvider.class)) {
                assertThatThrownBy(context::refresh)
                    .hasStackTraceContaining("JWT_ACCESS_TOKEN_SECRET must");
            }
        }
    }

    @Test
    @DisplayName("접속 설정 파일이 없으면 환경변수로 애플리케이션을 기동한다")
    void run_startsWithEnvironmentVariables_whenPropertyFilesAreAbsent() throws IOException {
        var variables = deploymentVariables();

        try (var context = runWithoutPropertyFiles(variables)) {
            var source = context.getBean(HikariDataSource.class);
            assertThat(source.getJdbcUrl().equals(variables.get("DB_URL")))
                .as("DataSource uses DB_URL").isTrue();
            try (var redis = context.getBean(JedisPool.class).getResource()) {
                HostAndPort address = ReflectionTestUtils.invokeMethod(redis.getClient(), "getHostAndPort");
                assertThat(address.getHost().equals(variables.get("REDIS_HOST")))
                    .as("Jedis uses REDIS_HOST").isTrue();
            }
        }
    }

    @ParameterizedTest
    @CsvSource({"DB_URL, db.url", "REDIS_HOST, redis.host"})
    @DisplayName("필수 접속 설정이 빠지면 누락된 키와 함께 기동에 실패한다")
    void run_rejectsMissingConnectionSetting(String variable, String key) throws IOException {
        var variables = deploymentVariables();
        variables.remove(variable);

        assertThatThrownBy(() -> {
            try (var ignored = runWithoutPropertyFiles(variables)) {
                // 예상과 달리 기동해도 컨텍스트를 닫는다.
            }
        }).hasStackTraceContaining("Could not resolve placeholder '" + key + "'");
    }

    private Map<String, Object> deploymentVariables() throws IOException {
        var variables = new HashMap<String, Object>();
        // 로컬과 CI의 테스트 접속 설정을 가져온 뒤 기동 시에는 환경변수 이름으로만 전달한다.
        for (String file : List.of("db.properties", "redis.properties")) {
            var properties = PropertiesLoaderUtils.loadProperties(new ClassPathResource(file));
            for (String key : properties.stringPropertyNames()) {
                String name = key.toUpperCase(Locale.ROOT).replace('.', '_').replace('-', '_');
                variables.put(name, System.getenv().getOrDefault(name, properties.getProperty(key)));
            }
        }
        var url = MYSQL_URL.matcher((String) variables.getOrDefault("DB_URL", ""));
        if (!url.matches()) {
            throw new IllegalStateException("A MySQL JDBC URL is required for wallet_test");
        }
        String options = url.group(2) == null ? "" : url.group(2);
        variables.put("DB_URL", url.group(1) + "/wallet_test" + options);
        variables.put("JWT_ACCESS_TOKEN_SECRET", "environment-access-secret-at-least-32-bytes");
        return variables;
    }

    private ConfigurableApplicationContext runWithoutPropertyFiles(Map<String, Object> variables) throws IOException {
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        ClassLoader filtered = new ClassLoader(original) {
            @Override
            public URL getResource(String name) {
                return HIDDEN_FILES.contains(name) ? null : super.getResource(name);
            }

            @Override
            public Enumeration<URL> getResources(String name) throws IOException {
                return HIDDEN_FILES.contains(name) ? Collections.emptyEnumeration() : super.getResources(name);
            }
        };

        Thread.currentThread().setContextClassLoader(filtered);
        try {
            for (String name : HIDDEN_FILES) {
                assertThat(new ClassPathResource(name).exists()).as(name).isFalse();
                assertThat(Collections.list(filtered.getResources(name))).as(name).isEmpty();
            }
            var environment = new StandardServletEnvironment();
            environment.getPropertySources().remove("systemProperties");
            environment.getPropertySources().replace("systemEnvironment",
                new SystemEnvironmentPropertySource("systemEnvironment", variables));
            var application = new SpringApplication(WalletApplication.class);
            application.setEnvironment(environment);
            application.setResourceLoader(new DefaultResourceLoader(filtered));
            application.setDefaultProperties(Map.of("server.port", 0, "management.server.port", 0));
            return application.run();
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
    }

    private MockEnvironment accessTokenSecret() {
        return new MockEnvironment()
            .withProperty("JWT_ACCESS_TOKEN_SECRET", "external-access-secret-at-least-32-bytes");
    }

    private AnnotationConfigApplicationContext context(MockEnvironment environment, boolean includeJwt,
        Class<?>... beans) throws IOException {
        // 실제 시크릿이 없는 격리된 클래스패스 픽스처로 운영 코드의 리소스 탐색기를 검증한다.
        ClassLoader original = Thread.currentThread().getContextClassLoader();
        PropertySourcesPlaceholderConfigurer configurer;
        try {
            Thread.currentThread().setContextClassLoader(new ClassLoader(original) {
                @Override
                public URL getResource(String name) {
                    if (name.equals("db.properties") || name.equals("redis.properties")) {
                        return original.getResource("configuration/properties/"
                            + name.replace(".properties", "-fixture.properties"));
                    }
                    return super.getResource(name);
                }

                @Override
                public Enumeration<URL> getResources(String name) throws IOException {
                    if (name.equals("jwt.properties")) {
                        return includeJwt ? Collections.enumeration(List.of(
                            new ClassPathResource("configuration/properties/jwt-first.properties").getURL(),
                            new ClassPathResource("configuration/properties/jwt-second.properties").getURL()))
                            : Collections.emptyEnumeration();
                    }
                    return super.getResources(name);
                }
            });
            configurer = RootConfiguration.propertyPlaceholderConfigurer();
        } finally {
            Thread.currentThread().setContextClassLoader(original);
        }
        var context = new AnnotationConfigApplicationContext();
        context.setEnvironment(environment);
        context.registerBean("propertyPlaceholderConfigurer", PropertySourcesPlaceholderConfigurer.class,
            () -> configurer);
        context.register(beans);
        return context;
    }

    static class Probe {
        @Value("${migration.layer}") String layer;
        @Value("${migration.db-only}") String dbOnly;
        @Value("${migration.redis-only}") String redisOnly;
        @Value("${migration.jwt-first-only}") String jwtFirstOnly;
        @Value("${app.cors.allowed-origin:http://localhost:5173}") String origin;
        @Value("${JWT_ACCESS_TOKEN_SECRET}") String secret;
    }
}
