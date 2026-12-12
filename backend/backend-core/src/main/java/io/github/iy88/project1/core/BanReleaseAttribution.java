package io.github.iy88.project1.core;

/** A server-authorized reversal of exactly one account ban and its dependent restrictions. */
public record BanReleaseAttribution(long caseId, long accountId, long banId, Trigger trigger,
                                    long responsibleAccountId) {
    public static final String EXPIRY_KIND = "account.ban_expiry";

    public enum Trigger { MANUAL, EXPIRY }

    public BanReleaseAttribution {
        if (caseId <= 0 || accountId <= 0 || banId <= 0 || responsibleAccountId <= 0 || trigger == null) {
            throw new IllegalArgumentException("Invalid ban release");
        }
    }

    public void requireActor(ExecutionContext context) {
        boolean authorized = switch (trigger) {
            case MANUAL -> context.actorKind() == ExecutionContext.ActorKind.ACCOUNT
                    && Long.toString(responsibleAccountId).equals(context.actorId());
            case EXPIRY -> context.actorKind() == ExecutionContext.ActorKind.SYSTEM
                    && EXPIRY_KIND.equals(context.actorId());
        };
        if (!authorized) {
            throw new BusinessError("ACTION_NOT_ALLOWED", 403, "无权解除此封禁");
        }
    }
}
