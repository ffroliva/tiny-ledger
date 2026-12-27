package com.ffroliva.tinyledger.platform;

import com.ffroliva.tinyledger.shared.error.ErrorCode;
import com.ffroliva.tinyledger.shared.error.TinyLedgerException;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.context.MessageSource;
import org.springframework.context.i18n.LocaleContextHolder;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.ErrorResponse;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Spec §6.5: the error catalogue, once, for every module — {@code platform} is composition glue rather than
 * an application module (§3/§4.5, {@code spring.modulith.detection-strategy=explicitly-annotated}), which is
 * what lets it name exception types from both {@code ledger} and {@code shared} the way {@code config} names
 * services from both.
 *
 * <p>It outranks Boot's own {@code ProblemDetailsExceptionHandler} deliberately: that one is {@code @Order(0)}
 * and would otherwise answer the validation failures with {@code about:blank}, which carries no
 * machine-readable code (§7.1's one divergence from Starling).
 */
@Order(Ordered.HIGHEST_PRECEDENCE)
@RestControllerAdvice
public class ErrorHandlingAdvice {

    private static final Logger log = LoggerFactory.getLogger(ErrorHandlingAdvice.class);

    /**
     * SS6.5's human-readable half. {@code ErrorCode.messageKey()} had existed since the catalogue was
     * written with no bundle behind it and no caller, so every problem detail went out WITHOUT a
     * {@code detail} -- including examples in the contract that promised one. This is that hook, wired.
     */
    private final MessageSource messages;

    public ErrorHandlingAdvice(MessageSource messages) {
        this.messages = messages;
    }

    /**
     * §6.5's one 400. {@code ConstraintViolationException} is the request-parameter case: the generated
     * interfaces are {@code @Validated}, so an implementing controller is method-validation proxied and its
     * {@code @Min}/{@code @Max} parameter bounds fail through AOP rather than through Spring MVC's own
     * {@code HandlerMethodValidationException} — both are listed so the answer does not depend on which.
     */
    @ExceptionHandler({
        MethodArgumentNotValidException.class,
        HttpMessageNotReadableException.class,
        HandlerMethodValidationException.class,
        MethodArgumentTypeMismatchException.class,
        ConstraintViolationException.class
    })
    ResponseEntity<ProblemDetail> malformed() {
        return problem(ErrorCode.INVALID_AMOUNT);
    }

    /** §6.5: one catalogue, one translation. The code carries status, type and title. */
    @ExceptionHandler(TinyLedgerException.class)
    ResponseEntity<ProblemDetail> catalogued(TinyLedgerException exception) {
        return problem(exception.code(), exception.args());
    }

    /**
     * The client closed the connection while the response was being written. Nobody is left to receive a
     * body and the abort is routine, so it is logged at debug without a stack trace and nothing is written.
     * Only the direct type is handled; an abort wrapped in another exception has not been observed.
     */
    @ExceptionHandler(AsyncRequestNotUsableException.class)
    void clientAbort(AsyncRequestNotUsableException exception) {
        log.debug("client closed the connection before the response was written: {}", exception.getMessage());
    }

    /**
     * Everything else. An exception that already carries its own answer keeps it — the 422 refusals and the
     * 501 auditor pair the adapters raise as {@link org.springframework.web.ErrorResponseException}, and
     * Spring's own 404/405/415, which this handler would otherwise flatten into 500s. Anything left is a
     * genuine surprise, and nothing internal crosses the boundary with it: no message, no stack trace, no
     * identifiers (§6.5).
     */
    @ExceptionHandler(Exception.class)
    ResponseEntity<ProblemDetail> unexpected(Exception exception) {
        if (exception instanceof ErrorResponse declared) {
            // §6.5: the declared headers are part of the answer — 405's Allow, 503's Retry-After.
            return ResponseEntity.status(declared.getStatusCode())
                    .headers(declared.getHeaders())
                    .body(traced(declared.getBody()));
        }
        // The body says nothing, so the log has to: this is the only record a 500 ever leaves.
        log.error("unhandled exception at the API boundary", exception);
        return respond(
                HttpStatus.INTERNAL_SERVER_ERROR, traced(ProblemDetail.forStatus(HttpStatus.INTERNAL_SERVER_ERROR)));
    }

    private ResponseEntity<ProblemDetail> problem(ErrorCode code, Object... args) {
        HttpStatus status = HttpStatus.valueOf(code.status());
        ProblemDetail body = ProblemDetail.forStatus(status);
        body.setType(URI.create(code.type()));
        body.setTitle(code.title());
        // Null default rather than the throwing overload: a missing key must not turn an error
        // response into a 500. It degrades to no `detail`, exactly as before this was wired, and
        // ErrorCodeTest is what stops it degrading unnoticed.
        String detail = messages.getMessage(code.messageKey(), args, null, locale());
        if (detail != null) body.setDetail(detail);
        return respond(status, traced(body));
    }

    private static Locale locale() {
        return LocaleContextHolder.getLocale();
    }

    private static ResponseEntity<ProblemDetail> respond(HttpStatusCode status, ProblemDetail body) {
        return ResponseEntity.status(status).body(body);
    }

    /**
     * §6.5/§6.6: the correlating id. {@link FapiInteractionIdFilter} is what puts it there.
     *
     * <p>Read from {@code interactionId} and published as {@code traceId}, and the asymmetry is
     * deliberate: since §14 step 9 part 2, Micrometer Tracing owns the MDC key {@code traceId} and would
     * overwrite this value, while the JSON property name is a published part of the error contract and is
     * left alone. §6.5 records that the name is now a misnomer.
     */
    private static ProblemDetail traced(ProblemDetail body) {
        String interactionId = MDC.get(FapiInteractionIdFilter.MDC_KEY);
        if (interactionId != null) body.setProperty("traceId", interactionId);
        return body;
    }
}
