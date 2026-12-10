package com.payops.identity.adapter.input.scim;

import com.payops.identity.adapter.input.security.ScimPrincipal;
import com.payops.identity.application.port.input.ScimProvisioningUseCase;
import com.payops.identity.application.port.input.ScimProvisioningUseCase.ProvisionedUser;
import com.payops.identity.application.port.input.ScimProvisioningUseCase.RoleGroup;
import com.payops.identity.application.port.input.ScimProvisioningUseCase.UserPage;
import com.payops.identity.domain.Role;
import com.payops.shared.adapter.web.ClientInfo;
import com.payops.shared.application.RequestContext;
import io.swagger.v3.oas.annotations.tags.Tag;
import jakarta.servlet.http.HttpServletRequest;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.annotation.AuthenticationPrincipal;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.support.ServletUriComponentsBuilder;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * SCIM 2.0 service provider (RFC 7643/7644 subset) for Microsoft Entra ID, Okta and other
 * identity providers. Authenticated by the organisation's SCIM bearer token. Groups are the
 * fixed PayOps360 roles; their ids are the role names.
 */
@Tag(name = "SCIM")
@RestController
@RequestMapping("/scim/v2")
@RequiredArgsConstructor
class ScimController {

    private static final MediaType SCIM_JSON = MediaType.parseMediaType(ScimProtocol.MEDIA_TYPE);
    private static final int MAX_COUNT = 100;

    private final ScimProvisioningUseCase provisioning;

    // ------------------------------------------------------------- discovery

    @GetMapping("/ServiceProviderConfig")
    ResponseEntity<Object> serviceProviderConfig() {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:ServiceProviderConfig"));
        body.put("patch", Map.of("supported", true));
        body.put("bulk", Map.of("supported", false, "maxOperations", 0, "maxPayloadSize", 0));
        body.put("filter", Map.of("supported", true, "maxResults", MAX_COUNT));
        body.put("changePassword", Map.of("supported", false));
        body.put("sort", Map.of("supported", false));
        body.put("etag", Map.of("supported", false));
        body.put("authenticationSchemes", List.of(Map.of("type", "oauthbearertoken", "name", "OAuth Bearer Token",
                "description", "The SCIM token issued in PayOps360 organisation settings", "primary", true)));
        body.put("meta", Map.of("resourceType", "ServiceProviderConfig", "location", url("/ServiceProviderConfig")));
        return ok(body);
    }

    @GetMapping("/ResourceTypes")
    ResponseEntity<Object> resourceTypes() {
        return ok(listResponse(List.of(resourceType("User", "/Users", ScimProtocol.USER_SCHEMA),
                resourceType("Group", "/Groups", ScimProtocol.GROUP_SCHEMA)), 2, 1));
    }

    @GetMapping("/ResourceTypes/{name}")
    ResponseEntity<Object> resourceType(@PathVariable String name) {
        return switch (name) {
            case "User" -> ok(resourceType("User", "/Users", ScimProtocol.USER_SCHEMA));
            case "Group" -> ok(resourceType("Group", "/Groups", ScimProtocol.GROUP_SCHEMA));
            default -> throw new ScimException(404, null, "Resource type not found");
        };
    }

    @GetMapping("/Schemas")
    ResponseEntity<Object> schemas() {
        return ok(listResponse(List.of(userSchema(), groupSchema()), 2, 1));
    }

    @GetMapping("/Schemas/{id}")
    ResponseEntity<Object> schema(@PathVariable String id) {
        if (ScimProtocol.USER_SCHEMA.equals(id)) {
            return ok(userSchema());
        }
        if (ScimProtocol.GROUP_SCHEMA.equals(id)) {
            return ok(groupSchema());
        }
        throw new ScimException(404, null, "Schema not found");
    }

    // ------------------------------------------------------------------ users

