package com.tradepulse.tradepulse;

import com.tradepulse.tradepulse.security.DemoIdentity;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.AuthorityUtils;

import static org.junit.jupiter.api.Assertions.assertEquals;

class DemoIdentityTest {

    @Test
    void resolvesMissingAndAnonymousPrincipalsToDemoUser() {
        assertEquals(DemoIdentity.USER_ID, DemoIdentity.fromPrincipal(null));
        assertEquals(DemoIdentity.USER_ID,
                DemoIdentity.fromPrincipal(new UsernamePasswordAuthenticationToken(
                        "anonymousUser", null, AuthorityUtils.NO_AUTHORITIES)));
        assertEquals(DemoIdentity.USER_ID, DemoIdentity.normalizeUserId(" "));
    }

    @Test
    void preservesAnAuthenticatedUserIdentity() {
        var principal = new UsernamePasswordAuthenticationToken(
                "trader-123", null, AuthorityUtils.createAuthorityList("ROLE_USER"));

        assertEquals("trader-123", DemoIdentity.fromPrincipal(principal));
    }
}
