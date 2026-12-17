package com.yigoheojang.testprobe;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.io.IOException;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;

import jakarta.servlet.FilterRegistration;
import jakarta.servlet.ServletContext;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;

import tools.jackson.databind.DeserializationFeature;
import tools.jackson.databind.MapperFeature;
import tools.jackson.databind.cfg.DateTimeFeature;
import tools.jackson.databind.cfg.EnumFeature;
import tools.jackson.databind.json.JsonMapper;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.boot.resttestclient.autoconfigure.AutoConfigureTestRestTemplate;
import org.springframework.boot.security.autoconfigure.web.servlet.SecurityFilterAutoConfiguration;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.web.error.ErrorPage;
import org.springframework.boot.web.error.ErrorPageRegistrar;
import org.springframework.boot.web.servlet.RegistrationBean;
import org.springframework.boot.webmvc.autoconfigure.WebMvcAutoConfiguration;
import org.springframework.context.ApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.ByteArrayHttpMessageConverter;
import org.springframework.http.converter.ResourceHttpMessageConverter;
import org.springframework.http.converter.ResourceRegionHttpMessageConverter;
import org.springframework.http.converter.StringHttpMessageConverter;
import org.springframework.http.converter.json.JacksonJsonHttpMessageConverter;
import org.springframework.http.converter.support.AllEncompassingFormHttpMessageConverter;
import org.springframework.http.converter.xml.Jaxb2RootElementHttpMessageConverter;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.web.firewall.FirewalledRequest;
import org.springframework.security.web.method.annotation.AuthenticationPrincipalArgumentResolver;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.filter.CharacterEncodingFilter;
import org.springframework.web.filter.FormContentFilter;
import org.springframework.web.servlet.mvc.method.annotation.RequestMappingHandlerAdapter;
import org.springframework.web.util.WebUtils;

import com.wallet.auth.jwt.JwtTokenProvider;
import com.wallet.boot.WalletApplication;
import com.wallet.member.domain.Member;
import com.wallet.member.mapper.MemberMapper;

@AutoConfigureTestRestTemplate
@SpringBootTest(
    classes = {
        WalletApplication.class,
        BootWebRuntimeContractIntegrationTest.TestProbeConfiguration.class
    },
    webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
    properties = {
        "JWT_ACCESS_TOKEN_SECRET=test-access-token-secret-at-least-32-bytes"
    }
)
class BootWebRuntimeContractIntegrationTest {

    @Value("${app.cors.allowed-origin:http://localhost:5173}")
    private String frontendOrigin;

    @Autowired
    private TestRestTemplate restTemplate;

    @Autowired
    private ServletContext servletContext;

    @Autowired
    private ApplicationContext applicationContext;

    @Autowired
    private RequestMappingHandlerAdapter handlerAdapter;

    @Autowired
    private JsonMapper jsonMapper;

    @Autowired
    private JwtTokenProvider jwtTokenProvider;

    @MockitoBean
    private MemberMapper memberMapper;