    @GetMapping("/Users")
    ResponseEntity<Object> listUsers(@AuthenticationPrincipal ScimPrincipal client,
                                     @RequestParam(required = false) String filter,
                                     @RequestParam(defaultValue = "1") int startIndex,
                                     @RequestParam(defaultValue = "100") int count) {
        UserPage page = provisioning.listUsers(client.organizationId(), ScimProtocol.userFilter(filter),
                Math.max(1, startIndex), Math.max(0, Math.min(count, MAX_COUNT)));
        return ok(listResponse(page.users().stream().map(this::user).map(Object.class::cast).toList(),
                page.totalResults(), page.startIndex()));
    }

    @GetMapping("/Users/{id}")
    ResponseEntity<Object> getUser(@AuthenticationPrincipal ScimPrincipal client, @PathVariable String id) {
        return ok(user(provisioning.getUser(client.organizationId(), userId(id))));
    }

    @PostMapping("/Users")
    ResponseEntity<Object> createUser(@AuthenticationPrincipal ScimPrincipal client,
                                      @RequestBody Map<String, Object> body, HttpServletRequest http) {
        ProvisionedUser created = provisioning.createUser(client.organizationId(),
                ScimProtocol.userAttributes(body), context(http));
        Map<String, Object> resource = user(created);
        return ResponseEntity.status(HttpStatus.CREATED).contentType(SCIM_JSON)
                .header("Location", url("/Users/" + created.id())).body(resource);
    }

    @PutMapping("/Users/{id}")
    ResponseEntity<Object> replaceUser(@AuthenticationPrincipal ScimPrincipal client, @PathVariable String id,
                                       @RequestBody Map<String, Object> body, HttpServletRequest http) {
        return ok(user(provisioning.replaceUser(client.organizationId(), userId(id),
                ScimProtocol.userAttributes(body), context(http))));
    }

    @PatchMapping("/Users/{id}")
    ResponseEntity<Object> patchUser(@AuthenticationPrincipal ScimPrincipal client, @PathVariable String id,
                                     @RequestBody Map<String, Object> body, HttpServletRequest http) {
        return ok(user(provisioning.patchUser(client.organizationId(), userId(id), ScimProtocol.userPatch(body),
                context(http))));
    }

    @DeleteMapping("/Users/{id}")
    ResponseEntity<Void> deleteUser(@AuthenticationPrincipal ScimPrincipal client, @PathVariable String id,
                                    HttpServletRequest http) {
        provisioning.deleteUser(client.organizationId(), userId(id), context(http));
        return ResponseEntity.noContent().build();
    }

    // ----------------------------------------------------------------- groups

    @GetMapping("/Groups")
    ResponseEntity<Object> listGroups(@AuthenticationPrincipal ScimPrincipal client,
                                      @RequestParam(required = false) String filter,
                                      @RequestParam(required = false) String excludedAttributes,
                                      @RequestParam(defaultValue = "1") int startIndex,
                                      @RequestParam(defaultValue = "100") int count) {
        boolean withMembers = excludedAttributes == null
                || !excludedAttributes.toLowerCase(Locale.ROOT).contains("members");
        List<RoleGroup> groups = provisioning.listGroups(client.organizationId());
        var eq = ScimProtocol.parseEqFilter(filter);
        if (eq.isPresent()) {
            String attribute = eq.get().attribute().toLowerCase(Locale.ROOT);
            if (!attribute.equals("displayname") && !attribute.equals("id")) {
                throw ScimException.badRequest("invalidFilter", "Groups can be filtered by displayName or id only");
            }
            groups = groups.stream().filter(g -> g.role().name().equalsIgnoreCase(eq.get().value())).toList();
        }
        int from = Math.min(Math.max(1, startIndex) - 1, groups.size());
        int to = Math.min(from + Math.max(0, Math.min(count, MAX_COUNT)), groups.size());
        return ok(listResponse(groups.subList(from, to).stream().map(g -> (Object) group(g, withMembers)).toList(),
                groups.size(), from + 1));
    }

    @GetMapping("/Groups/{id}")
    ResponseEntity<Object> getGroup(@AuthenticationPrincipal ScimPrincipal client, @PathVariable String id,
                                    @RequestParam(required = false) String excludedAttributes) {
        boolean withMembers = excludedAttributes == null
                || !excludedAttributes.toLowerCase(Locale.ROOT).contains("members");
        return ok(group(provisioning.getGroup(client.organizationId(), role(id)), withMembers));
    }

