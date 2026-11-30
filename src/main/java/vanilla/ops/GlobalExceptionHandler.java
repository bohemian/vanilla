package vanilla.ops;

import static org.springframework.http.HttpStatus.*;

import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.time.Instant;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.context.request.WebRequest;

/**
 * RFC 9457 compliant
 *
 * @see <a href="https://datatracker.ietf.org/doc/html/rfc9457">RFC 9457</a>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

  private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

  /** Handles {@code @Valid @RequestBody} failures — returns 400 with per-field error messages. */
  @ExceptionHandler(MethodArgumentNotValidException.class)
  public ProblemDetail handleMethodArgumentNotValid(MethodArgumentNotValidException ex) {
    Map<String, String> errors =
        ex.getBindingResult().getFieldErrors().stream()
            .collect(
                Collectors.toMap(
                    FieldError::getField,
                    fe -> Objects.requireNonNullElse(fe.getDefaultMessage(), "invalid"),
                    (a, b) -> a + "; " + b));
    ProblemDetail problem = problemDetail(BAD_REQUEST, "Validation failed");
    problem.setProperty("errors", errors);
    return problem;
  }

  /**
   * Handles {@code @Validated} method-parameter failures (e.g. {@code @RequestParam @Min(0)}) —
   * returns 400 with per-parameter error messages.
   */
  @ExceptionHandler(ConstraintViolationException.class)
  public ProblemDetail handleConstraintViolation(ConstraintViolationException ex) {
    Map<String, String> errors =
        ex.getConstraintViolations().stream()
            .collect(
                Collectors.toMap(
                    cv -> {
                      // Strip method prefix: "getProductCodes.maxPriceCents" → "maxPriceCents"
                      String path = cv.getPropertyPath().toString();
                      int dot = path.lastIndexOf('.');
                      return dot >= 0 ? path.substring(dot + 1) : path;
                    },
                    cv -> cv.getMessage(),
                    (a, b) -> a + "; " + b));
    ProblemDetail problem = problemDetail(BAD_REQUEST, "Validation failed");
    problem.setProperty("errors", errors);
    return problem;
  }

  @ExceptionHandler(IllegalArgumentException.class)
  public ProblemDetail handleIllegalArgumentException(
      IllegalArgumentException ex, WebRequest request) {
    return problemDetail(BAD_REQUEST, ex.getMessage());
  }

  @ExceptionHandler(IllegalStateException.class)
  public ProblemDetail handleIllegalStateException(IllegalStateException ex, WebRequest request) {
    return problemDetail(CONFLICT, ex.getMessage());
  }

  @ExceptionHandler(Exception.class)
  public ProblemDetail handleGenericException(Exception ex, WebRequest request) {
    log.error("Unhandled exception", ex);
    return problemDetail(ex);
  }

  private static ProblemDetail problemDetail(Exception exception) {
    ProblemDetail problemDetail = problemDetail(INTERNAL_SERVER_ERROR, exception.getMessage());
    problemDetail.setProperty("exception", exception.getClass().getSimpleName());
    return problemDetail;
  }

  private static ProblemDetail problemDetail(HttpStatus httpStatus, String detail) {
    ProblemDetail problemDetail = ProblemDetail.forStatusAndDetail(httpStatus, detail);
    problemDetail.setTitle(httpStatus.getReasonPhrase());
    problemDetail.setType(
        URI.create(
            "https://en.wikipedia.org/wiki/List_of_HTTP_status_codes#" + httpStatus.value()));
    problemDetail.setProperty("timestamp", Instant.now());
    return problemDetail;
  }
}
