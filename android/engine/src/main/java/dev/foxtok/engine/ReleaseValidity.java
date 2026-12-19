package dev.foxtok.engine;

/** Expiry limits first acceptance from the network, not continued offline use of verified storage. */
public final class ReleaseValidity {
    private ReleaseValidity() {}
    public static boolean valid(long issuedAt, long expiresAt, long now, boolean previouslyAccepted) {
        return issuedAt >= 0 && issuedAt <= now + 300 && expiresAt > issuedAt
                && (previouslyAccepted || expiresAt > now);
    }
}
