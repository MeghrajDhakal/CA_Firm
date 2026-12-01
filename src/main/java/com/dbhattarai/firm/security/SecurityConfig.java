package com.dbhattarai.firm.security;

import com.dbhattarai.firm.portal.UserRepository;
import jakarta.servlet.DispatcherType;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configuration.EnableWebSecurity;
import org.springframework.security.crypto.argon2.Argon2PasswordEncoder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.DelegatingPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.AccessDeniedHandler;
import org.springframework.security.web.authentication.AnonymousAuthenticationFilter;
import org.springframework.security.web.authentication.LoginUrlAuthenticationEntryPoint;
import org.springframework.security.web.authentication.UsernamePasswordAuthenticationFilter;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.security.web.firewall.RequestRejectedHandler;
import org.springframework.security.web.header.HeaderWriterFilter;
import org.springframework.security.web.header.writers.ReferrerPolicyHeaderWriter;
import org.springframework.security.web.header.writers.StaticHeadersWriter;
import org.springframework.web.cors.CorsConfiguration;
import org.springframework.web.cors.CorsConfigurationSource;
import org.springframework.web.cors.UrlBasedCorsConfigurationSource;
import tools.jackson.databind.ObjectMapper;

/**
 * Spring Security configuration enforcing RBAC, CSRF on session-based APIs,
 * dynamic CSP nonces, proxy-aware rate limiting (public + login/MFA), fail-closed TOTP MFA,
 * immediate disabled-user revocation, Argon2id password hashing, and strict CORS.
 */
@Configuration
@EnableWebSecurity
@EnableMethodSecurity
public class SecurityConfig {

    private final ObjectProvider<ObjectMapper> objectMapperProvider;
    private final RateLimitService rateLimitService;
    private final AuditService auditService;
    private final MfaAuthenticationSuccessHandler mfaAuthenticationSuccessHandler;
    private final PortalAuthFailureHandler portalAuthFailureHandler;
    private final UserRepository userRepository;
    private final int authUserIpCapacity;
    private final int authIpCapacity;
    private final long authRateLimitWindowSeconds;
    private final int usernameGlobalCapacity;
    private final long usernameGlobalWindowSeconds;
    private final long usernameGlobalMaxDelayMs;
    private final List<String> allowedOrigins;

    public SecurityConfig(
            ObjectProvider<ObjectMapper> objectMapperProvider,
            RateLimitService rateLimitService,
            AuditService auditService,
            MfaAuthenticationSuccessHandler mfaAuthenticationSuccessHandler,
            PortalAuthFailureHandler portalAuthFailureHandler,
            UserRepository userRepository,
            @Value("${app.rate-limit.auth.user-ip-capacity:5}") int authUserIpCapacity,
            @Value("${app.rate-limit.auth.ip-capacity:30}") int authIpCapacity,
            @Value("${app.rate-limit.auth.window-seconds:900}") long authRateLimitWindowSeconds,
            @Value("${app.rate-limit.auth.username-global-capacity:20}") int usernameGlobalCapacity,
            @Value("${app.rate-limit.auth.username-global-window-seconds:900}") long usernameGlobalWindowSeconds,
            @Value("${app.rate-limit.auth.username-global-max-delay-ms:3000}") long usernameGlobalMaxDelayMs,
            @Value("${app.cors.allowed-origins:http://localhost:3000,https://dbhattarai.co.in,https://www.dbhattarai.co.in}")
            String allowedOriginsRaw) {
        this.objectMapperProvider = objectMapperProvider;
        this.rateLimitService = rateLimitService;
        this.auditService = auditService;
        this.mfaAuthenticationSuccessHandler = mfaAuthenticationSuccessHandler;
        this.portalAuthFailureHandler = portalAuthFailureHandler;
        this.userRepository = userRepository;
        this.authUserIpCapacity = authUserIpCapacity;
        this.authIpCapacity = authIpCapacity;
        this.authRateLimitWindowSeconds = authRateLimitWindowSeconds;
        this.usernameGlobalCapacity = usernameGlobalCapacity;
        this.usernameGlobalWindowSeconds = usernameGlobalWindowSeconds;
        this.usernameGlobalMaxDelayMs = usernameGlobalMaxDelayMs;
        this.allowedOrigins = Arrays.stream(allowedOriginsRaw.split(","))
                .map(String::trim)
                .filter(origin -> !origin.isEmpty() && !"*".equals(origin))
                .toList();
    }

