package htre.stream;

/** Follows a run. The pipeline calls both methods on the thread that called {@link Pipeline#run}. */
public interface RunListener {

    RunListener NONE = new RunListener() {
    };

    /** Called before each read. It may wait, which slows the stream down. */
    default void beforeRead(RunCounts soFar) throws InterruptedException {
    }

    /** Called after each write. The counts keep changing, so copy what you need. */
    default void afterWrite(RunCounts soFar) {
    }
}
