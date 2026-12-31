package com.rnpc.inventory.security;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.HttpSession;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.security.web.authentication.SavedRequestAwareAuthenticationSuccessHandler;

import java.io.IOException;
import java.time.Duration;

/**
 * Where a successful sign-in lands. Everyone goes to "/", except a visitor who started signing in
 * from the PC builder, who is sent back to it. Spring's saved request cannot do this: /build is
 * public, so nothing is ever saved for it.
 * <p>
 * The destination is one of two fixed addresses, never one taken from the request.
 */
public class SignInSuccessHandler implements AuthenticationSuccessHandler {

    /** Session attribute: when the visitor pressed the builder's sign-in button, in epoch millis. */
    static final String FROM_BUILDER = "rnpc.signInFromBuilderAt";

    /** A sign-in finished later than this is treated as unrelated to the builder. */
    static final Duration LIFETIME = Duration.ofMinutes(10);

    private final AuthenticationSuccessHandler home = alwaysTo("/");
    private final AuthenticationSuccessHandler builder = alwaysTo("/build");

    public static void rememberBuilder(HttpSession session) {
        session.setAttribute(FROM_BUILDER, System.currentTimeMillis());
    }

    @Override
    public void onAuthenticationSuccess(HttpServletRequest request, HttpServletResponse response,
                                        Authentication authentication) throws IOException, ServletException {
        AuthenticationSuccessHandler target = cameFromBuilder(request) ? builder : home;
        target.onAuthenticationSuccess(request, response, authentication);
    }

    /** Reads the note once and removes it, so it cannot steer a later sign-in. */
    private static boolean cameFromBuilder(HttpServletRequest request) {
        HttpSession session = request.getSession(false);
        if (session == null) {
            return false;
        }
        Object askedAt = session.getAttribute(FROM_BUILDER);
        session.removeAttribute(FROM_BUILDER);
        return askedAt instanceof Long at && System.currentTimeMillis() - at < LIFETIME.toMillis();
    }

    /** What defaultSuccessUrl(url, true) builds: the address wins over any saved request. */
    private static AuthenticationSuccessHandler alwaysTo(String url) {
        SavedRequestAwareAuthenticationSuccessHandler handler = new SavedRequestAwareAuthenticationSuccessHandler();
        handler.setDefaultTargetUrl(url);
        handler.setAlwaysUseDefaultTargetUrl(true);
        return handler;
    }
}