    @PatchMapping("/Groups/{id}")
    ResponseEntity<Object> patchGroup(@AuthenticationPrincipal ScimPrincipal client, @PathVariable String id,
                                      @RequestBody Map<String, Object> body, HttpServletRequest http) {
        Role role = role(id);
        ScimProtocol.GroupPatch patch = ScimProtocol.groupPatch(body);
        Set<UUID> add = patch.add().stream().map(ScimController::userId).collect(Collectors.toCollection(HashSet::new));
        Set<UUID> remove = patch.remove().stream().map(ScimController::userId)
                .collect(Collectors.toCollection(HashSet::new));
        if (patch.replace() != null) {
            Set<UUID> wanted = patch.replace().stream().map(ScimController::userId).collect(Collectors.toSet());
            provisioning.getGroup(client.organizationId(), role).members().stream()
                    .map(ScimProvisioningUseCase.Member::id)
                    .filter(m -> !wanted.contains(m))
                    .forEach(remove::add);
            add.addAll(wanted);
        }
        remove.removeAll(add);
        return ok(group(provisioning.changeGroupMembers(client.organizationId(), role, add, remove, context(http)),
                true));
    }

    @PostMapping("/Groups")
    ResponseEntity<Object> createGroup() {
        throw new ScimException(403, "mutability", "Groups are the fixed PayOps360 roles and cannot be created");
    }

    @PutMapping("/Groups/{id}")
    ResponseEntity<Object> replaceGroup(@AuthenticationPrincipal ScimPrincipal client, @PathVariable String id,
                                        @RequestBody Map<String, Object> body, HttpServletRequest http) {
        Object members = ScimProtocol.lowerKeys(body).get("members");
        Map<String, Object> asPatch = Map.of("Operations", List.of(new LinkedHashMap<>(Map.of(
                "op", "replace", "path", "members", "value", members == null ? List.of() : members))));
        return patchGroup(client, id, asPatch, http);
    }

    @DeleteMapping("/Groups/{id}")
    ResponseEntity<Void> deleteGroup() {
        throw new ScimException(403, "mutability", "Groups are the fixed PayOps360 roles and cannot be deleted");
    }

    // ---------------------------------------------------------------- render

