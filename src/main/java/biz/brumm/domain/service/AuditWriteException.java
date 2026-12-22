package biz.brumm.domain.service;

/** Wird geworfen, wenn ein Audit-Ereignis nicht gespeichert werden konnte. */
public class AuditWriteException extends RuntimeException {

    public AuditWriteException(String message, Throwable cause) {
        super(message, cause);
    }
}
