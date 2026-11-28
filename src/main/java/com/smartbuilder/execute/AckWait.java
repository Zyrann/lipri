package com.smartbuilder.execute;

/**
 * Waiting for the server's answer to a click (see {@link Acks}): ready one tick after the acknowledgement arrived (the client has
 * then replaced its own prediction with the server's block), or after the "verify-ticks" setting at the latest.
 */
final class AckWait {
    private final int sequence;
    private final int start;
    private int ackedAt = -1;

    AckWait(int sequence, int tick) {
        this.sequence = sequence;
        this.start = tick;
    }

    boolean ready(ExecContext c) {
        boolean confirmed = confirmed(c.acks, c.tick);
        return ackedAt >= 0 ? confirmed : c.tick - start >= c.settings.verifyTicks();
    }

    /** Prediction alone must never retire ownership of a mined scaffold block. */
    boolean confirmed(Acks acks, int tick) {
        if (ackedAt < 0 && acks.acked(sequence)) ackedAt = tick;
        return ackedAt >= 0 && tick >= ackedAt + 1;
    }

    boolean acked() {
        return ackedAt >= 0;
    }

    int waited(int tick) {
        return tick - start;
    }
}
