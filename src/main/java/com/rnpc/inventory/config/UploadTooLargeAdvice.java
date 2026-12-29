package com.rnpc.inventory.config;

import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.ControllerAdvice;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.ModelAndView;

import java.util.Map;

/**
 * An upload over the multipart limits, on any form. Spring refuses it before it picks a controller,
 * so a handler inside a controller - or an advice limited to some packages - is never consulted.
 * Keep this one unrestricted.
 *
 * <p>It renders the error page rather than redirecting: the request was never read, so there is no
 * knowing which form sent it, and some forms (checkout) cannot be redirected back to.
 */
@ControllerAdvice
public class UploadTooLargeAdvice {

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ModelAndView tooLarge() {
        ModelAndView page = new ModelAndView("error", Map.of("status", HttpStatus.PAYLOAD_TOO_LARGE.value()));
        page.setStatus(HttpStatus.PAYLOAD_TOO_LARGE);
        return page;
    }
}
