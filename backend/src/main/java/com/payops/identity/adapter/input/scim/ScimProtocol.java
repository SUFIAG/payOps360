package com.payops.identity.adapter.input.scim;

import com.payops.identity.application.port.input.ScimProvisioningUseCase.FilterAttribute;
import com.payops.identity.application.port.input.ScimProvisioningUseCase.UserAttributes;
import com.payops.identity.application.port.input.ScimProvisioningUseCase.UserChanges;
import com.payops.identity.application.port.input.ScimProvisioningUseCase.UserFilter;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Parsing of the SCIM 2.0 subset PayOps360 supports (RFC 7643/7644), tolerant of the dialects
 * Microsoft Entra ID and Okta send: case-insensitive operation names and attribute paths,
 * booleans as strings ("True"/"False"), PATCH operations with or without a {@code path}, and
 * enterprise-extension attributes, which are ignored.
 */
final class ScimProtocol {

    static final String MEDIA_TYPE = "application/scim+json";
    static final String USER_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:User";
    static final String GROUP_SCHEMA = "urn:ietf:params:scim:schemas:core:2.0:Group";
    static final String LIST_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:ListResponse";
    static final String PATCH_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:PatchOp";
    static final String ERROR_SCHEMA = "urn:ietf:params:scim:api:messages:2.0:Error";

    private static final Pattern EQ_FILTER = Pattern.compile(
            "^\\s*([A-Za-z][A-Za-z0-9.]*)\\s+eq\\s+\"((?:[^\"\\\\]|\\\\.)*)\"\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern MEMBER_PATH = Pattern.compile(
            "^\\s*members\\s*\\[\\s*value\\s+eq\\s+\"((?:[^\"\\\\]|\\\\.)*)\"\\s*\\]\\s*$", Pattern.CASE_INSENSITIVE);
    private static final Pattern EMAIL_PATH = Pattern.compile(
            "^\\s*emails(\\[[^\\]]*\\])?(\\.value)?\\s*$", Pattern.CASE_INSENSITIVE);

    private ScimProtocol() {
    }

    // ----------------------------------------------------------------- filters

    /** A parsed {@code attribute eq "value"} filter. */
    record EqFilter(String attribute, String value) {
    }

    /** Parses {@code attribute eq "value"}; null or blank input means no filter. */
    static Optional<EqFilter> parseEqFilter(String filter) {
        if (filter == null || filter.isBlank()) {
            return Optional.empty();
        }
        Matcher m = EQ_FILTER.matcher(filter);
        if (!m.matches()) {
            throw ScimException.badRequest("invalidFilter", "Only 'attribute eq \"value\"' filters are supported");
        }
        return Optional.of(new EqFilter(m.group(1), unescape(m.group(2))));
    }

    static UserFilter userFilter(String filter) {
        return parseEqFilter(filter).map(f -> {
            String attribute = f.attribute().toLowerCase(Locale.ROOT);
            return switch (attribute) {
                case "username" -> new UserFilter(FilterAttribute.USER_NAME, f.value());
                case "externalid" -> new UserFilter(FilterAttribute.EXTERNAL_ID, f.value());
                default -> throw ScimException.badRequest("invalidFilter",
                        "Users can be filtered by userName or externalId only");
            };
        }).orElse(null);
    }

    // ------------------------------------------------------------ user bodies

    /** The attributes of a POST or PUT user body. */
    static UserAttributes userAttributes(Map<String, Object> body) {
        if (body == null) {
            throw ScimException.badRequest("invalidSyntax", "A user resource is required");
        }
        Map<String, Object> attrs = lowerKeys(body);
        String userName = text(attrs.get("username"));
        if (userName == null) {
            userName = primaryEmail(attrs.get("emails"));
        }
        if (userName == null) {
            throw ScimException.badRequest("invalidValue", "userName is required");
        }
        Object activeValue = attrs.get("active");
        boolean active = activeValue == null || bool(activeValue, "active");
        return new UserAttributes(userName, displayName(attrs), active, text(attrs.get("externalid")));
    }

