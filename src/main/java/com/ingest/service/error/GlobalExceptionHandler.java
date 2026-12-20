package com.ingest.service.error;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.TransientDataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.servlet.mvc.method.annotation.ResponseEntityExceptionHandler;

/**
 * Returns RFC 9457 ProblemDetail bodies with fixed text. Exception messages can carry
 * PHI (for example a SQL constraint message quoting a value), so they are never sent to
 * the client and never logged: only the exception type and where it was thrown.
 */
@RestControllerAdvice
public class GlobalExceptionHandler extends ResponseEntityExceptionHandler {

	private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

	/** Client errors raised by our own code; the detail is constant text, never request data. */
	@ExceptionHandler(ApiProblemException.class)
	public ProblemDetail handleApiProblem(ApiProblemException ex) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(ex.status(), ex.getMessage());
		problem.setTitle(ex.status().getReasonPhrase());
		problem.setProperty("code", ex.errorCode());
		return problem;
	}

	@ExceptionHandler({ DataAccessResourceFailureException.class, TransientDataAccessException.class })
	public ProblemDetail handleDatabaseUnavailable(Exception ex) {
		log.warn("Database unavailable: {} at {}", ex.getClass().getSimpleName(), origin(ex));
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE,
				"The database is currently unavailable. Please retry shortly.");
		problem.setTitle("Service Unavailable");
		return problem;
	}

	@ExceptionHandler(Exception.class)
	public ProblemDetail handleUnexpected(Exception ex) {
		log.error("Unhandled exception: {} at {}", ex.getClass().getName(), origin(ex));
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.INTERNAL_SERVER_ERROR,
				"An unexpected error occurred.");
		problem.setTitle("Internal Server Error");
		return problem;
	}

	static String origin(Throwable ex) {
		StackTraceElement[] trace = ex.getStackTrace();
		return trace.length == 0 ? "unknown" : trace[0].toString();
	}

}
