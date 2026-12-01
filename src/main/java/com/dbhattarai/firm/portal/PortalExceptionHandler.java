package com.dbhattarai.firm.portal;

import com.dbhattarai.firm.practice.ClientPortalController;
import com.dbhattarai.firm.practice.PracticeController;
import com.dbhattarai.firm.security.AuditController;
import java.util.Map;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Scoped exception handler for portal controllers, leaving Spring Security exceptions unhandled
 * so {@code ExceptionTranslationFilter} returns {@code 401}/{@code 403} JSON responses.
 */
@RestControllerAdvice(assignableTypes = {
    TaskController.class,
    UserController.class,
    PracticeController.class,
    ClientPortalController.class,
    AuditController.class,
    SystemStatusController.class
})
public class PortalExceptionHandler {

    @ExceptionHandler(ResourceNotFoundException.class)
    public ResponseEntity<Map<String, Object>> handleNotFound(ResourceNotFoundException ex) {
        return errorResponse(HttpStatus.NOT_FOUND, ex.getMessage());
    }

    @ExceptionHandler(ConflictException.class)
    public ResponseEntity<Map<String, Object>> handleConflict(ConflictException ex) {
        return errorResponse(HttpStatus.CONFLICT, ex.getMessage());
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<Map<String, Object>> handleValidation(MethodArgumentNotValidException ex) {
        FieldError fieldError = ex.getBindingResult().getFieldError();
        String message = fieldError != null && fieldError.getDefaultMessage() != null
            ? fieldError.getDefaultMessage()
            : "Validation failed";
        return errorResponse(HttpStatus.BAD_REQUEST, message);
    }

    @ExceptionHandler({
        IllegalArgumentException.class,
        HttpMessageNotReadableException.class,
        MethodArgumentTypeMismatchException.class,
        DataIntegrityViolationException.class
    })
    public ResponseEntity<Map<String, Object>> handleBadRequest(Exception ex) {
        String message = ex instanceof HttpMessageNotReadableException
            ? "Malformed or unreadable JSON request body"
            : ex instanceof MethodArgumentTypeMismatchException
                ? "Invalid path or query parameter"
                : ex instanceof DataIntegrityViolationException
                    ? "Data integrity constraint violated"
                    : ex.getMessage();
        return errorResponse(HttpStatus.BAD_REQUEST, message != null ? message : "Bad request");
    }

    private static ResponseEntity<Map<String, Object>> errorResponse(HttpStatus status, String message) {
        return ResponseEntity.status(status).body(Map.of(
            "success", false,
            "error", message
        ));
    }
}
