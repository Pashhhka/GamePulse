package com.gamepulse.bootstrap;

import com.gamepulse.agent.application.AgentProvisioning;
import com.gamepulse.agent.application.AgentLifecycle;
import com.gamepulse.inventory.application.Inventory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.time.Clock;

@Configuration(proxyBeanMethods = false)
class InventoryConfiguration {
    @Bean
    AgentLifecycle agentLifecycle(AgentLifecycle.Store store) {
        return new AgentLifecycle(store);
    }

    @Bean
    Inventory inventory(Inventory.Store store, Clock clock) {
        return new Inventory(store, clock);
    }

    @Bean
    AgentProvisioning agentProvisioning(AgentProvisioning.Store store) {
        return new AgentProvisioning(store);
    }
}
