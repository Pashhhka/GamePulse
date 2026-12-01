package com.gamepulse.inventory.api;

import com.gamepulse.bootstrap.InventoryOperations;
import com.gamepulse.inventory.application.Inventory;
import com.gamepulse.inventory.application.Inventory.Paging;
import com.gamepulse.inventory.api.InventoryViews.HostView;
import com.gamepulse.inventory.api.InventoryViews.Page;
import com.gamepulse.inventory.api.InventoryViews.ServerSummary;
import com.gamepulse.inventory.api.InventoryViews.ServerView;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

import java.util.UUID;

import static com.gamepulse.inventory.api.InventoryRequests.uuid;

@RestController
@RequestMapping("/api/v1")
class InventoryController {
    private final Inventory inventory;
    private final InventoryOperations operations;

    InventoryController(Inventory inventory, InventoryOperations operations) {
        this.inventory = inventory;
        this.operations = operations;
    }

    @GetMapping("/hosts")
    Page<HostView> listHosts(@AuthenticationPrincipal Jwt jwt, @RequestParam(defaultValue = "0") int page,
                             @RequestParam(defaultValue = "20") int size) {
        Paging paging = new Paging(page, size);
        return Page.from(inventory.listHosts(owner(jwt), paging), paging, HostView::from);
    }

    @PostMapping(path = "/hosts", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    HostView createHost(@AuthenticationPrincipal Jwt jwt, @RequestBody JsonNode input) {
        InventoryRequests.fields(input, "name", "description");
        return HostView.from(operations.createHost(owner(jwt), InventoryRequests.text(input, "name", true),
                InventoryRequests.text(input, "description", false)));
    }

    @GetMapping("/hosts/{hostId}")
    HostView readHost(@AuthenticationPrincipal Jwt jwt, @PathVariable String hostId) {
        return HostView.from(inventory.host(owner(jwt), uuid(hostId)));
    }

    @PatchMapping(path = "/hosts/{hostId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    HostView patchHost(@AuthenticationPrincipal Jwt jwt, @PathVariable String hostId, @RequestBody JsonNode input) {
        return HostView.from(operations.patchHost(owner(jwt), uuid(hostId), InventoryRequests.patch(input)));
    }

    @DeleteMapping("/hosts/{hostId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteHost(@AuthenticationPrincipal Jwt jwt, @PathVariable String hostId) {
        operations.deleteHost(owner(jwt), uuid(hostId));
    }

    @GetMapping("/hosts/{hostId}/game-servers")
    Page<ServerSummary> listGameServers(@AuthenticationPrincipal Jwt jwt, @PathVariable String hostId,
                                       @RequestParam(defaultValue = "0") int page,
                                       @RequestParam(defaultValue = "20") int size) {
        Paging paging = new Paging(page, size);
        return Page.from(inventory.listServers(owner(jwt), uuid(hostId), paging), paging, ServerSummary::from);
    }

    @PostMapping(path = "/hosts/{hostId}/game-servers", consumes = MediaType.APPLICATION_JSON_VALUE)
    @ResponseStatus(HttpStatus.CREATED)
    ServerView createGameServer(@AuthenticationPrincipal Jwt jwt, @PathVariable String hostId, @RequestBody JsonNode input) {
        var command = InventoryRequests.gameServer(input);
        return ServerView.from(operations.createServer(owner(jwt), uuid(hostId), command.name(), command.description(),
                command.gameType(), command.runtime(), command.settings()));
    }

    @GetMapping("/game-servers/{serverId}")
    ServerView readGameServer(@AuthenticationPrincipal Jwt jwt, @PathVariable String serverId) {
        return ServerView.from(operations.server(owner(jwt), uuid(serverId)));
    }

    @PatchMapping(path = "/game-servers/{serverId}", consumes = MediaType.APPLICATION_JSON_VALUE)
    ServerView patchGameServer(@AuthenticationPrincipal Jwt jwt, @PathVariable String serverId,
                               @RequestBody JsonNode input) {
        return ServerView.from(operations.patchServer(owner(jwt), uuid(serverId), InventoryRequests.patch(input)));
    }

    @DeleteMapping("/game-servers/{serverId}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    void deleteGameServer(@AuthenticationPrincipal Jwt jwt, @PathVariable String serverId) {
        operations.deleteServer(owner(jwt), uuid(serverId));
    }

    private static UUID owner(Jwt jwt) {
        return UUID.fromString(jwt.getSubject());
    }
}
