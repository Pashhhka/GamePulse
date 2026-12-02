package com.gamepulse.identity.infrastructure;

import com.gamepulse.identity.api.ApiProblem;
import com.gamepulse.identity.application.IdentityService;
import com.gamepulse.identity.application.IdentityService.Accounts;
import com.gamepulse.identity.application.IdentityService.Passwords;
import com.gamepulse.identity.application.IdentityService.Tokens;
import jakarta.servlet.DispatcherType;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import org.springframework.http.HttpMethod;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.config.annotation.web.configurers.AbstractHttpConfigurer;
import org.springframework.security.config.http.SessionCreationPolicy;
import org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2Error;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtIssuerValidator;
import org.springframework.security.oauth2.jwt.JwtTimestampValidator;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.server.resource.web.authentication.BearerTokenAuthenticationFilter;
import org.springframework.security.oauth2.server.resource.web.DefaultBearerTokenResolver;
import org.springframework.security.web.AuthenticationEntryPoint;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.servlet.util.matcher.PathPatternRequestMatcher;
import org.springframework.security.web.util.matcher.OrRequestMatcher;
import org.springframework.web.servlet.HandlerExceptionResolver;

import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

import static com.gamepulse.identity.application.IdentityService.TOKEN_LIFETIME_SECONDS;
import static com.gamepulse.identity.infrastructure.JwtTokens.AUDIENCE;
import static com.gamepulse.identity.infrastructure.JwtTokens.ISSUER;

@Configuration(proxyBeanMethods = false)
class IdentityConfiguration {
    @Bean
    Clock identityClock() {
        return Clock.systemUTC();
    }

    @Bean
    SecretKey jwtKey(@Value("${GAMEPULSE_JWT_SECRET:}") String secret) {
        byte[] bytes;
        try {
            bytes = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException invalid) {
            throw new IllegalStateException("GAMEPULSE_JWT_SECRET must be Base64 for at least 32 bytes");
        }
        if (bytes.length < 32) {
            throw new IllegalStateException("GAMEPULSE_JWT_SECRET must be Base64 for at least 32 bytes");
        }
        return new SecretKeySpec(bytes, "HmacSHA256");
    }

    @Bean
    Tokens userTokens(SecretKey key, Clock clock) {
        return new JwtTokens(key, clock);
    }

    @Bean
    IdentityService identityService(Accounts accounts, Passwords passwords, Tokens tokens, Clock clock) {
        return new IdentityService(accounts, passwords, tokens, clock);
    }

    @Bean
    JwtDecoder userJwtDecoder(SecretKey key, Clock clock) {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        JwtTimestampValidator timestamps = new JwtTimestampValidator(Duration.ZERO);
        timestamps.setClock(clock);
        decoder.setJwtValidator(new DelegatingOAuth2TokenValidator<>(
                new JwtIssuerValidator(ISSUER), timestamps, token -> validateClaims(token, clock)));
        return decoder;
    }

    private static OAuth2TokenValidatorResult validateClaims(Jwt token, Clock clock) {
        Instant issued = token.getIssuedAt();
        Instant expires = token.getExpiresAt();
        Instant now = clock.instant();
        if (issued == null || expires == null || issued.isAfter(now) || !expires.isAfter(now)
                || !expires.isAfter(issued) || Duration.between(issued, expires).compareTo(
                        Duration.ofSeconds(TOKEN_LIFETIME_SECONDS)) > 0
                || token.getAudience() == null || !token.getAudience().contains(AUDIENCE)) {
            return invalidClaims();
        }
        try {
            if (token.getSubject() == null
                    || !UUID.fromString(token.getSubject()).toString().equals(token.getSubject())) {
                return invalidClaims();
            }
        } catch (IllegalArgumentException invalid) {
            return invalidClaims();
        }
        return OAuth2TokenValidatorResult.success();
    }

    private static OAuth2TokenValidatorResult invalidClaims() {
        return OAuth2TokenValidatorResult.failure(new OAuth2Error("invalid_token", "Invalid token claims.", null));
    }

