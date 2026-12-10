package com.payops.identity.adapter.input.scim;

import com.payops.identity.application.port.input.ScimProvisioningUseCase.FilterAttribute;
import com.payops.identity.application.port.input.ScimProvisioningUseCase.UserChanges;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScimProtocolTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @SuppressWarnings("unchecked")
    private static Map<String, Object> json(String text) {
        return JSON.readValue(text, Map.class);
    }

    // ----------------------------------------------------------------- filters

    @Test
    void parsesUserNameAndExternalIdFilters() {
        var byName = ScimProtocol.userFilter("userName eq \"Dana@Acme.com\"");
        assertThat(byName.attribute()).isEqualTo(FilterAttribute.USER_NAME);
        assertThat(byName.value()).isEqualTo("Dana@Acme.com");

        var byExternal = ScimProtocol.userFilter("  externalId EQ \"00u1-ab\\\"c\"  ");
        assertThat(byExternal.attribute()).isEqualTo(FilterAttribute.EXTERNAL_ID);
        assertThat(byExternal.value()).isEqualTo("00u1-ab\"c");
    }

    @Test
    void noFilterMeansEverything() {
        assertThat(ScimProtocol.userFilter(null)).isNull();
        assertThat(ScimProtocol.userFilter("  ")).isNull();
    }

    @Test
    void unsupportedFiltersAreRejectedWithInvalidFilter() {
        assertThatThrownBy(() -> ScimProtocol.userFilter("userName sw \"d\""))
                .isInstanceOfSatisfying(ScimException.class, e -> {
                    assertThat(e.status()).isEqualTo(400);
                    assertThat(e.scimType()).isEqualTo("invalidFilter");
                });
        assertThatThrownBy(() -> ScimProtocol.userFilter("displayName eq \"Dana\""))
                .isInstanceOf(ScimException.class);
        assertThatThrownBy(() -> ScimProtocol.userFilter("userName eq \"a\" and active eq true"))
                .isInstanceOf(ScimException.class);
    }

    // ------------------------------------------------------------- user bodies

    @Test
    void createBodyMapsUserNameNameActiveAndExternalId() {
        var attrs = ScimProtocol.userAttributes(json("""
                {"schemas":["urn:ietf:params:scim:schemas:core:2.0:User"],"userName":"dana@acme.com",
                 "externalId":"e-42","active":"True","name":{"givenName":"Dana","familyName":"Whitfield"},
                 "emails":[{"value":"dana@acme.com","type":"work","primary":true}]}"""));
        assertThat(attrs.email()).isEqualTo("dana@acme.com");
        assertThat(attrs.displayName()).isEqualTo("Dana Whitfield");
        assertThat(attrs.active()).isTrue();
        assertThat(attrs.externalId()).isEqualTo("e-42");
    }

    @Test
    void createBodyWithoutUserNameFallsBackToPrimaryEmailAndDefaultsActive() {
        var attrs = ScimProtocol.userAttributes(json("""
                {"displayName":"Dana W","emails":[{"value":"other@acme.com","type":"home"},
                 {"value":"dana@acme.com","primary":"true"}]}"""));
        assertThat(attrs.email()).isEqualTo("dana@acme.com");
        assertThat(attrs.displayName()).isEqualTo("Dana W");
        assertThat(attrs.active()).isTrue();
    }

    @Test
    void createBodyNeedsAUserName() {
        assertThatThrownBy(() -> ScimProtocol.userAttributes(json("{\"displayName\":\"x\"}")))
                .isInstanceOf(ScimException.class);
    }

    // -------------------------------------------------------------- user PATCH

    @Test
    void entraDeactivationWithStringBoolean() {
        UserChanges changes = ScimProtocol.userPatch(json("""
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"Replace","path":"active","value":"False"}]}"""));
        assertThat(changes.active()).isFalse();
        assertThat(changes.email()).isNull();
        assertThat(changes.displayName()).isNull();
    }

    @Test
    void oktaDeactivationWithoutPath() {
        UserChanges changes = ScimProtocol.userPatch(json("""
                {"schemas":["urn:ietf:params:scim:api:messages:2.0:PatchOp"],
                 "Operations":[{"op":"replace","value":{"active":false}}]}"""));
        assertThat(changes.active()).isFalse();
    }

    @Test
    void entraAttributeUpdatesAreMapped() {
        UserChanges changes = ScimProtocol.userPatch(json("""
                {"Operations":[
                  {"op":"Replace","path":"name.givenName","value":"Dana"},
                  {"op":"Replace","path":"name.familyName","value":"Stone"},
                  {"op":"Replace","path":"emails[type eq \\"work\\"].value","value":"dana.stone@acme.com"},
                  {"op":"Add","path":"externalId","value":"e-7"},
                  {"op":"Add","path":"urn:ietf:params:scim:schemas:extension:enterprise:2.0:User:department","value":"Ops"},
                  {"op":"Replace","path":"active","value":"True"}]}"""));
        assertThat(changes.givenName()).isEqualTo("Dana");
        assertThat(changes.familyName()).isEqualTo("Stone");
        assertThat(changes.email()).isEqualTo("dana.stone@acme.com");
        assertThat(changes.externalId()).isEqualTo("e-7");
        assertThat(changes.active()).isTrue();
    }

    @Test
    void userNameWinsOverEmailsAndNameObjectIsUnfolded() {
        UserChanges changes = ScimProtocol.userPatch(json("""
                {"Operations":[{"op":"replace","value":{"userName":"new@acme.com",
                  "emails":[{"value":"mail@acme.com","primary":true}],
                  "name":{"formatted":"Dana Q. Stone"},"displayName":"Dana Stone"}}]}"""));
        assertThat(changes.email()).isEqualTo("new@acme.com");
        assertThat(changes.displayName()).isEqualTo("Dana Stone");
    }

    @Test
    void removingExternalIdClearsIt() {
        UserChanges changes = ScimProtocol.userPatch(json("""
                {"Operations":[{"op":"remove","path":"externalId"}]}"""));
        assertThat(changes.externalId()).isEmpty();
    }

    @Test
    void malformedPatchesAreRejected() {
        assertThatThrownBy(() -> ScimProtocol.userPatch(json("{\"Operations\":[]}")))
                .isInstanceOf(ScimException.class);
        assertThatThrownBy(() -> ScimProtocol.userPatch(json("{\"Operations\":[{\"op\":\"move\",\"path\":\"active\"}]}")))
                .isInstanceOf(ScimException.class);
        assertThatThrownBy(() -> ScimProtocol.userPatch(json(
                "{\"Operations\":[{\"op\":\"replace\",\"path\":\"active\",\"value\":\"maybe\"}]}")))
                .isInstanceOfSatisfying(ScimException.class, e -> assertThat(e.scimType()).isEqualTo("invalidValue"));
    }

    // ------------------------------------------------------------- group PATCH

    @Test
    void groupMembersAddAndRemoveInBothDialects() {
        var patch = ScimProtocol.groupPatch(json("""
                {"Operations":[
                  {"op":"Add","path":"members","value":[{"value":"u-1"},{"value":"u-2"}]},
                  {"op":"Remove","path":"members[value eq \\"u-3\\"]"},
                  {"op":"remove","path":"members","value":[{"value":"u-4"}]}]}"""));
        assertThat(patch.add()).containsExactly("u-1", "u-2");
        assertThat(patch.remove()).containsExactly("u-3", "u-4");
        assertThat(patch.replace()).isNull();
    }

    @Test
    void groupMemberReplaceAndDisplayNameChangesAreHandled() {
        var patch = ScimProtocol.groupPatch(json("""
                {"Operations":[
                  {"op":"replace","value":{"displayName":"ignored"}},
                  {"op":"replace","path":"members","value":[{"value":"u-9"}]}]}"""));
        assertThat(patch.replace()).containsExactly("u-9");
        assertThat(patch.add()).isEmpty();
    }

    @Test
    void removingAllMembersWithoutNamingThemIsRefused() {
        assertThatThrownBy(() -> ScimProtocol.groupPatch(json("{\"Operations\":[{\"op\":\"remove\",\"path\":\"members\"}]}")))
                .isInstanceOf(ScimException.class);
    }
}
