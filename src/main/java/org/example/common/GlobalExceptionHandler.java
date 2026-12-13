package org.example.common;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

/**
 * Keeps the existing API convention: HTTP 200 with the real result code inside {@link CommonView},
 * and turns technical failures into messages a user can act on.
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger LOG = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    @ExceptionHandler(BusinessException.class)
    public ResponseEntity<CommonView> handleBusiness(BusinessException ex) {
        return ok(ex.getCode(), ex.getMessage());
    }

    @ExceptionHandler(AuthException.class)
    public ResponseEntity<CommonView> handleAuth(AuthException ex) {
        return new ResponseEntity<>(new CommonView(ex.getStatus(), ex.getMessage()), HttpStatus.valueOf(ex.getStatus()));
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<CommonView> handleUnreadable(HttpMessageNotReadableException ex) {
        LOG.debug("Unreadable request body", ex);
        return ok(400, "Request body is invalid: check field names, numbers, dates and enum values");
    }

    @ExceptionHandler({MissingServletRequestParameterException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<CommonView> handleBadParameter(Exception ex) {
        return ok(400, ex.getMessage());
    }

    @ExceptionHandler(DuplicateKeyException.class)
    public ResponseEntity<CommonView> handleDuplicate(DuplicateKeyException ex) {
        return ok(409, "This record already exists");
    }

    @ExceptionHandler(OptimisticLockingFailureException.class)
    public ResponseEntity<CommonView> handleConflict(OptimisticLockingFailureException ex) {
        return ok(409, "This record was changed by another request at the same time. Refresh and try again");
    }

    @ExceptionHandler(DataAccessResourceFailureException.class)
    public ResponseEntity<CommonView> handleDatabaseDown(DataAccessResourceFailureException ex) {
        LOG.error("Database unavailable", ex);
        return ok(503, "The database is not reachable right now. Try again in a moment");
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<CommonView> handleUnexpected(RuntimeException ex) {
        if (mentions(ex, "replica set member or mongos") || mentions(ex, "Transaction numbers are only allowed")) {
            LOG.error("MongoDB is not running as a replica set; transactions are unavailable", ex);
            return ok(503, "Stock changes need MongoDB running as a replica set (transactions). "
                    + "Start mongod with --replSet rs0 and run rs.initiate() once");
        }
        LOG.error("Unexpected error", ex);
        return new ResponseEntity<>(new CommonView(500, "Something went wrong on the server"), HttpStatus.INTERNAL_SERVER_ERROR);
    }

    private static boolean mentions(Throwable ex, String text) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t.getMessage() != null && t.getMessage().contains(text)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }

    private static ResponseEntity<CommonView> ok(int code, String message) {
        return new ResponseEntity<>(new CommonView(code, message), HttpStatus.OK);
    }
}