    private static String displayName(Map<String, Object> attrs) {
        String display = text(attrs.get("displayname"));
        if (display != null) {
            return display;
        }
        if (attrs.get("name") instanceof Map<?, ?> name) {
            Map<String, Object> n = lowerKeys(name);
            String formatted = text(n.get("formatted"));
            if (formatted != null) {
                return formatted;
            }
            String given = text(n.get("givenname"));
            String family = text(n.get("familyname"));
            String joined = ((given == null ? "" : given) + " " + (family == null ? "" : family)).trim();
            return joined.isEmpty() ? null : joined;
        }
        return null;
    }

    // ------------------------------------------------------------- user PATCH

    /** Collects the changes of a user PatchOp; unsupported attributes are ignored. */
    static UserChanges userPatch(Map<String, Object> body) {
        PatchCollector c = new PatchCollector();
        for (Operation op : operations(body)) {
            if (op.kind() == OpKind.REMOVE) {
                if (op.path() != null && op.path().trim().equalsIgnoreCase("externalId")) {
                    c.externalId = "";
                }
                continue;
            }
            if (op.path() == null) {
                if (!(op.value() instanceof Map<?, ?> map)) {
                    throw ScimException.badRequest("invalidValue", "An operation without path needs an object value");
                }
                lowerKeys(map).forEach((k, v) -> c.apply(k, v));
            } else {
                c.apply(op.path().trim().toLowerCase(Locale.ROOT), op.value());
            }
        }
        String email = c.userName != null ? c.userName : c.email;
        return new UserChanges(email, c.displayName, c.givenName, c.familyName, c.active, c.externalId);
    }

    private static final class PatchCollector {
        String userName;
        String email;
        String displayName;
        String givenName;
        String familyName;
        Boolean active;
        String externalId;

        void apply(String path, Object value) {
            switch (path) {
                case "active" -> active = bool(value, "active");
                case "username" -> userName = required(value, "userName");
                case "displayname" -> displayName = text(value);
                case "name.givenname" -> givenName = text(value);
                case "name.familyname" -> familyName = text(value);
                case "name.formatted" -> displayName = text(value);
                case "externalid" -> externalId = value == null ? "" : String.valueOf(value);
                case "name" -> {
                    if (value instanceof Map<?, ?> map) {
                        lowerKeys(map).forEach((k, v) -> apply("name." + k, v));
                    }
                }
                default -> {
                    if (EMAIL_PATH.matcher(path).matches()) {
                        String found = value instanceof List<?> || value instanceof Map<?, ?>
                                ? primaryEmail(value) : text(value);
                        if (found != null) {
                            email = found;
                        }
                    }
                    // Anything else (phone numbers, enterprise extension, ...) is not stored.
                }
            }
        }
    }

    // ------------------------------------------------------------ group PATCH

    /**
     * Member changes of a group PatchOp.
     *
     * @param replace the complete new member list when an operation replaced it, otherwise null
     */
    record GroupPatch(Set<String> add, Set<String> remove, Set<String> replace) {
    }

    static GroupPatch groupPatch(Map<String, Object> body) {
        Set<String> add = new LinkedHashSet<>();
        Set<String> remove = new LinkedHashSet<>();
        Set<String> replace = null;
        for (Operation op : operations(body)) {
            String path = op.path() == null ? null : op.path().trim();
            Object value = op.value();
            if (path == null && value instanceof Map<?, ?> map) {
                Map<String, Object> attrs = lowerKeys(map);
                if (!attrs.containsKey("members")) {
                    continue; // e.g. a displayName change: role names are fixed
                }
                path = "members";
                value = attrs.get("members");
            }
            if (path == null) {
                throw ScimException.badRequest("noTarget", "A group operation needs a path");
            }
            Matcher single = MEMBER_PATH.matcher(path);
            if (single.matches()) {
                if (op.kind() != OpKind.REMOVE) {
                    throw ScimException.badRequest("invalidPath", "Use path 'members' to add members");
                }
                remove.add(unescape(single.group(1)));
                continue;
            }
            if (!path.equalsIgnoreCase("members")) {
                continue; // displayName and other attributes of a role group cannot change
            }
            Set<String> ids = memberIds(value);
            switch (op.kind()) {
                case ADD -> add.addAll(ids);
                case REMOVE -> {
                    if (value == null) {
                        throw ScimException.badRequest("noTarget", "Name the members to remove");
                    }
                    remove.addAll(ids);
                }
                case REPLACE -> replace = ids;
            }
        }
        return new GroupPatch(add, remove, replace);
    }