    @Test
    void autoConfiguredJsonMapperIsSharedByMvcAndAuthenticationErrors() throws Exception {
        assertThat(applicationContext.getBeansOfType(WebMvcAutoConfiguration.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(JsonMapper.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(FormContentFilter.class)).isEmpty();

        assertThat(jsonMapper.isEnabled(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES)).isFalse();
        assertThat(jsonMapper.isEnabled(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)).isFalse();
        assertThat(jsonMapper.isEnabled(DeserializationFeature.FAIL_ON_NULL_FOR_PRIMITIVES)).isFalse();
        assertThat(jsonMapper.isEnabled(DateTimeFeature.WRITE_DATES_AS_TIMESTAMPS)).isTrue();
        assertThat(jsonMapper.isEnabled(DateTimeFeature.ONE_BASED_MONTHS)).isTrue();
        assertThat(jsonMapper.isEnabled(EnumFeature.READ_ENUMS_USING_TO_STRING)).isFalse();
        assertThat(jsonMapper.isEnabled(EnumFeature.WRITE_ENUMS_USING_TO_STRING)).isFalse();
        assertThat(jsonMapper.isEnabled(MapperFeature.SORT_PROPERTIES_ALPHABETICALLY)).isFalse();
        assertThat(jsonMapper.isEnabled(MapperFeature.DEFAULT_VIEW_INCLUSION)).isFalse();

        assertThat(handlerAdapter.getMessageConverters()).<Class<?>>extracting(Object::getClass).containsExactly(
            ByteArrayHttpMessageConverter.class,
            StringHttpMessageConverter.class,
            ResourceHttpMessageConverter.class,
            ResourceRegionHttpMessageConverter.class,
            AllEncompassingFormHttpMessageConverter.class,
            JacksonJsonHttpMessageConverter.class,
            Jaxb2RootElementHttpMessageConverter.class
        );
        assertThat(((StringHttpMessageConverter) handlerAdapter.getMessageConverters().get(1))
            .getDefaultCharset()).isEqualTo(StandardCharsets.UTF_8);

        List<JacksonJsonHttpMessageConverter> jacksonConverters = handlerAdapter
            .getMessageConverters()
            .stream()
            .filter(JacksonJsonHttpMessageConverter.class::isInstance)
            .map(JacksonJsonHttpMessageConverter.class::cast)
            .toList();

        assertThat(jacksonConverters).hasSize(1);
        assertThat(jacksonConverters)
            .allSatisfy(converter -> assertThat(converter.getMapper()).isSameAs(jsonMapper));
        Object errorWriter = applicationContext.getBean("authenticationErrorWriter");
        assertThat(ReflectionTestUtils.getField(errorWriter, "jsonMapper"))
            .isSameAs(jsonMapper);

        ResponseEntity<String> response = restTemplate.getForEntity("/test-only/date", String.class);
        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isEqualTo("{\"value\":[2026,10,26,12,34,56]}");
        assertThat(jsonMapper.writeValueAsString(Map.of(
            "value", LocalDateTime.of(2026, 10, 26, 12, 34, 56)
        ))).isEqualTo(response.getBody());
    }

    @Test
    void servletContainerRegistersEachFilterExactlyOnce() {
        Map<String, ? extends FilterRegistration> registrations = servletContext.getFilterRegistrations();

        assertThat(registrations).containsKeys("encodingFilter", "springSecurityFilterChain")
            .doesNotContainKey("jwtAuthenticationFilter");
        assertThat(applicationContext.getBeansOfType(SecurityFilterAutoConfiguration.class)).hasSize(1);
        assertThat(applicationContext.getBeansOfType(UserDetailsService.class)).isEmpty();
        assertThat(registrations.values())
            .filteredOn(registration ->
                CharacterEncodingFilter.class.getName().equals(registration.getClassName()))
            .hasSize(1);
        assertThat(registrations.values())
            .filteredOn(registration ->
                registration.getClassName().contains("DelegatingFilterProxy"))
            .hasSize(1);
        assertThat(registrations.get("encodingFilter").getUrlPatternMappings())
            .containsExactly("/*");
        assertThat(registrations.get("springSecurityFilterChain").getUrlPatternMappings())
            .containsExactly("/*");
        assertThat(applicationContext.getBean("securityFilterChainRegistration", RegistrationBean.class).getOrder())
            .isGreaterThan(applicationContext.getBean("encodingFilterRegistration", RegistrationBean.class).getOrder());
    }

    @Test
    @DisplayName("공개 약관 API의 일반 경로에는 인증 없이 접근할 수 있다")
    void getTerms_allowsPublicPath() {
        var response = restTemplate.getForEntity("/api/terms", String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertDefaultSecurityHeaders(response.getHeaders());
    }

    @Test
    @DisplayName("MVC가 인증 principal 인자 리졸버를 등록한다")
    void configureMvc_registersAuthenticationPrincipalResolver() {
        assertThat(handlerAdapter.getArgumentResolvers())
            .anyMatch(AuthenticationPrincipalArgumentResolver.class::isInstance);
    }

    @Test
    @DisplayName("HS256 토큰으로 내 회원 정보를 조회하면 토큰의 회원만 반환한다")
    void getMyInfo_returnsTokenMember_whenAuthenticatedWithHs256() {
        Member memberA = member(42L, "member-a@example.com");
        Member memberB = member(43L, "member-b@example.com");
        when(memberMapper.findById(memberA.getMemberId())).thenReturn(memberA);
        when(memberMapper.findById(memberB.getMemberId())).thenReturn(memberB);

        var response = restTemplate.exchange("/api/members/me", HttpMethod.GET,
            new HttpEntity<>(activeMemberAuthorization(memberA)), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        var data = jsonMapper.readTree(response.getBody()).path("data");
        assertThat(data.path("memberId").asLong()).isEqualTo(memberA.getMemberId());
        assertThat(data.path("email").asString()).isEqualTo(memberA.getEmail());
        assertThat(response.getBody()).doesNotContain(memberB.getEmail());
        verify(memberMapper, never()).findById(memberB.getMemberId());
    }

    @Test
    @DisplayName("인증된 회원의 탈퇴 약관 조회 응답에 기본 보안 헤더가 포함된다")
    void getWithdrawalTerms_writesSecurityHeaders_whenMemberIsActive() {
        var response = restTemplate.exchange("/api/members/me/withdrawal-terms", HttpMethod.GET,
            new HttpEntity<>(activeMemberAuthorization()), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertDefaultSecurityHeaders(response.getHeaders());
    }

    @ParameterizedTest
    @ValueSource(strings = {"/api/terms;probe=1", "/api/terms%3Bprobe=1"})
    @DisplayName("공개 약관 API의 경로에 세미콜론이 포함되면 400을 반환한다")
    void getTerms_rejectsPathParameter(String path) {
        URI uri = URI.create(restTemplate.getRootUri() + path);
        var response = restTemplate.getForEntity(uri, String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getHeaders().getContentType()).isNotNull()
            .matches(MediaType.APPLICATION_JSON::isCompatibleWith);
        assertThat(response.getBody()).isNotNull();
        var error = jsonMapper.readTree(response.getBody());
        assertThat(error.path("status").asInt()).isEqualTo(400);
        assertThat(error.path("error").asString()).isEqualTo("Bad Request");
        assertThat(error.path("path").asString()).isEqualTo(path);
    }

    @Test
    @DisplayName("CORS 필터에서 종료된 preflight에는 서블릿 Allow 헤더가 없다")
    void preflight_omitsServletAllowHeader() {
        var response = preflight("/api/terms", frontendOrigin);

        assertThat(response.getHeaders().getFirst(HttpHeaders.ALLOW)).isNull();
    }

    @Test
    void preflightKeepsCorsContractAndTrailingSlashPathDoesNotMatch() {
        ResponseEntity<String> response = preflight("/api/terms", frontendOrigin);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getBody()).isNullOrEmpty();
        assertThat(response.getHeaders().getAccessControlAllowOrigin()).isEqualTo(frontendOrigin);
        assertThat(response.getHeaders().getAccessControlAllowMethods()).containsExactly(
            HttpMethod.GET, HttpMethod.POST, HttpMethod.PUT,
            HttpMethod.PATCH, HttpMethod.DELETE, HttpMethod.OPTIONS
        );
        assertThat(response.getHeaders().getAccessControlAllowHeaders())
            .containsExactlyInAnyOrder("Authorization", "Content-Type");
        assertThat(response.getHeaders().getAccessControlAllowCredentials()).isTrue();
        assertThat(response.getHeaders().getAccessControlMaxAge()).isEqualTo(1800);
        assertDefaultSecurityHeaders(response.getHeaders());

        ResponseEntity<String> trailingSlashResponse = restTemplate.getForEntity(
            "/test-only/date/",
            String.class
        );
        assertErrorResponse(
            trailingSlashResponse,
            HttpStatus.NOT_FOUND,
            "NOT_FOUND",
            "요청한 리소스를 찾을 수 없습니다."
        );
    }

    @Test
    void preflightRejectsUnallowedOriginWithoutAllowOriginHeader() {
        ResponseEntity<String> response = preflight("/api/terms", "https://unallowed.example.invalid");

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }

    @Test
    @DisplayName("허용 Origin의 카드 조회에 토큰이 없으면 CORS 헤더와 함께 401을 반환한다")
    void getUserCards_returnsUnauthorized_whenTokenIsMissing() {
        HttpHeaders headers = new HttpHeaders();
        headers.setOrigin(frontendOrigin);

        var response = restTemplate.exchange("/api/user-cards", HttpMethod.GET,
            new HttpEntity<>(headers), String.class);

        assertErrorResponse(response, HttpStatus.UNAUTHORIZED, "ACCESS_TOKEN_INVALID", "유효하지 않은 엑세스 토큰입니다.");
        assertAllowedOrigin(response);
        assertDefaultSecurityHeaders(response.getHeaders());
    }

    @Test
    @DisplayName("비허용 Origin의 일반 카드 조회는 403을 반환한다")
    void getUserCards_returnsForbidden_whenOriginIsUnallowed() {
        HttpHeaders headers = new HttpHeaders();
        headers.setOrigin("https://unallowed.example.invalid");

        var response = restTemplate.exchange("/api/user-cards", HttpMethod.GET,
            new HttpEntity<>(headers), String.class);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.FORBIDDEN);
        assertThat(response.getHeaders().getFirst(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).isNull();
    }

    @Test
    @DisplayName("유효한 토큰으로 미매칭 API를 요청하면 404를 반환한다")
    void getApi_returnsNotFound_whenPathIsUnmapped() {
        var response = restTemplate.exchange("/api/not-found", HttpMethod.GET,
            new HttpEntity<>(activeMemberAuthorization()), String.class);

        assertErrorResponse(response, HttpStatus.NOT_FOUND, "NOT_FOUND", "요청한 리소스를 찾을 수 없습니다.");
        assertDefaultSecurityHeaders(response.getHeaders());
    }

    @Test
    @DisplayName("허용 Origin과 유효한 토큰으로 미지원 메서드를 요청하면 405를 반환한다")
    void postMember_returnsMethodNotAllowed() {
        HttpHeaders headers = activeMemberAuthorization();
        headers.setOrigin(frontendOrigin);

        var response = restTemplate.exchange("/api/members/me", HttpMethod.POST,
            new HttpEntity<>(headers), String.class);

        assertErrorResponse(response, HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED", "지원하지 않는 HTTP 메서드입니다.");
        assertThat(response.getHeaders().getAllow())
            .containsExactlyInAnyOrder(HttpMethod.GET, HttpMethod.PATCH, HttpMethod.DELETE);
        assertAllowedOrigin(response);
        assertDefaultSecurityHeaders(response.getHeaders());
    }

    @Test
    @DisplayName("API 경로로 전달된 ERROR 디스패치는 인증 없이 오류 응답을 반환한다")
    void errorDispatch_reachesApiErrorHandler() {
        var directRequest = restTemplate.getForEntity("/api/test-only/error-page", String.class);
        var errorDispatch = restTemplate.getForEntity("/test-only/send-error", String.class);

        assertThat(directRequest.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(errorDispatch.getStatusCode()).isEqualTo(HttpStatus.GONE);
        assertThat(errorDispatch.getBody()).isEqualTo("ERROR");
        assertThat(errorDispatch.getHeaders().getFirst("Test-Firewalled-Request")).isEqualTo("true");
    }

    @Test
    void jwtFilterAppliesOnlyToApiUrlPattern() {
        ResponseEntity<String> apiResponse = restTemplate.getForEntity("/api/not-found", String.class);
        ResponseEntity<String> nonApiResponse = restTemplate.getForEntity(
            "/test-only/date",
            String.class
        );

        assertThat(apiResponse.getStatusCode()).isEqualTo(HttpStatus.UNAUTHORIZED);
        assertThat(apiResponse.getHeaders().getContentType())
            .isEqualTo(MediaType.parseMediaType("application/json;charset=UTF-8"));
        assertThat(apiResponse.getBody()).isEqualTo(
            "{\"success\":false,\"code\":\"ACCESS_TOKEN_INVALID\","
                + "\"message\":\"유효하지 않은 엑세스 토큰입니다.\",\"data\":null}"
        );
        assertThat(nonApiResponse.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(List.of(
            HttpHeaders.CACHE_CONTROL, HttpHeaders.PRAGMA, HttpHeaders.EXPIRES,
            "X-Content-Type-Options", "X-Frame-Options", "X-XSS-Protection", "Strict-Transport-Security"
        )).allSatisfy(name -> assertThat(nonApiResponse.getHeaders().getFirst(name)).isNull());
    }

    @Test
    void jacksonRequestContractsArePreservedAndMalformedJsonReturnsBadRequest() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);

        ResponseEntity<String> compatible = restTemplate.postForEntity(
            "/test-only/json",
            new HttpEntity<>(
                "{\"count\":null,\"mode\":\"ACTIVE\",\"unknown\":true} {\"ignored\":true}",
                headers
            ),
            String.class
        );
        assertThat(compatible.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(compatible.getBody()).isEqualTo("{\"count\":0,\"mode\":\"ACTIVE\"}");

        ResponseEntity<String> malformed = restTemplate.postForEntity(
            "/test-only/json",
            new HttpEntity<>("{\"count\":", headers),
            String.class
        );
        assertErrorResponse(
            malformed,
            HttpStatus.BAD_REQUEST,
            "INPUT_INVALID",
            "입력값이 올바르지 않습니다."
        );
    }

    @Test
    void unmatchedPathReturnsNotFound() {
        ResponseEntity<String> response = restTemplate.getForEntity("/test-only/not-found", String.class);

        assertErrorResponse(
            response,
            HttpStatus.NOT_FOUND,
            "NOT_FOUND",
            "요청한 리소스를 찾을 수 없습니다."
        );
    }

    @Test
    void unsupportedMethodReturnsMethodNotAllowedWithAllowHeader() {
        ResponseEntity<String> response = restTemplate.exchange(
            "/test-only/date",
            HttpMethod.POST,
            HttpEntity.EMPTY,
            String.class
        );

        assertErrorResponse(
            response,
            HttpStatus.METHOD_NOT_ALLOWED,
            "METHOD_NOT_ALLOWED",
            "지원하지 않는 HTTP 메서드입니다."
        );
        assertThat(response.getHeaders().getAllow()).contains(HttpMethod.GET, HttpMethod.PATCH);
    }

    @Test
    void unexpectedExceptionKeepsInternalServerErrorContract() {
        ResponseEntity<String> response = restTemplate.getForEntity(
            "/test-only/unexpected-error",
            String.class
        );

        assertErrorResponse(
            response,
            HttpStatus.INTERNAL_SERVER_ERROR,
            "SERVER_INTERNAL_ERROR",
            "서버 내부 오류가 발생했습니다."
        );
    }

    @Test
    void characterEncodingFilterDecodesUtf8FormBody() {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_FORM_URLENCODED);
        HttpEntity<String> request = new HttpEntity<>(
            "value=%ED%95%9C%EA%B8%80-%EC%9D%B8%EC%BD%94%EB%94%A9",
            headers
        );

        ResponseEntity<String> response = restTemplate.postForEntity(
            "/test-only/encoding",
            request,
            String.class
        );

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(response.getHeaders().getContentType())
            .isEqualTo(MediaType.parseMediaType("text/plain;charset=UTF-8"));
        assertThat(response.getBody()).isEqualTo("한글-인코딩");
    }

    private ResponseEntity<String> preflight(String path, String origin) {
        HttpHeaders headers = new HttpHeaders();
        headers.setOrigin(origin);
        headers.setAccessControlRequestMethod(HttpMethod.GET);
        headers.setAccessControlRequestHeaders(List.of("Authorization", "Content-Type"));
        return restTemplate.exchange(
            path,
            HttpMethod.OPTIONS,
            new HttpEntity<>(headers),
            String.class
        );
    }

    private HttpHeaders activeMemberAuthorization() {
        return activeMemberAuthorization(member(42L, "test@example.com"));
    }

    private HttpHeaders activeMemberAuthorization(Member member) {
        when(memberMapper.findStatusById(member.getMemberId())).thenReturn("ACTIVE");
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(jwtTokenProvider.createAccessToken(member));
        return headers;
    }

    private static Member member(long memberId, String email) {
        Member member = Member.createSignupMember(email, "encoded-password", "회원", "별명");
        ReflectionTestUtils.setField(member, "memberId", memberId);
        return member;
    }

    private void assertAllowedOrigin(ResponseEntity<String> response) {
        assertThat(response.getHeaders().get(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN)).containsExactly(frontendOrigin);
        assertThat(response.getHeaders().get(HttpHeaders.ACCESS_CONTROL_ALLOW_CREDENTIALS)).containsExactly("true");
    }

    private static void assertDefaultSecurityHeaders(HttpHeaders headers) {
        assertThat(headers.getFirst(HttpHeaders.CACHE_CONTROL))
            .isEqualTo("no-cache, no-store, max-age=0, must-revalidate");
        assertThat(headers.getFirst(HttpHeaders.PRAGMA)).isEqualTo("no-cache");
        assertThat(headers.getFirst(HttpHeaders.EXPIRES)).isEqualTo("0");
        assertThat(headers.getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(headers.getFirst("X-Frame-Options")).isEqualTo("DENY");
        assertThat(headers.getFirst("X-XSS-Protection")).isEqualTo("0");
        assertThat(headers.getFirst("Strict-Transport-Security")).isNull();
    }

    private void assertErrorResponse(
        ResponseEntity<String> response,
        HttpStatus status,
        String code,
        String message
    ) {
        assertThat(response.getStatusCode()).isEqualTo(status);
        assertThat(response.getBody()).isEqualTo(
            "{\"success\":false,\"code\":\"" + code + "\",\"message\":\""
                + message + "\",\"data\":null}"
        );
    }

    @TestConfiguration(proxyBeanMethods = false)
    static class TestProbeConfiguration {

        @Bean
        TestProbeController testProbeController() {
            return new TestProbeController();
        }

        @Bean
        ErrorPageRegistrar testErrorPage() {
            return registry -> registry.addErrorPages(new ErrorPage(HttpStatus.GONE, "/api/test-only/error-page"));
        }
    }

    @RestController
    static class TestProbeController {

        @GetMapping("/test-only/date")
        Map<String, LocalDateTime> date() {
            return Map.of("value", LocalDateTime.of(2026, 10, 26, 12, 34, 56));
        }

        @PatchMapping("/test-only/date")
        Map<String, LocalDateTime> updateDate() {
            return date();
        }

        @GetMapping("/test-only/unexpected-error")
        void unexpectedError() {
            throw new IllegalStateException("test-only unexpected error");
        }

        @GetMapping("/test-only/send-error")
        void sendError(HttpServletResponse response) throws IOException {
            response.sendError(HttpStatus.GONE.value());
        }

        @GetMapping("/api/test-only/error-page")
        ResponseEntity<String> errorPage(HttpServletRequest request) {
            boolean firewalled = WebUtils.getNativeRequest(request, FirewalledRequest.class) != null;
            return ResponseEntity.status(HttpStatus.GONE)
                .header("Test-Firewalled-Request", Boolean.toString(firewalled))
                .body(request.getDispatcherType().name());
        }

        @PostMapping(
            value = "/test-only/encoding",
            consumes = MediaType.APPLICATION_FORM_URLENCODED_VALUE,
            produces = MediaType.TEXT_PLAIN_VALUE
        )
        String encoding(@RequestParam String value) {
            return value;
        }

        @PostMapping(
            value = "/test-only/json",
            consumes = MediaType.APPLICATION_JSON_VALUE,
            produces = MediaType.APPLICATION_JSON_VALUE
        )
        JsonProbeRequest json(@RequestBody JsonProbeRequest request) {
            return request;
        }
    }

    record JsonProbeRequest(int count, ProbeMode mode) { }

    enum ProbeMode {
        ACTIVE
    }
}