    @Bean
    SecurityFilterChain identitySecurity(HttpSecurity http, JwtDecoder decoder, Environment environment,
                                         @Qualifier("handlerExceptionResolver") HandlerExceptionResolver problems)
            throws Exception {
        var paths = PathPatternRequestMatcher.withDefaults();
        var register = paths.matcher(HttpMethod.POST, "/api/v1/auth/register");
        var login = paths.matcher(HttpMethod.POST, "/api/v1/auth/login");
        var me = paths.matcher(HttpMethod.GET, "/api/v1/auth/me");
        var inventory = new OrRequestMatcher(paths.matcher("/api/v1/hosts"),
                paths.matcher("/api/v1/hosts/{hostId}"), paths.matcher("/api/v1/hosts/{hostId}/game-servers"),
                paths.matcher("/api/v1/game-servers/{serverId}"));
        var agentUser = new OrRequestMatcher(paths.matcher("/api/v1/game-servers/{serverId}/agent"),
                paths.matcher("/api/v1/game-servers/{serverId}/agent/enrollment-token"),
                paths.matcher("/api/v1/game-servers/{serverId}/agent/revoke"),
                paths.matcher("/api/v1/game-servers/{serverId}/config"));
        var monitoring = new OrRequestMatcher(
                paths.matcher(HttpMethod.GET, "/api/v1/hosts/{hostId}/metrics/current"),
                paths.matcher(HttpMethod.GET, "/api/v1/hosts/{hostId}/metrics/history"),
                paths.matcher(HttpMethod.GET, "/api/v1/game-servers/{serverId}/metrics/current"),
                paths.matcher(HttpMethod.GET, "/api/v1/game-servers/{serverId}/metrics/history"));
        var protectedRoutes = new OrRequestMatcher(me, inventory, agentUser, monitoring);
        var agentProtocol = new OrRequestMatcher(paths.matcher(HttpMethod.POST, "/api/v1/agent/enroll"),
                paths.matcher(HttpMethod.POST, "/api/v1/agent/control"),
                paths.matcher(HttpMethod.POST, "/api/v1/agent/metrics"),
                paths.matcher(HttpMethod.GET, "/api/v1/agent/config"));
        AuthenticationEntryPoint unauthorized = (request, response, failure) ->
                problems.resolveException(request, response, null, ApiProblem.UNAUTHORIZED.failure());
        DefaultBearerTokenResolver bearer = new DefaultBearerTokenResolver();

        return http
                .csrf(AbstractHttpConfigurer::disable)
                .sessionManagement(session -> session.sessionCreationPolicy(SessionCreationPolicy.STATELESS))
                .requestCache(AbstractHttpConfigurer::disable)
                .authorizeHttpRequests(rules -> {
                    rules.dispatcherTypeMatchers(DispatcherType.ERROR).permitAll()
                            .requestMatchers(register, login, agentProtocol, paths.matcher(HttpMethod.GET, "/actuator/health"))
                            .permitAll();
                    if (environment.acceptsProfiles(Profiles.of("local"))) {
                        rules.requestMatchers("/swagger-ui.html", "/swagger-ui/**", "/openapi.yaml",
                                "/v3/api-docs", "/v3/api-docs/swagger-config").permitAll();
                    }
                    rules.requestMatchers(protectedRoutes).authenticated().anyRequest().denyAll();
                })
                .exceptionHandling(errors -> errors.authenticationEntryPoint(unauthorized)
                        .accessDeniedHandler((request, response, failure) ->
                                problems.resolveException(request, response, null, ApiProblem.FORBIDDEN.failure())))
                .oauth2ResourceServer(resource -> resource
                        .authenticationEntryPoint(unauthorized)
                        .bearerTokenResolver(request -> protectedRoutes.matches(request) ? bearer.resolve(request) : null)
                        .jwt(jwt -> jwt.decoder(decoder)))
                .addFilterBefore(new AuthRequestFilter(register, login, me, problems), BearerTokenAuthenticationFilter.class)
                .build();
    }
}
