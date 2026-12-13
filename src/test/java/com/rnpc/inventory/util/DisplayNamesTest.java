package com.rnpc.inventory.util;

import com.rnpc.inventory.entity.User;
import org.junit.jupiter.api.Test;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.oauth2.client.authentication.OAuth2AuthenticationToken;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

/** The one order for a shown name (batch S1): full name, then Google first name, then username. */
class DisplayNamesTest {

    private static final String EMAIL = "shop.owner@example.com";

    private static User user(String fullName) {
        User u = new User();
        u.setId(1234567L);
        u.setUsername(EMAIL);
        u.setFullName(fullName);
        return u;
    }

    private static Authentication google(String givenName) {
        Map<String, Object> attributes = new HashMap<>();
        attributes.put("email", EMAIL);
        if (givenName != null) {
            attributes.put("given_name", givenName);
        }
        var authorities = List.of(new SimpleGrantedAuthority("ROLE_ADMIN"));
        return new OAuth2AuthenticationToken(new DefaultOAuth2User(authorities, attributes, "email"),
                authorities, "google");
    }

    @Test
    void theFullNameComesFirst() {
        assertEquals("Test Admin", DisplayNames.of(user("Test Admin"), google("Aiko")));
    }

    @Test
    void withNoFullNameItIsTheGoogleFirstName() {
        assertEquals("Aiko", DisplayNames.of(user("  "), google("Aiko")));
        assertEquals("Aiko", DisplayNames.of(user(null), google("Aiko")));
    }

    @Test
    void withNeitherItIsTheUsername() {
        assertEquals(EMAIL, DisplayNames.of(user(""), google(null)));
        assertEquals(EMAIL, DisplayNames.of(user(null), google("  ")));
        assertEquals(EMAIL, DisplayNames.of(user(null),
                new UsernamePasswordAuthenticationToken(EMAIL, "n/a", List.of())));
    }

    @Test
    void withNoAccountRowItIsTheGoogleFirstNameThenTheSignInName() {
        assertEquals("Aiko", DisplayNames.of(null, google("Aiko")));
        assertEquals(EMAIL, DisplayNames.of(null, google(null)));
        assertNull(DisplayNames.of(null, null));
    }

    @Test
    void someoneElsesAccountHasNoGoogleNameSoIsFullNameThenUsername() {
        assertEquals("Test User 2", user("Test User 2").getDisplayName());
        assertEquals(EMAIL, user(" ").getDisplayName());
    }

    @Test
    void theEmployeeLabelFollowsTheSameOrder() {
        assertEquals("Test Admin-34567", user("Test Admin").getEmployeeLabel("Aiko"));
        assertEquals("Aiko-34567", user("").getEmployeeLabel("Aiko"));
        assertEquals(EMAIL + "-34567", user("").getEmployeeLabel());
    }
}
