package com.saoui.level;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/** Client-side cache of players' synced SAO cursor statuses (Green / Orange / Red). */
public final class SaoCursorClient {
    private SaoCursorClient() {}

    private static final Map<UUID, Integer> STATUSES = new HashMap<>();

    public static void update(Map<UUID, Integer> incoming) {
        if (incoming == null) return;
        for (Map.Entry<UUID, Integer> en : incoming.entrySet()) {
            int st = en.getValue();
            if (st <= SaoCursorLogic.STATUS_GREEN) {
                STATUSES.remove(en.getKey());
            } else {
                STATUSES.put(en.getKey(), st);
            }
        }
    }

    public static int getStatus(UUID playerUuid) {
        return STATUSES.getOrDefault(playerUuid, SaoCursorLogic.STATUS_GREEN);
    }

    public static void reset() {
        STATUSES.clear();
    }
}