    private Map<String, Object> user(ProvisionedUser u) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("schemas", List.of(ScimProtocol.USER_SCHEMA));
        r.put("id", u.id().toString());
        if (u.externalId() != null) {
            r.put("externalId", u.externalId());
        }
        r.put("userName", u.email());
        String[] parts = u.fullName().trim().split("\\s+", 2);
        Map<String, Object> name = new LinkedHashMap<>();
        name.put("formatted", u.fullName());
        name.put("givenName", parts[0]);
        if (parts.length > 1) {
            name.put("familyName", parts[1]);
        }
        r.put("name", name);
        r.put("displayName", u.fullName());
        r.put("active", u.active());
        r.put("emails", List.of(Map.of("value", u.email(), "type", "work", "primary", true)));
        r.put("groups", List.of(Map.of("value", u.role().name(), "display", u.role().name(),
                "$ref", url("/Groups/" + u.role().name()))));
        r.put("meta", meta("User", u.createdAt(), url("/Users/" + u.id())));
        return r;
    }

    private Map<String, Object> group(RoleGroup g, boolean withMembers) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("schemas", List.of(ScimProtocol.GROUP_SCHEMA));
        r.put("id", g.role().name());
        r.put("displayName", g.role().name());
        if (withMembers) {
            List<Object> members = new ArrayList<>();
            for (ScimProvisioningUseCase.Member m : g.members()) {
                members.add(Map.of("value", m.id().toString(), "display", m.email(),
                        "$ref", url("/Users/" + m.id())));
            }
            r.put("members", members);
        }
        r.put("meta", Map.of("resourceType", "Group", "location", url("/Groups/" + g.role().name())));
        return r;
    }

    private static Map<String, Object> meta(String type, Instant created, String location) {
        Map<String, Object> meta = new LinkedHashMap<>();
        meta.put("resourceType", type);
        if (created != null) {
            meta.put("created", created.toString());
            meta.put("lastModified", created.toString());
        }
        meta.put("location", location);
        return meta;
    }

    private static Map<String, Object> listResponse(List<Object> resources, long total, int startIndex) {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("schemas", List.of(ScimProtocol.LIST_SCHEMA));
        body.put("totalResults", total);
        body.put("startIndex", startIndex);
        body.put("itemsPerPage", resources.size());
        body.put("Resources", resources);
        return body;
    }

    private Map<String, Object> resourceType(String name, String endpoint, String schema) {
        return Map.of("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:ResourceType"),
                "id", name, "name", name, "endpoint", endpoint, "schema", schema,
                "meta", Map.of("resourceType", "ResourceType", "location", url("/ResourceTypes/" + name)));
    }

    private Map<String, Object> userSchema() {
        return schema(ScimProtocol.USER_SCHEMA, "User", List.of(
                attribute("userName", "string", true, "server", "readWrite"),
                attribute("displayName", "string", false, "none", "readWrite"),
                Map.of("name", "name", "type", "complex", "multiValued", false, "required", false,
                        "mutability", "readWrite", "returned", "default", "subAttributes", List.of(
                                attribute("formatted", "string", false, "none", "readWrite"),
                                attribute("givenName", "string", false, "none", "readWrite"),
                                attribute("familyName", "string", false, "none", "readWrite"))),
                attribute("active", "boolean", false, "none", "readWrite"),
                attribute("externalId", "string", false, "none", "readWrite"),
                Map.of("name", "emails", "type", "complex", "multiValued", true, "required", false,
                        "mutability", "readWrite", "returned", "default", "subAttributes", List.of(
                                attribute("value", "string", false, "none", "readWrite"),
                                attribute("type", "string", false, "none", "readWrite"),
                                attribute("primary", "boolean", false, "none", "readWrite"))),
                Map.of("name", "groups", "type", "complex", "multiValued", true, "required", false,
                        "mutability", "readOnly", "returned", "default")));
    }

    private Map<String, Object> groupSchema() {
        return schema(ScimProtocol.GROUP_SCHEMA, "Group", List.of(
                attribute("displayName", "string", true, "server", "readOnly"),
                Map.of("name", "members", "type", "complex", "multiValued", true, "required", false,
                        "mutability", "readWrite", "returned", "default")));
    }

    private Map<String, Object> schema(String id, String name, List<Map<String, Object>> attributes) {
        return Map.of("schemas", List.of("urn:ietf:params:scim:schemas:core:2.0:Schema"), "id", id, "name", name,
                "attributes", attributes, "meta", Map.of("resourceType", "Schema", "location", url("/Schemas/" + id)));
    }

    private static Map<String, Object> attribute(String name, String type, boolean required, String uniqueness,
                                                 String mutability) {
        return Map.of("name", name, "type", type, "multiValued", false, "required", required,
                "caseExact", false, "mutability", mutability, "returned", "default", "uniqueness", uniqueness);
    }

    // ---------------------------------------------------------------- helpers

    private static ResponseEntity<Object> ok(Object body) {
        return ResponseEntity.ok().contentType(SCIM_JSON).body(body);
    }

    private static String url(String path) {
        return ServletUriComponentsBuilder.fromCurrentContextPath().path("/scim/v2" + path).toUriString();
    }

    private static UUID userId(String id) {
        try {
            return UUID.fromString(id.trim());
        } catch (IllegalArgumentException e) {
            throw new ScimException(404, null, "User not found");
        }
    }

    private static Role role(String id) {
        return Arrays.stream(Role.values()).filter(r -> r.name().equalsIgnoreCase(id.trim())).findFirst()
                .orElseThrow(() -> new ScimException(404, null, "Group not found"));
    }

    private static RequestContext context(HttpServletRequest request) {
        ClientInfo info = ClientInfo.from(request);
        return new RequestContext(info.ipAddress(), info.userAgent());
    }
}
