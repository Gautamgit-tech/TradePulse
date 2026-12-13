package com.tradepulse.tradepulse.security;

import org.springframework.security.authentication.AnonymousAuthenticationToken;
import org.springframework.security.core.Authentication;

import java.security.Principal;

public final class DemoIdentity {

    public static final String USER_ID = "demo-user";

    private DemoIdentity() {
    }

    public static String fromPrincipal(Principal principal) {
        if (principal == null) {
            return USER_ID;
        }
        if (principal instanceof Authentication authentication
                && (!authentication.isAuthenticated()
                || authentication instanceof AnonymousAuthenticationToken)) {
            return USER_ID;
        }
        return normalizeUserId(principal.getName());
    }

    public static String normalizeUserId(String userId) {
        if (userId == null || userId.isBlank()
                || "anonymousUser".equalsIgnoreCase(userId)
                || "anonymous".equalsIgnoreCase(userId)) {
            return USER_ID;
        }
        return userId.trim();
    }
}
