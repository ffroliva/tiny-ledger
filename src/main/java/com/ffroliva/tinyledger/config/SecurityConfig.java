package com.ffroliva.tinyledger.config;

import com.ffroliva.tinyledger.platform.CallerPrincipal;
import com.ffroliva.tinyledger.platform.IpBackstopFilter;
import com.ffroliva.tinyledger.platform.KeycloakRealmRolesConverter;
import com.ffroliva.tinyledger.platform.RateLimitFilter;
import com.ffroliva.tinyledger.platform.RateLimitProperties;
import com.ffroliva.tinyledger.platform.RateLimiterStore;
import com.ffroliva.tinyledger.platform.SecurityProblemHandler;
import org.springframework.boot.security.autoconfigure.actuate.web.servlet.EndpointRequest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Profile;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.Customizer;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer;
import org.springframework.security.config.annotation.web.configurers.HeadersConfigurer.HstsConfig;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.access.intercept.AuthorizationFilter;
import tools.jackson.databind.ObjectMapper;

/**
 * Spec §1: one codebase, two run modes — so security is one mechanism with two configurations rather
 * than a dependency that is excluded in one of them. Excluding the autoconfiguration would also work
 * and is two properties, but it leaves no {@code HttpSecurity} at all, so {@code standalone} could
 * never declare a chain — and the {@code x-fapi-interaction-id} filter and every future chain-level
 * concern would have nothing to attach to.
 *
 * <p>CSRF is off in both profiles and sessions are stateless. That is not a shortcut: CSRF defends
 * against the browser attaching <em>ambient</em> credentials (a cookie, Basic auth) to a cross-site
 * request. A token in an {@code Authorization} header is not ambient — script must attach it
 * deliberately — so there is nothing for the token to protect. This system has no cookie, no session,
 * and no browser surface at all (no springdoc, no swagger-ui, no static resources). The stateless
 * declaration is the guard: if anyone later introduces cookie authentication or a UI, it is this line
 * that has to change, which forces the CSRF question back into the open instead of leaving a hole.
 *
 * <p>Both chains disable logout, and that is a fix rather than tidying. {@code HttpSecurityConfiguration}
 * applies {@code logout(withDefaults())} to every {@code HttpSecurity} unconditionally, and because CSRF is
 * disabled above, {@code LogoutConfigurer#createLogoutRequestMatcher} sees a null {@code CsrfConfigurer} and
 * ORs {@code GET}/{@code PUT}/{@code DELETE} in beside {@code POST}. {@code LogoutFilter} runs ahead of
 * {@code AuthorizationFilter}, so {@code full} answered an <em>unauthenticated</em> {@code GET /logout} with
 * {@code 302 → /login?logout} — a page this API does not serve — instead of the catalogued 401. The route is
 * in neither {@code openapi.yaml} nor {@code ErrorCode}: a session-based route on a stateless bearer API,
 * contributed by the framework and authorised by nothing. Measured over HTTP, not inferred:
 * {@code SecurityConfigTest#logoutIsNotARouteThisApiServes} failed {@code expected:<404> but was:<302>}
 * before these two lines.
 */
@Configuration
public class SecurityConfig {

