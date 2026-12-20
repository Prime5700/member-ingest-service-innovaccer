package com.ingest.service.error;

import org.springframework.http.HttpStatus;

/**
 * A client error with a fixed, PHI-free detail. Only pass constant text written in this
 * code base, never a value taken from the request.
 */
public class ApiProblemException extends RuntimeException {

	private final HttpStatus status;

	private final String errorCode;

	public ApiProblemException(HttpStatus status, String errorCode, String fixedDetail) {
		super(fixedDetail, null, false, false);
		this.status = status;
		this.errorCode = errorCode;
	}

	public HttpStatus status() {
		return status;
	}

	/** Short machine code, stored on failed ingest runs. */
	public String errorCode() {
		return errorCode;
	}

}
