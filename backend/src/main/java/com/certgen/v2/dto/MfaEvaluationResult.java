package com.certgen.v2.dto;

import java.time.Instant;
import java.util.UUID;

public record MfaEvaluationResult(
        Status status,
        UUID adminId,
        int failedAttempts,
        int remainingAttempts,
        Instant lockoutUntil,
        Long matchedTimestep
) {
    public enum Status {
        SUCCESS,
        INVALID_CODE,
        ACTIVE_LOCKOUT,
        REPLAY_DETECTED,
        ACCOUNT_INACTIVE
    }

    public static MfaEvaluationResult success(UUID adminId, Long matchedTimestep) {
        return new MfaEvaluationResult(Status.SUCCESS, adminId, 0, 5, null, matchedTimestep);
    }

    public static MfaEvaluationResult invalidCode(UUID adminId, int failedAttempts, Instant lockoutUntil) {
        int remaining = Math.max(0, 5 - failedAttempts);
        return new MfaEvaluationResult(Status.INVALID_CODE, adminId, failedAttempts, remaining, lockoutUntil, null);
    }

    public static MfaEvaluationResult activeLockout(UUID adminId, Instant lockoutUntil) {
        return new MfaEvaluationResult(Status.ACTIVE_LOCKOUT, adminId, 5, 0, lockoutUntil, null);
    }

    public static MfaEvaluationResult replay(UUID adminId) {
        return new MfaEvaluationResult(Status.REPLAY_DETECTED, adminId, 0, 5, null, null);
    }

    public static MfaEvaluationResult inactive(UUID adminId) {
        return new MfaEvaluationResult(Status.ACCOUNT_INACTIVE, adminId, 0, 0, null, null);
    }
}
