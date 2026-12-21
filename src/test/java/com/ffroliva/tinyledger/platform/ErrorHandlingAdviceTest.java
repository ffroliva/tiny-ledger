package com.ffroliva.tinyledger.platform;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;
import org.springframework.context.support.StaticMessageSource;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.context.request.async.AsyncRequestNotUsableException;
import org.springframework.web.method.annotation.ExceptionHandlerMethodResolver;

/**
 * Routing and logging of {@link ErrorHandlingAdvice}'s exception handlers.
 *
 * <p>Each exception is dispatched through {@link ExceptionHandlerMethodResolver}, the resolver Spring MVC
 * itself uses, so the test pins which handler answers an exception type and not only what a handler does
 * once it has been called.
 */
class ErrorHandlingAdviceTest {

    private final ErrorHandlingAdvice advice = new ErrorHandlingAdvice(new StaticMessageSource());
    private final ExceptionHandlerMethodResolver resolver =
            new ExceptionHandlerMethodResolver(ErrorHandlingAdvice.class);
    private final Logger adviceLogger = (Logger) LoggerFactory.getLogger(ErrorHandlingAdvice.class);
    private final ListAppender<ILoggingEvent> events = new ListAppender<>();
    private Level originalLevel;

    @BeforeEach
    void captureLog() {
        originalLevel = adviceLogger.getLevel();
        adviceLogger.setLevel(Level.DEBUG);
        events.start();
        adviceLogger.addAppender(events);
    }

    @AfterEach
    void releaseLog() {
        adviceLogger.detachAppender(events);
        adviceLogger.setLevel(originalLevel);
        events.stop();
    }

    @Test
    void clientAbortIsNotLoggedAsAnError() throws Exception {
        Object answer = dispatch(new AsyncRequestNotUsableException("ServletResponse failed to flushBuffer"));

        assertThat(events.list).extracting(ILoggingEvent::getLevel).doesNotContain(Level.ERROR);
        assertThat(answer).as("a client that has gone is owed no response body").isNull();
    }

    @Test
    void clientAbortIsLoggedAtDebug() throws Exception {
        dispatch(new AsyncRequestNotUsableException("ServletResponse failed to flushBuffer"));

        assertThat(events.list).hasSize(1);
        ILoggingEvent event = events.list.get(0);
        assertThat(event.getLevel()).isEqualTo(Level.DEBUG);
        assertThat(event.getThrowableProxy())
                .as("no stack trace for a routine disconnect")
                .isNull();
    }

    @Test
    void anUnrelatedExceptionStillLogsAtErrorAndReturnsProblemDetails() throws Exception {
        Object answer = dispatch(new IllegalStateException("boom"));

        assertThat(answer).isInstanceOfSatisfying(ResponseEntity.class, response -> {
            assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
            assertThat(response.getBody()).isInstanceOf(ProblemDetail.class);
        });
        List<ILoggingEvent> errors = events.list.stream()
                .filter(event -> event.getLevel() == Level.ERROR)
                .toList();
        assertThat(errors).hasSize(1);
    }

    private Object dispatch(Exception exception) throws Exception {
        Method handler = resolver.resolveMethodByThrowable(exception);
        assertThat(handler)
                .as("an @ExceptionHandler for %s", exception.getClass().getSimpleName())
                .isNotNull();
        assertThat(handler.isAnnotationPresent(ExceptionHandler.class)).isTrue();
        handler.setAccessible(true);
        try {
            return handler.invoke(advice, exception);
        } catch (InvocationTargetException e) {
            throw (Exception) e.getCause();
        }
    }
}
