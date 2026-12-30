package com.finledger.core.error;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URI;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.TypeMismatchException;
import org.springframework.dao.PessimisticLockingFailureException;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.HttpMediaTypeNotAcceptableException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.ServletWebRequest;
import org.springframework.web.context.request.WebRequest;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;
import org.springframework.web.servlet.resource.NoResourceFoundException;

/**
 * The one place where an exception becomes an HTTP error. Every error, ours or Spring's,
 * leaves as RFC 7807 Problem Details with a stable reasonCode:
 * {type, title, status, detail, instance, reasonCode}.
 *
 * Spring checks this class for every controller, and also when no controller method matched
 * at all (unknown URL, wrong method). Controllers have no @ExceptionHandler of their own,
 * which would win over this one for their own errors and let the shape drift again.
 */
@RestControllerAdvice
class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    /** RFC 7807: "about:blank" means the status code says it all. Sent explicitly so every body has the same fields. */
    private static final URI NO_EXTRA_TYPE = URI.create("about:blank");

    /** Our own rules: the exception already knows its Reason Code; we only pick the status. */
    @ExceptionHandler(FinLedgerException.class)
    ProblemDetail finLedger(FinLedgerException e, HttpServletRequest request) {
        HttpStatus status = switch (e.category()) {
            case INVALID_REQUEST -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case REJECTED -> HttpStatus.UNPROCESSABLE_CONTENT;
        };
        return problem(status, e.getMessage(), e.reasonCode(), request.getRequestURI());
    }

    /**
     * We waited too long for another Transfer's lock (ADR 0005). The transaction rolled back,
     * nothing was written, so the client may simply retry (PRD, life of one transfer, step 5).
     */
    @ExceptionHandler(PessimisticLockingFailureException.class)
    ProblemDetail tryAgain(PessimisticLockingFailureException e, HttpServletRequest request) {
        return problem(HttpStatus.SERVICE_UNAVAILABLE,
                "The account is busy; nothing was changed. Retry the request.", "TRY_AGAIN", request.getRequestURI());
    }

    /**
     * Anything nobody expected: a bug. The full error goes to our log; the client gets a
     * generic sentence, never a stack trace, SQL or table name.
     */
    @ExceptionHandler(Exception.class)
    ProblemDetail unexpected(Exception e, HttpServletRequest request) {
        log.error("Unexpected error on {} {}", request.getMethod(), request.getRequestURI(), e);
        return problem(HttpStatus.INTERNAL_SERVER_ERROR,
                "Something went wrong on our side.", "INTERNAL_ERROR", request.getRequestURI());
    }

    /**
     * Spring's own errors (bad JSON, @Valid failures, 404 for an unknown URL, 405, 415...).
     * ResponseEntityExceptionHandler already builds their Problem Details; every one of them
     * passes through here, so this is where they get a reasonCode, type and instance.
     */
    @Override
    protected ResponseEntity<Object> handleExceptionInternal(
            Exception e, Object body, HttpHeaders headers, HttpStatusCode status, WebRequest request) {
        ResponseEntity<Object> response = super.handleExceptionInternal(e, body, headers, status, request);
        if (response != null && response.getBody() instanceof ProblemDetail problem) {
            problem.setType(NO_EXTRA_TYPE);
            problem.setProperty("reasonCode", reasonCodeFor(e, status));
            if (problem.getInstance() == null && request instanceof ServletWebRequest servlet) {
                problem.setInstance(URI.create(servlet.getRequest().getRequestURI()));
            }
        }
        return response;
    }

    private static String reasonCodeFor(Exception e, HttpStatusCode status) {
        return switch (e) {
            case MethodArgumentNotValidException ignored -> "VALIDATION_FAILED";
            case HandlerMethodValidationException ignored -> "VALIDATION_FAILED";
            case HttpMessageNotReadableException ignored -> "MALFORMED_REQUEST";
            case TypeMismatchException ignored -> "MALFORMED_REQUEST";
            case MissingServletRequestParameterException ignored -> "MALFORMED_REQUEST";
            case NoResourceFoundException ignored -> "NOT_FOUND";
            case NoHandlerFoundException ignored -> "NOT_FOUND";
            case HttpRequestMethodNotSupportedException ignored -> "METHOD_NOT_ALLOWED";
            case HttpMediaTypeNotSupportedException ignored -> "UNSUPPORTED_MEDIA_TYPE";
            case HttpMediaTypeNotAcceptableException ignored -> "NOT_ACCEPTABLE";
            // Anything else Spring raises (rare): the status's own name, e.g. CONTENT_TOO_LARGE.
            default -> {
                HttpStatus known = HttpStatus.resolve(status.value());
                yield known != null ? known.name() : "HTTP_" + status.value();
            }
        };
    }

    private static ProblemDetail problem(HttpStatus status, String detail, String reasonCode, String path) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(NO_EXTRA_TYPE);
        problem.setInstance(URI.create(path));
        problem.setProperty("reasonCode", reasonCode);
        return problem;
    }
}
