package com.wallet.boot;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import tools.jackson.databind.json.JsonMapper;

@AutoConfigureTestRestTemplate
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {
    "management.server.port=0",
    "mail.host=localhost",
    "mail.port=2525",
    "mail.smtp.connectiontimeout=1000"
})
class ActuatorPrometheusIntegrationTest {
    private static final List<String> REQUIRED_METRICS = List.of(
        "http_server_requests_seconds_count", "jvm_memory_used_bytes", "hikaricp_connections_active",
        "tomcat_threads_busy_threads"
    );
    private static final String APPLICATION_TAG = "application=\"yigo-heojang-backend\"";

    @LocalServerPort
    private int apiPort;

    @LocalManagementPort
    private int managementPort;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private JsonMapper jsonMapper;

    @Test
    @DisplayName("관리 포트에서 필수 지표를 애플리케이션 태그가 붙은 Prometheus 텍스트로 반환한다")
    void prometheus_returnsTaggedMetrics() {
        assertThat(managementPort).isPositive().isNotEqualTo(apiPort);
        assertThat(restTemplate.getForEntity("/api/terms", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        var response = getManagement("/actuator/prometheus");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var contentType = response.getHeaders().getContentType();
        assertThat(contentType).isNotNull();
        assertThat(contentType.isCompatibleWith(MediaType.TEXT_PLAIN)).isTrue();
        assertThat(response.getBody()).isNotBlank();

        var samples = response.getBody().lines().filter(line -> !line.isBlank() && !line.startsWith("#")).toList();
        for (String metric : REQUIRED_METRICS) {
            assertThat(samples).as("samples for %s", metric).anyMatch(line -> line.startsWith(metric + "{"));
        }
        assertThat(samples).allSatisfy(line -> assertThat(line).contains(APPLICATION_TAG));
    }

    @Test
    @DisplayName("약관 조회 응답 시간을 해당 API 경로의 히스토그램에 기록한다")
    void prometheus_recordsHistogram_whenTermsAreRequested() {
        assertThat(restTemplate.getForEntity("/api/terms", String.class).getStatusCode()).isEqualTo(HttpStatus.OK);

        var response = getManagement("/actuator/prometheus");
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNotBlank();
        assertThat(response.getBody().lines().toList()).anyMatch(line ->
            line.startsWith("http_server_requests_seconds_bucket{") && line.contains("uri=\"/api/terms\"")
        );
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/prometheus", "/actuator/env", "/actuator/heapdump"})
    @DisplayName("API 포트에서 관리 경로를 차단한다")
    void actuator_isUnavailable_whenRequestedOnApiPort(String path) {
        var response = restTemplate.getForEntity(path, String.class);

        assertThat(response.getStatusCode()).isIn(HttpStatus.UNAUTHORIZED, HttpStatus.NOT_FOUND);
        assertThat(response.getBody() == null ? "" : response.getBody())
            .doesNotContain(REQUIRED_METRICS.toArray(String[]::new))
            .doesNotContain("\"propertySources\"");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator", "/actuator/env", "/actuator/beans", "/actuator/heapdump"})
    @DisplayName("관리 포트에서 허용하지 않은 경로는 404를 반환한다")
    void actuator_returnsNotFound_whenManagementPathIsNotExposed(String path) {
        assertThat(getManagement(path).getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
    }

    @Test
    @DisplayName("메일 서버에 연결할 수 없어도 상태 확인은 200과 UP 상태만 반환한다")
    void health_returnsUp_whenMailServerIsUnavailable() {
        var response = getManagement("/actuator/health");

        assertThat(response.getStatusCode()).as("health response: %s", response.getBody()).isEqualTo(HttpStatus.OK);
        assertThat(jsonMapper.readTree(response.getBody())).isEqualTo(jsonMapper.readTree("{\"status\":\"UP\"}"));
    }

    @Test
    @DisplayName("토큰 없이 내 정보를 요청하면 401과 ACCESS_TOKEN_INVALID를 반환한다")
    void getMyMember_returnsAccessTokenInvalid_whenTokenIsMissing() {
        var response = restTemplate.getForEntity("/api/members/me", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(jsonMapper.readTree(response.getBody()).path("code").asString()).isEqualTo("ACCESS_TOKEN_INVALID");
    }

    private ResponseEntity<String> getManagement(String path) {
        return restTemplate.getForEntity("http://localhost:" + managementPort + path, String.class);
    }
}