    @Bean
    public PasswordEncoder passwordEncoder() {
        Map<String, PasswordEncoder> encoders = new HashMap<>();
        encoders.put("argon2", Argon2PasswordEncoder.defaultsForSpringSecurity_v5_8());
        encoders.put("bcrypt", new BCryptPasswordEncoder());
        DelegatingPasswordEncoder delegating = new DelegatingPasswordEncoder("argon2", encoders);
        delegating.setDefaultPasswordEncoderForMatches(encoders.get("argon2"));
        return delegating;
    }

    @Bean
    public SecurityFilterChain securityFilterChain(HttpSecurity http) throws Exception {
        AuthenticationEntryPoint entryPoint = apiAwareAuthenticationEntryPoint();
        AccessDeniedHandler deniedHandler = apiAwareAccessDeniedHandler();

        http
            .addFilterBefore(new CspNonceFilter(), HeaderWriterFilter.class)
            .addFilterBefore(
                new PublicPostRateLimitFilter(rateLimitService),
                UsernamePasswordAuthenticationFilter.class)
            .addFilterBefore(
                new AuthRateLimitFilter(
                    rateLimitService,
                    auditService,
                    authUserIpCapacity,
                    authIpCapacity,
                    authRateLimitWindowSeconds,
                    usernameGlobalCapacity,
                    usernameGlobalWindowSeconds,
                    usernameGlobalMaxDelayMs),
                UsernamePasswordAuthenticationFilter.class)
            .addFilterAfter(new MfaEnforcementFilter(userRepository), AnonymousAuthenticationFilter.class)
            .cors(cors -> cors.configurationSource(corsConfigurationSource()))
            .csrf(csrf -> csrf
                .csrfTokenRepository(CookieCsrfTokenRepository.withHttpOnlyFalse())
                .csrfTokenRequestHandler(new CsrfTokenRequestAttributeHandler())
                .ignoringRequestMatchers(request -> "POST".equalsIgnoreCase(request.getMethod())
                    && ("/api/consultations/book".equals(request.getRequestURI())
                        || "/api/consultations/quick-callback".equals(request.getRequestURI())
                        || "/api/assistant/ask".equals(request.getRequestURI())))
            )
            .headers(headers -> headers
                .contentTypeOptions(Customizer.withDefaults())
                .frameOptions(frame -> frame.sameOrigin())
                .referrerPolicy(referrer -> referrer
                    .policy(ReferrerPolicyHeaderWriter.ReferrerPolicy.STRICT_ORIGIN_WHEN_CROSS_ORIGIN))
                .permissionsPolicyHeader(permissions -> permissions
                    .policy("camera=(), microphone=(), geolocation=()"))
                .httpStrictTransportSecurity(hsts -> hsts
                    .includeSubDomains(true)
                    .maxAgeInSeconds(31536000)
                    .requestMatcher(request -> true))
                .addHeaderWriter(new StaticHeadersWriter(
                    "Cross-Origin-Opener-Policy", "same-origin-allow-popups"))
            )
            .authorizeHttpRequests(auth -> auth
                .dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                .requestMatchers(
                    "/",
                    "/static",
                    "/health",
                    "/error",
                    "/css/**",
                    "/js/**",
                    "/fonts/**",
                    "/assets/**",
                    "/favicon.ico",
                    "/api/compliance/**",
                    "/api/offices/**",
                    "/api/assistant/**",
                    "/portal/login"
                ).permitAll()
                .requestMatchers(HttpMethod.GET, "/api/consultations/practice-areas").permitAll()
                .requestMatchers(HttpMethod.POST, "/api/consultations/book", "/api/consultations/quick-callback")
                .permitAll()
                .requestMatchers("/api/billing/**", "/api/consultations/inquiries", "/api/consultations/inquiries/**",
                        "/api/portal/outbox/**", "/api/portal/audit-events", "/api/portal/audit-events/**",
                        "/api/portal/system-status", "/api/portal/udin/**",
                        "/api/portal/clients/**", "/api/portal/users/**")
                .hasRole("ADMIN")
                .requestMatchers("/api/portal/my/**").hasRole("CLIENT")
                .requestMatchers("/api/portal/tasks/**", "/api/portal/engagements/**", "/api/portal/vault/**")
                .hasAnyRole("ADMIN", "EMPLOYEE")
                .requestMatchers("/portal", "/portal/**", "/api/portal/**", "/api/portal/me/password").authenticated()
                .anyRequest().authenticated()
            )
            .exceptionHandling(ex -> ex
                .authenticationEntryPoint(entryPoint)
                .accessDeniedHandler(deniedHandler)
            )
            .formLogin(form -> form
                .loginPage("/portal/login")
                .loginProcessingUrl("/portal/login")
                .successHandler(mfaAuthenticationSuccessHandler)
                .failureHandler(portalAuthFailureHandler)
                .permitAll()
            )
            .logout(logout -> logout
                .logoutUrl("/logout")
                .logoutSuccessUrl("/portal/login?logout")
                .permitAll()
            );

        return http.build();
    }

