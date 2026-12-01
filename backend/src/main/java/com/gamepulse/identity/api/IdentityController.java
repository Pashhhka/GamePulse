package com.gamepulse.identity.api;

import com.gamepulse.identity.application.IdentityService;
import com.gamepulse.identity.domain.User;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Instant;
import java.util.UUID;

import static com.gamepulse.identity.application.IdentityService.TOKEN_LIFETIME_SECONDS;

@RestController
@RequestMapping(path = "/api/v1/auth", produces = MediaType.APPLICATION_JSON_VALUE)
class IdentityController {
    private final IdentityService identity;

    IdentityController(IdentityService identity) {
        this.identity = identity;
    }

    @PostMapping(path = "/register", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<Profile> register(@Valid @RequestBody Registration request) {
        User user = identity.register(request.name(), request.email(), request.password());
        return ResponseEntity.status(HttpStatus.CREATED).body(Profile.from(user));
    }

    @PostMapping(path = "/login", consumes = MediaType.APPLICATION_JSON_VALUE)
    ResponseEntity<AccessToken> login(@Valid @RequestBody Login request) {
        String token = identity.login(request.email(), request.password());
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(new AccessToken(token, "Bearer", TOKEN_LIFETIME_SECONDS));
    }

    @GetMapping("/me")
    ResponseEntity<Profile> me(@AuthenticationPrincipal Jwt jwt) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(Profile.from(identity.profile(UUID.fromString(jwt.getSubject()))));
    }

    record Registration(String name, @Email String email, String password) {
        Registration {
            email = IdentityService.normalizeEmail(email);
        }

        @Override
        public String toString() {
            return "Registration";
        }
    }

    record Login(@Email String email, String password) {
        Login {
            email = IdentityService.normalizeEmail(email);
        }

        @Override
        public String toString() {
            return "Login";
        }
    }

    record Profile(UUID id, String name, String email, Instant createdAt) {
        static Profile from(User user) {
            return new Profile(user.id(), user.name(), user.email(), user.createdAt());
        }
    }

    record AccessToken(String accessToken, String tokenType, int expiresIn) {
        @Override
        public String toString() {
            return "AccessToken";
        }
    }
}
