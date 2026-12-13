package com.rnpc.inventory.util;

import com.rnpc.inventory.entity.User;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.user.OAuth2User;

/**
 * The name shown for a signed-in person (batch S1). The order itself lives in one place,
 * {@link User#getDisplayName(String)}: full name, then the Google first name, then the username.
 * This class only fetches the Google first name from the current sign-in.
 *
 * For someone else's account (the support inbox, say) use {@link User#getDisplayName()}: their
 * Google first name is not stored, so it is full name then username.
 */
public final class DisplayNames {

    private DisplayNames() {
    }

    /** The Google first name of the signed-in person, or null when there is none. */
    public static String googleFirstName(Authentication authentication) {
        if (authentication != null && authentication.getPrincipal() instanceof OAuth2User google) {
            Object givenName = google.getAttribute("given_name");
            if (givenName != null && !givenName.toString().isBlank()) {
                return givenName.toString();
            }
        }
        return null;
    }

    /**
     * @param user           the signed-in person's account, or null if there is no row for them
     * @param authentication their current sign-in
     */
    public static String of(User user, Authentication authentication) {
        String googleFirstName = googleFirstName(authentication);
        if (user != null) {
            String name = user.getDisplayName(googleFirstName);
            if (name != null && !name.isBlank()) {
                return name;
            }
        }
        if (googleFirstName != null) {
            return googleFirstName;
        }
        return authentication == null ? null : authentication.getName();
    }
}