    @Bean
    public CorsConfigurationSource corsConfigurationSource() {
        CorsConfiguration configuration = new CorsConfiguration();
        configuration.setAllowedOrigins(
            allowedOrigins.isEmpty() ? List.of("http://localhost:3000") : allowedOrigins
        );
        configuration.setAllowedMethods(List.of("GET", "POST", "PUT", "PATCH", "DELETE", "OPTIONS"));
        configuration.setAllowedHeaders(List.of(
            "Authorization", "Content-Type", "X-Requested-With", "X-CSRF-TOKEN", "X-XSRF-TOKEN"));
        configuration.setAllowCredentials(true);
        configuration.setMaxAge(3600L);

        UrlBasedCorsConfigurationSource source = new UrlBasedCorsConfigurationSource();
        source.registerCorsConfiguration("/**", configuration);
        return source;
    }

    @Bean
    public RequestRejectedHandler requestRejectedHandler() {
        return (request, response, requestRejectedException) ->
                writeJsonError(response, HttpStatus.BAD_REQUEST, "Malformed or rejected request URL.");
    }

    private AuthenticationEntryPoint apiAwareAuthenticationEntryPoint() {
        LoginUrlAuthenticationEntryPoint loginEntryPoint = new LoginUrlAuthenticationEntryPoint("/portal/login");
        return (request, response, authException) -> {
            if (isApiRequest(request)) {
                writeJsonError(response, HttpStatus.UNAUTHORIZED, "Authentication required");
            } else {
                loginEntryPoint.commence(request, response, authException);
            }
        };
    }

    private AccessDeniedHandler apiAwareAccessDeniedHandler() {
        return (request, response, accessDeniedException) -> {
            if (isApiRequest(request)) {
                writeJsonError(response, HttpStatus.FORBIDDEN, "Access denied");
            } else {
                response.sendError(HttpStatus.FORBIDDEN.value(), "Access denied");
            }
        };
    }

    private static boolean isApiRequest(HttpServletRequest request) {
        String uri = request.getRequestURI();
        String contextPath = request.getContextPath();
        if (contextPath != null && !contextPath.isEmpty() && uri.startsWith(contextPath)) {
            uri = uri.substring(contextPath.length());
        }
        return uri.startsWith("/api/");
    }

    private void writeJsonError(HttpServletResponse response, HttpStatus status, String message) throws IOException {
        response.setStatus(status.value());
        response.setCharacterEncoding(StandardCharsets.UTF_8.name());
        response.setContentType(MediaType.APPLICATION_JSON_VALUE);

        ObjectMapper mapper = objectMapperProvider.getIfAvailable();
        if (mapper != null) {
            response.getWriter().write(mapper.writeValueAsString(Map.of(
                "success", false,
                "error", message
            )));
        } else {
            String escaped = message.replace("\\", "\\\\").replace("\"", "\\\"");
            response.getWriter().write("{\"success\":false,\"error\":\"" + escaped + "\"}");
        }
    }
}
