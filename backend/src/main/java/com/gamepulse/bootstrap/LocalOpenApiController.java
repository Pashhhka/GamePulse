package com.gamepulse.bootstrap;

import org.springframework.context.annotation.Profile;
import org.springframework.core.io.ClassPathResource;
import org.springframework.core.io.Resource;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@Profile("local")
@RestController
class LocalOpenApiController {
    @GetMapping(value = "/openapi.yaml", produces = "application/yaml")
    Resource specification() {
        return new ClassPathResource("contracts/openapi.yaml");
    }
}
