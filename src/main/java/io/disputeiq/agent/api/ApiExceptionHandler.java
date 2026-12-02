package io.disputeiq.agent.api;

import io.disputeiq.agent.application.RecommendationNotFoundException;
import io.disputeiq.agent.application.TokenBudgetExceededException;
import java.net.URI;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/** Maps agent validation and token-budget failures to RFC 9457 {@code application/problem+json}. */
@RestControllerAdvice
public class ApiExceptionHandler {

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.BAD_REQUEST, "Agent triage request validation failed");
        problem.setType(URI.create("https://disputeiq.io/errors/validation-failed"));
        problem.setTitle("Validation Failed");
        return problem;
    }

    @ExceptionHandler(RecommendationNotFoundException.class)
    public ProblemDetail handleRecommendationNotFound(RecommendationNotFoundException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/recommendation-not-found"));
        problem.setTitle("Recommendation Not Found");
        return problem;
    }

    @ExceptionHandler(TokenBudgetExceededException.class)
    public ProblemDetail handleBudgetExceeded(TokenBudgetExceededException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(HttpStatus.TOO_MANY_REQUESTS, ex.getMessage());
        problem.setType(URI.create("https://disputeiq.io/errors/token-budget-exceeded"));
        problem.setTitle("Tenant Token Budget Exceeded");
        return problem;
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ProblemDetail handleDuplicateKey(DuplicateKeyException ex) {
        ProblemDetail problem =
                ProblemDetail.forStatusAndDetail(
                        HttpStatus.CONFLICT,
                        "Concurrent review update conflict for recommendation");
        problem.setType(URI.create("https://disputeiq.io/errors/review-conflict"));
        problem.setTitle("Recommendation Review Conflict");
        return problem;
    }
}
