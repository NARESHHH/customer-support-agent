package com.customersupport.agent.api;

import com.customersupport.agent.agent.AiServiceUnavailableException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

@RestControllerAdvice
public class GlobalExceptionHandler {

	@ExceptionHandler({
			MethodArgumentNotValidException.class,
			HandlerMethodValidationException.class,
			ConstraintViolationException.class,
			HttpMessageNotReadableException.class
	})
	public ResponseEntity<ProblemDetail> badRequest(Exception exception, HttpServletRequest request) {
		return problem(HttpStatus.BAD_REQUEST, "Invalid request", "Check the request body and field constraints.", request);
	}

	@ExceptionHandler(InvalidChatRequestException.class)
	public ResponseEntity<ProblemDetail> invalidChat(InvalidChatRequestException exception, HttpServletRequest request) {
		return problem(HttpStatus.BAD_REQUEST, "Invalid chat request", exception.getMessage(), request);
	}

	@ExceptionHandler(AiServiceUnavailableException.class)
	public ResponseEntity<ProblemDetail> aiUnavailable(AiServiceUnavailableException exception, HttpServletRequest request) {
		return problem(HttpStatus.SERVICE_UNAVAILABLE, "AI service unavailable",
				"The support assistant is temporarily unavailable. Please try again shortly.", request);
	}

	@ExceptionHandler(Exception.class)
	public ResponseEntity<ProblemDetail> internalError(Exception exception, HttpServletRequest request) {
		return problem(HttpStatus.INTERNAL_SERVER_ERROR, "Request failed",
				"The request could not be completed.", request);
	}

	private ResponseEntity<ProblemDetail> problem(
			HttpStatus status,
			String title,
			String detail,
			HttpServletRequest request) {
		var body = ProblemDetail.forStatusAndDetail(status, detail);
		body.setTitle(title);
		body.setInstance(URI.create(request.getRequestURI()));
		return ResponseEntity.status(status).body(body);
	}
}