    private static Set<String> memberIds(Object value) {
        Set<String> ids = new LinkedHashSet<>();
        if (value == null) {
            return ids;
        }
        List<?> items = value instanceof List<?> list ? list : List.of(value);
        for (Object item : items) {
            if (item instanceof Map<?, ?> map) {
                String id = text(lowerKeys(map).get("value"));
                if (id != null) {
                    ids.add(id);
                }
            } else {
                throw ScimException.badRequest("invalidValue", "Members must be objects with a value");
            }
        }
        return ids;
    }

    // ---------------------------------------------------------------- PatchOp

    enum OpKind { ADD, REPLACE, REMOVE }

    record Operation(OpKind kind, String path, Object value) {
    }

    static List<Operation> operations(Map<String, Object> body) {
        if (body == null) {
            throw ScimException.badRequest("invalidSyntax", "A PatchOp body is required");
        }
        Object raw = lowerKeys(body).get("operations");
        if (!(raw instanceof List<?> list) || list.isEmpty()) {
            throw ScimException.badRequest("invalidSyntax", "Operations are required");
        }
        return list.stream().map(item -> {
            if (!(item instanceof Map<?, ?> map)) {
                throw ScimException.badRequest("invalidSyntax", "Each operation must be an object");
            }
            Map<String, Object> op = lowerKeys(map);
            String name = text(op.get("op"));
            OpKind kind;
            try {
                kind = OpKind.valueOf(name == null ? "" : name.toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw ScimException.badRequest("invalidSyntax", "Unsupported operation '" + name + "'");
            }
            return new Operation(kind, text(op.get("path")), op.get("value"));
        }).toList();
    }

    // ---------------------------------------------------------------- helpers

    /** Booleans may arrive as JSON booleans or as the strings "true"/"false" in any case. */
    static boolean bool(Object value, String attribute) {
        if (value instanceof Boolean b) {
            return b;
        }
        if (value instanceof String s) {
            String t = s.trim();
            if (t.equalsIgnoreCase("true")) {
                return true;
            }
            if (t.equalsIgnoreCase("false")) {
                return false;
            }
        }
        throw ScimException.badRequest("invalidValue", attribute + " must be a boolean");
    }

    private static String required(Object value, String attribute) {
        String text = text(value);
        if (text == null) {
            throw ScimException.badRequest("invalidValue", attribute + " must not be empty");
        }
        return text;
    }

    static String text(Object value) {
        if (value == null) {
            return null;
        }
        String s = String.valueOf(value).trim();
        return s.isEmpty() ? null : s;
    }

    /** The primary e-mail, else the "work" one, else the first. */
    static String primaryEmail(Object emails) {
        List<?> items = emails instanceof List<?> list ? list : emails instanceof Map<?, ?> ? List.of(emails) : List.of();
        String work = null;
        String first = null;
        for (Object item : items) {
            if (!(item instanceof Map<?, ?> map)) {
                continue;
            }
            Map<String, Object> e = lowerKeys(map);
            String value = text(e.get("value"));
            if (value == null) {
                continue;
            }
            if (e.get("primary") != null && isTrue(e.get("primary"))) {
                return value;
            }
            if (work == null && "work".equalsIgnoreCase(text(e.get("type")))) {
                work = value;
            }
            if (first == null) {
                first = value;
            }
        }
        return work != null ? work : first;
    }

    private static boolean isTrue(Object value) {
        return value instanceof Boolean b ? b : value instanceof String s && s.trim().equalsIgnoreCase("true");
    }

    static Map<String, Object> lowerKeys(Map<?, ?> map) {
        Map<String, Object> result = new java.util.LinkedHashMap<>();
        map.forEach((k, v) -> result.put(String.valueOf(k).toLowerCase(Locale.ROOT), v));
        return result;
    }

    private static String unescape(String value) {
        return value.replace("\\\"", "\"").replace("\\\\", "\\");
    }
}
