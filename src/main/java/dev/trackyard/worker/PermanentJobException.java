package dev.trackyard.worker;

/** A failure that retrying can't fix, such as bad input. The job goes straight to DEAD. */
public class PermanentJobException extends RuntimeException {

    public PermanentJobException(String message) {
        super(message);
    }
}
