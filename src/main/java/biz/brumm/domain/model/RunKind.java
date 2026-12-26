package biz.brumm.domain.model;

/**
 * Herkunft eines Agent-Laufs in der Run-History (P4-27/P4-30).
 */
public enum RunKind {

    TURN,

    BACKGROUND_TASK,

    CRON_JOB,

    FOLLOW_UP
}