    /**
     * Spec §6.6 / ADR 0005: a chain scoped to the Actuator endpoints, ordered ahead of the two API
     * chains so it claims those requests first. The two probe group paths are the only unauthenticated
     * routes; everything else is denied outright rather than left to {@code authenticated()}, so
     * exposing a new endpoint by configuration cannot quietly open it to any valid token.
     *
     * <p>This is the second of two layers, the first being
     * {@code management.endpoints.web.exposure.include=health}. <strong>They do not overlap on the
     * health root, and that was measured rather than assumed.</strong> Exposing {@code health} is
     * exactly what maps {@code /actuator/health}, and the probe groups are sub-paths of it: with layer 1
     * alone the root answered {@code 503} on the management port, rendering the aggregate status §6.6
     * refuses to give an unauthenticated caller. {@code denyAll} here is the <em>only</em> thing closing
     * it.
     *
     * <p><strong>The two permits are literal paths and must stay literal.</strong>
     * {@code EndpointRequest.to(HealthEndpoint.class)} is the idiomatic-looking choice and it is wrong:
     * it matches the health endpoint <em>and</em> its groups, so it would permit the root along with the
     * probes — the exact grant the paragraph above exists to prevent (spec §6.6, v3.37 finding 6).
     * {@code toAnyEndpoint()} is correct as the {@code securityMatcher} because there it defines the
     * chain's scope rather than a grant.
     *
     * <p>Profile-independent: the port and its posture are the same in both run modes. A probe that
     * needs a bearer token cannot report the outage that took the token issuer away, which is why
     * {@code permitAll} here is the secure choice rather than the lax one — the port is not published,
     * and in {@code standalone} it is bound to loopback outright.
     *
     * <p>Neither rate-limit filter is added, deliberately. They are constructed inside the two API
     * chains below rather than registered as beans, so probe traffic is unmetered by construction. A
     * {@code shouldNotFilter} override on the filters themselves would have been the wrong fix: it would
     * also exempt {@code /actuator/} on the API port, where §6.1's IP backstop must still apply.
     *
     * <h4>Why CSRF is disabled here, and why that is not a finding</h4>
     *
     * <p>{@code java:S4502} is <em>"make sure disabling CSRF is safe here"</em> — a review prompt, not a
     * defect claim. It is reviewed and it is safe, so the answer is recorded in the code rather than as
     * a resolution on a dashboard nobody clones. Three reasons, narrowest first:
     *
     * <ol>
     *   <li><strong>Nothing on this chain can be forged.</strong> The only permitted paths are the two
     *       {@code GET} probes; everything else is {@code denyAll}. There is no state-changing request
     *       to protect.
     *   <li><strong>There are no ambient credentials.</strong> CSRF defends against the browser
     *       attaching a cookie or Basic auth by itself. This chain is {@code STATELESS} and this system
     *       has no cookie, no session and no browser surface — see the CSRF paragraph in this class's
     *       javadoc, which is the full argument and applies to all three chains.
     *   <li>The management port is unpublished, and in {@code standalone} it is loopback-bound.
     * </ol>
     *
     * <p><strong>Enabling CSRF here would be the worse choice, not the safer one.</strong> Under
     * {@code STATELESS} the default token repository creates an {@code HttpSession} when it stores a
     * token — so turning it on would introduce session state on a liveness probe, to defend a pair of
     * read-only GETs.
     *
     * <p><strong>What invalidates this suppression.</strong> A suppression outlives its reasoning, so
     * the condition is written next to it: this holds only while the chain permits nothing but safe
     * methods and stays {@code STATELESS}. If a state-changing endpoint is added here, or cookie
     * authentication appears anywhere, <em>delete this annotation</em> and answer the rule again. The
     * {@code sessionManagement} line below is the tripwire the class javadoc already names.
     */
    /**
     * <strong>HSTS off, and this exists because five documents said it already was.</strong>
     *
     * <p>{@code docker/traefik/dynamic.yml}, {@code .zap/rules.tsv}, {@code docs/urls-and-tls.md},
     * {@code docs/pitfalls.md} and {@code docs/security-material.md} all recorded HSTS as deliberately not
     * sent, with a specific and correct reason: the {@code app} router is a catch-all, so a browser dialling
     * {@code https://localhost} — which the README invites — receives a pin on the <em>bare host</em>. HSTS is
     * host-scoped and PORT-INDEPENDENT, so a one-year pin on {@code localhost} force-upgrades
     * {@code http://localhost:3000} and every other local development server on that machine, failing with
     * {@code ERR_SSL_PROTOCOL_ERROR} and clearable only through {@code chrome://net-internals/#hsts}.
     *
     * <p><strong>Nothing implemented it.</strong> The reasoning was written against Traefik, where the header
     * was never configured — but this application sends it itself. {@code SecurityConfig} carried no
     * {@code headers} configuration at all, so Spring Security's default {@code HstsHeaderWriter} applied, and
     * {@code application.properties} sets {@code server.forward-headers-strategy=native} with Traefik as an
     * internal proxy: {@code RemoteIpValve} marks proxied requests secure, {@code isSecure()} returns true, and
     * the writer emits {@code max-age=31536000 ; includeSubDomains}. The documented hazard was shipping.
     *
     * <p><strong>Measured, from the repository's own scans</strong> (run {@code 31278543144}): ZAP rule 10035
     * appears as {@code PASS} in both the baseline and the API scan. It is dispositioned {@code IGNORE} in
     * {@code .zap/rules.tsv} on the premise that the header is <em>absent</em> — so had it been absent the rule
     * would have fired and landed in the IGNORE bucket. The baseline reported {@code IGNORE: 1} (that is
     * 10049) and the API scan, whose rules file carries no dispositions at all, reported {@code WARN-NEW: 0}.
     * The rule never fired in either. The header was present, and the disposition was armed to silence the one
     * alarm that would have said so.
     *
     * <p>Applied to <em>all three</em> chains rather than only the browser-reachable ones: the claim those five
     * documents make is unconditional, and a chain that quietly kept the default would make it false again the
     * first time something reached it. {@code SecurityConfigTest#hstsIsNotSentOnASecureRequest} is the gate,
     * and it asserts a secure request specifically — MockMvc requests are insecure by default, where the writer
     * never runs and the assertion would pass with this configuration deleted.
     *
     * <p>A real deployment on a real domain <em>must</em> send HSTS. That belongs on its terminator, with the
     * hostname it actually serves — not here, and not on a throwaway certificate for a name nobody resolves.
     */
    private static Customizer<HeadersConfigurer<HttpSecurity>> hstsOff() {
        return headers -> headers.httpStrictTransportSecurity(HstsConfig::disable);
    }

