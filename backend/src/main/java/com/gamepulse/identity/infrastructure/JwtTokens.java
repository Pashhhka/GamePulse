package com.gamepulse.identity.infrastructure;

import com.gamepulse.identity.application.IdentityService.Tokens;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;

import javax.crypto.SecretKey;
import java.time.Clock;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;

import static com.gamepulse.identity.application.IdentityService.TOKEN_LIFETIME_SECONDS;

public final class JwtTokens implements Tokens {
    public static final String ISSUER = "gamepulse";
    public static final String AUDIENCE = "gamepulse-api";

    private final JwtEncoder encoder;
    private final Clock clock;

    public JwtTokens(SecretKey key, Clock clock) {
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.clock = clock;
    }

    @Override
    public String issue(UUID userId) {
        Instant issued = clock.instant().truncatedTo(ChronoUnit.SECONDS);
        JwtClaimsSet claims = JwtClaimsSet.builder()
                .issuer(ISSUER)
                .audience(List.of(AUDIENCE))
                .subject(userId.toString())
                .issuedAt(issued)
                .expiresAt(issued.plusSeconds(TOKEN_LIFETIME_SECONDS))
                .build();
        return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims))
                .getTokenValue();
    }
}
