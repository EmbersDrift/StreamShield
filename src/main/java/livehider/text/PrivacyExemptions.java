package livehider.text;

import java.util.Collection;
import java.util.HashSet;
import java.util.Set;
import java.util.UUID;

/**
 * Public party/friend privacy exemption registry.
 *
 * <p>Players whose UUIDs are present in the exempt set retain their real names (across chat,
 * TAB, nametags, and scoreboards) and their real skins even while global anonymization and
 * skin randomization are active.
 */
public final class PrivacyExemptions {
    private static final Object LOCK = new Object();
    private static volatile Set<UUID> exemptUuids = Set.of();

    private PrivacyExemptions() {
    }

    /**
     * Replaces the set of player UUIDs exempted from name anonymization and skin obfuscation.
     * Pass {@code null} or an empty collection to clear all exemptions.
     */
    public static void setExempt(Collection<UUID> uuids) {
        Set<UUID> next;
        if (uuids == null || uuids.isEmpty()) {
            next = Set.of();
        } else {
            HashSet<UUID> copy = new HashSet<>(uuids.size());
            for (UUID id : uuids) {
                if (id != null) {
                    copy.add(id);
                }
            }
            next = copy.isEmpty() ? Set.of() : Set.copyOf(copy);
        }
        boolean changed;
        synchronized (LOCK) {
            if (exemptUuids.equals(next)) {
                return;
            }
            exemptUuids = next;
            changed = true;
        }
        if (changed) {
            NameAnonymizer.onExemptionsChanged();
        }
    }

    /** Returns {@code true} if {@code uuid} is currently exempted from name and skin hiding. */
    public static boolean isExempt(UUID uuid) {
        if (uuid == null) return false;
        Set<UUID> current = exemptUuids;
        return !current.isEmpty() && current.contains(uuid);
    }

    /** Returns an unmodifiable snapshot of currently exempted player UUIDs. */
    public static Set<UUID> getExempt() {
        return exemptUuids;
    }
}
