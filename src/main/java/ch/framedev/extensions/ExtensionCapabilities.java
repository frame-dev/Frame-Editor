package ch.framedev.extensions;

import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.Collections;

/**
 * Immutable snapshot of the host's supported public extension contract.
 * API version and capability-contract version are independent: API 1 can grow additively.
 * A capability describes an implemented API, not permission, context eligibility, or
 * availability of a third-party runtime/provider.
 */
public record ExtensionCapabilities(int contractVersion, int apiVersion, Map<String, Integer> revisions) {
    public ExtensionCapabilities {
        if (contractVersion < 0 || apiVersion < 1)
            throw new IllegalArgumentException("Invalid extension API contract version");
        Objects.requireNonNull(revisions, "Capability revisions");
        var copy = new TreeMap<String, Integer>();
        revisions.forEach((id, revision) -> {
            if (id == null || !id.matches("[a-z][a-z0-9-]*(\\.[a-z][a-z0-9-]*)+") || revision == null || revision < 1)
                throw new IllegalArgumentException("Invalid extension capability");
            copy.put(id, revision);
        });
        if (contractVersion == 0 && !copy.isEmpty())
            throw new IllegalArgumentException("An unknown contract must not advertise capabilities");
        revisions = Collections.unmodifiableMap(copy);
    }

    /** API-1 implementation without an explicit capability contract. Unknown is not support. */
    public static ExtensionCapabilities unknown() {
        return new ExtensionCapabilities(0, 1, Map.of());
    }

    /** Older/unknown or future unrecognized contract formats fail closed. */
    public boolean supports(String id, int minimumRevision) {
        return contractVersion == 1 && minimumRevision > 0 && id != null
                && revisions.getOrDefault(id, 0) >= minimumRevision;
    }
}
