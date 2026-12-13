package org.example.common;

import com.mongodb.MongoException;
import lombok.RequiredArgsConstructor;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.OptimisticLockingFailureException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.util.function.Supplier;

/**
 * Runs work in a MongoDB transaction and retries it when it lost a race with another request
 * (two orders taking stock from the same batch at the same moment).
 */
@Component
@RequiredArgsConstructor
public class TransactionRunner {

    private static final Logger LOG = LoggerFactory.getLogger(TransactionRunner.class);
    private static final int MAX_ATTEMPTS = 3;

    private final TransactionTemplate transactionTemplate;

    public <T> T run(Supplier<T> work) {
        for (int attempt = 1; ; attempt++) {
            try {
                return transactionTemplate.execute(status -> work.get());
            } catch (RuntimeException ex) {
                if (attempt >= MAX_ATTEMPTS || !isRetryable(ex)) {
                    throw ex;
                }
                LOG.info("Transaction conflict, retrying (attempt {} of {}): {}", attempt + 1, MAX_ATTEMPTS, ex.getMessage());
            }
        }
    }

    static boolean isRetryable(Throwable ex) {
        for (Throwable t = ex; t != null; t = t.getCause()) {
            if (t instanceof OptimisticLockingFailureException) {
                return true;
            }
            if (t instanceof MongoException mongo && mongo.hasErrorLabel(MongoException.TRANSIENT_TRANSACTION_ERROR_LABEL)) {
                return true;
            }
            if (t.getCause() == t) {
                break;
            }
        }
        return false;
    }
}