    @SuppressWarnings("java:S4502")
    @Bean
    @Order(0)
    SecurityFilterChain managementChain(HttpSecurity http) {
        return http.securityMatcher(EndpointRequest.toAnyEndpoint())
                .headers(hstsOff())
                .csrf(AbstractHttpConfigurer::disable)
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(
                        auth -> auth.requestMatchers("/actuator/health/liveness", "/actuator/health/readiness")
                                .permitAll()
                                .anyRequest()
                                .denyAll())
                .build();
    }

    /** The brief as written: in-memory, unauthenticated, dependency-free. */
    /**
     * {@code java:S4502} is a review prompt, not a defect claim, and the answer is the CSRF paragraph in
     * this class's javadoc: CSRF defends against the browser attaching <em>ambient</em> credentials, and
     * this system has no cookie, no session and no browser surface at all. A bearer token in an
     * {@code Authorization} header is not ambient. {@code managementChain} has carried this same
     * suppression since it was written; these two had the identical argument and not the annotation, which
     * is why adding one unrelated line to each surfaced them as <em>new</em> findings.
     *
     * <p><strong>What invalidates it:</strong> the {@code sessionManagement} line below. If cookie
     * authentication or a UI ever appears here, delete this annotation and answer the rule again.
     */
    @SuppressWarnings("java:S4502")
    @Bean
    @Profile("standalone")
    SecurityFilterChain standaloneChain(
            HttpSecurity http,
            RateLimiterStore rateLimiterStore,
            RateLimitProperties rateLimitProperties,
            CallerPrincipal callerPrincipal,
            ObjectMapper mapper) {
        return http.headers(hstsOff())
                .csrf(csrf -> csrf.disable())
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth.anyRequest().permitAll())
                .addFilterBefore(
                        ipBackstopFilter(rateLimiterStore, rateLimitProperties, mapper),
                        BearerTokenAuthenticationFilter.class)
                .addFilterBefore(
                        rateLimitFilter(rateLimiterStore, rateLimitProperties, callerPrincipal, mapper),
                        AuthorizationFilter.class)
                .build();
    }

    /**
     * The production stack: every API call carries a JWT; ownership is checked at the port boundary (§6.4).
     *
     * <p>The decoder is built from {@code spring.security.oauth2.resourceserver.jwt.issuer-uri}, which
     * {@link com.ffroliva.tinyledger.platform.FailClosedGuard} already treats as a full-mode marker — if
     * that property is ever present while {@code standalone} is active, the guard refuses to start rather
     * than run an unauthenticated ledger (spec §1). Setting it here is what makes that guard meaningful.
     *
     * <p>{@code authenticationEntryPoint} is set <em>both</em> inside {@code oauth2ResourceServer} and on
     * {@code exceptionHandling}. On Spring Security 7.0 / Boot 4.1 the inner one is redundant — measured:
     * dropping it leaves all three {@code SecurityConfigIT} cases green, so the outer setting already wins
     * for bearer-token failures. It is kept as the framework-documented placement in case a future version
     * reinstates {@code BearerTokenAuthenticationEntryPoint}, and it costs nothing. What actually enforces
     * the outcome is {@code SecurityConfigIT#theRefusalCarriesTheCataloguedProblem}: with neither entry
     * point wired, that test fails with "Content type not set" while the status-only assertion still passes.
     *
     * <p>Task 3: the audience check is deliberately absent from this method. It lives entirely in
     * {@code spring.security.oauth2.resourceserver.jwt.audiences} in {@code application-full.properties} —
     * Boot's own auto-configured decoder adds the {@code aud} validator to the same decoder when that
     * property is set (measured against the shipped 4.1.0 jar), so a {@code JwtDecoder} bean here would
     * only duplicate what the framework already builds, and would fork the single Spring context
     * {@code AbstractIntegrationTest} relies on (ADR 0003) for no gain.
     */
    /**
     * {@code java:S4502} is a review prompt, not a defect claim, and the answer is the CSRF paragraph in
     * this class's javadoc: CSRF defends against the browser attaching <em>ambient</em> credentials, and
     * this system has no cookie, no session and no browser surface at all. A bearer token in an
     * {@code Authorization} header is not ambient. {@code managementChain} has carried this same
     * suppression since it was written; these two had the identical argument and not the annotation, which
     * is why adding one unrelated line to each surfaced them as <em>new</em> findings.
     *
     * <p><strong>What invalidates it:</strong> the {@code sessionManagement} line below. If cookie
     * authentication or a UI ever appears here, delete this annotation and answer the rule again.
     */
    @SuppressWarnings("java:S4502")
    @Bean
    @Profile("full")
    SecurityFilterChain fullChain(
            HttpSecurity http,
            SecurityProblemHandler problems,
            RateLimiterStore rateLimiterStore,
            RateLimitProperties rateLimitProperties,
            CallerPrincipal callerPrincipal,
            ObjectMapper mapper) {
        return http.headers(hstsOff())
                .csrf(csrf -> csrf.disable())
                .logout(AbstractHttpConfigurer::disable)
                .sessionManagement(s -> s.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .authorizeHttpRequests(auth -> auth
                        // §6.4 row 4 / §7: role alone, no account subject. This REPLACES Task 6b's
                        // denyAll() — the routes stay closed to everyone without ledger:auditor.
                        // standalone answers these 501 from its own chain — SecurityConfigTest goes red
                        // if these two matchers are moved there (measured: 403 instead of 501).
                        .requestMatchers("/api/v1/audit/**", "/api/v1/accounts/*/events")
                        .hasAuthority("ledger:auditor")
                        .requestMatchers(HttpMethod.POST, "/api/v1/accounts")
                        .hasAuthority("ledger:writer")
                        // Method-less, not PUT-scoped: a deposit/withdrawal path is a write path regardless
                        // of verb. Scoping it to PUT left every other verb on these paths (no handler today,
                        // so 405 — but the framework, not this rule, would decide that) falling through to
                        // the method-less reader matcher below, making ledger:reader — the weakest role —
                        // the default authority on a money path. POST /api/v1/accounts stays method-scoped
                        // deliberately: broadening it the same way would also catch GET /api/v1/accounts and
                        // require ledger:writer there, blocking readers from listing their own accounts.
                        .requestMatchers(
                                "/api/v1/accounts/*/deposits/*",
                                "/api/v1/accounts/*/withdrawals/*",
                                "/api/v1/accounts/*/asset-transfers/*",
                                "/api/v1/accounts/*/asset-swaps/*")
                        .hasAuthority("ledger:writer")
                        // Method-less, not GET-scoped: hasAuthority matches on request.getMethod(), and
                        // Spring MVC serves HEAD from the same @GetMapping handler by default — a
                        // GET-only matcher here left HEAD falling through to anyRequest().authenticated(),
                        // skipping the role check while still returning real status/Content-Length.
                        // Measured: RoleAuthorizationIT#headIsSubjectToTheSameRoleRuleAsGet failed
                        // 200 instead of 403 before this line.
                        .requestMatchers("/api/v1/accounts/**")
                        .hasAuthority("ledger:reader")
                        .anyRequest()
                        .authenticated())
                .oauth2ResourceServer(
                        oauth2 -> oauth2.jwt(jwt -> jwt.jwtAuthenticationConverter(new KeycloakRealmRolesConverter()))
                                .authenticationEntryPoint(problems))
                .exceptionHandling(e -> e.authenticationEntryPoint(problems).accessDeniedHandler(problems))
                .addFilterBefore(
                        ipBackstopFilter(rateLimiterStore, rateLimitProperties, mapper),
                        BearerTokenAuthenticationFilter.class)
                .addFilterBefore(
                        rateLimitFilter(rateLimiterStore, rateLimitProperties, callerPrincipal, mapper),
                        AuthorizationFilter.class)
                .build();
    }

    /**
     * Spec §6.1. {@code addFilterBefore(_, AuthorizationFilter.class)} in both chains above is the
     * position that matters: after {@code BearerTokenAuthenticationFilter} has populated the
     * {@code SecurityContext} for a presented, valid token, so a real caller is limited by identity,
     * and before {@code AuthorizationFilter} decides 401/403. See {@link RateLimitFilter}'s own
     * javadoc for why it is built here rather than exposed as a {@code @Component} — the latter would
     * also be picked up by Boot's filter auto-registration and run the check twice per request.
     */
    private static RateLimitFilter rateLimitFilter(
            RateLimiterStore store,
            RateLimitProperties properties,
            CallerPrincipal callerPrincipal,
            ObjectMapper mapper) {
        return new RateLimitFilter(store, properties, callerPrincipal, mapper);
    }

    /**
     * Review finding C1: {@code addFilterBefore(_, BearerTokenAuthenticationFilter.class)} — ahead of
     * authentication, unlike {@link #rateLimitFilter}, precisely because §6.1's per-IP backstop must
     * see the requests the security chain answers on its own (an invalid bearer token) rather than
     * only the ones that survive authentication. See {@link IpBackstopFilter}'s javadoc.
     */
    private static IpBackstopFilter ipBackstopFilter(
            RateLimiterStore store, RateLimitProperties properties, ObjectMapper mapper) {
        return new IpBackstopFilter(store, properties, mapper);
    }
}
