/**
 * Lifecycle state of a single download task.
 */
public enum DownloadState {
    /** Waiting in the thread pool queue. */
    QUEUED,
    /** Currently performing an HTTP request or reading response bytes. */
    RUNNING,
    /** Waiting before retrying after a transient error. */
    RETRYING,
    /** Finished successfully and saved to disk. */
    COMPLETED,
    /** Failed permanently or exhausted all retry attempts. */
    FAILED,
    /** Cancelled by the user or interrupted. */
    CANCELLED;

    /**
     * Returns whether this state represents a finished task.
     *
     * @return {@code true} for {@link #COMPLETED}, {@link #FAILED}, or {@link #CANCELLED}
     */
    public boolean isTerminal() {
        return this == COMPLETED || this == FAILED || this == CANCELLED;
    }
}
