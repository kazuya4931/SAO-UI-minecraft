package com.saoui.party;

import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.world.PersistentState;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * World-level persistent storage for SAO parties ({@code data/saoui_parties.dat} in Overworld),
 * preserving party membership, leader, and per-party settings across player disconnects and server restarts.
 */
public final class SaoPartyState extends PersistentState {
    private static final String STATE_KEY = "saoui_parties";

    public record SavedParty(
            UUID id,
            UUID leader,
            List<UUID> members,
            Map<UUID, String> memberNames,
            boolean friendlyFireProtection,
            boolean xpShare
    ) {}

    private List<SavedParty> parties = new ArrayList<>();

    public SaoPartyState() {}

    public static SaoPartyState get(MinecraftServer server) {
        if (server == null) return null;
        ServerWorld overworld = server.getOverworld();
        if (overworld == null) return null;
        return overworld.getPersistentStateManager().getOrCreate(
                SaoPartyState::fromNbt,
                SaoPartyState::new,
                STATE_KEY
        );
    }

    public List<SavedParty> getParties() {
        return parties;
    }

    public void setParties(List<SavedParty> snapshot) {
        this.parties = snapshot == null ? new ArrayList<>() : new ArrayList<>(snapshot);
        this.markDirty();
    }

    @Override
    public NbtCompound writeNbt(NbtCompound nbt) {
        NbtList list = new NbtList();
        for (SavedParty p : parties) {
            if (p == null || p.members.isEmpty() || p.leader == null) continue;
            NbtCompound tag = new NbtCompound();
            tag.putUuid("id", p.id);
            tag.putUuid("leader", p.leader);
            tag.putBoolean("friendlyFire", p.friendlyFireProtection);
            tag.putBoolean("xpShare", p.xpShare);

            NbtList memList = new NbtList();
            for (UUID uid : p.members) {
                NbtCompound mt = new NbtCompound();
                mt.putUuid("uuid", uid);
                String name = p.memberNames.get(uid);
                if (name != null && !name.isEmpty()) {
                    mt.putString("name", name);
                }
                memList.add(mt);
            }
            tag.put("members", memList);
            list.add(tag);
        }
        nbt.put("parties", list);
        return nbt;
    }

    public static SaoPartyState fromNbt(NbtCompound nbt) {
        SaoPartyState state = new SaoPartyState();
        if (!nbt.contains("parties", NbtElement.LIST_TYPE)) return state;
        NbtList list = nbt.getList("parties", NbtElement.COMPOUND_TYPE);
        for (int i = 0; i < list.size(); i++) {
            NbtCompound tag = list.getCompound(i);
            if (!tag.containsUuid("id") || !tag.containsUuid("leader")) continue;
            UUID id = tag.getUuid("id");
            UUID leader = tag.getUuid("leader");
            boolean ff = !tag.contains("friendlyFire") || tag.getBoolean("friendlyFire");
            boolean xp = !tag.contains("xpShare") || tag.getBoolean("xpShare");

            List<UUID> members = new ArrayList<>();
            Map<UUID, String> names = new HashMap<>();
            if (tag.contains("members", NbtElement.LIST_TYPE)) {
                NbtList memList = tag.getList("members", NbtElement.COMPOUND_TYPE);
                for (int j = 0; j < memList.size(); j++) {
                    NbtCompound mt = memList.getCompound(j);
                    if (!mt.containsUuid("uuid")) continue;
                    UUID uid = mt.getUuid("uuid");
                    if (!members.contains(uid)) {
                        members.add(uid);
                    }
                    String name = mt.getString("name");
                    if (!name.isEmpty()) {
                        names.put(uid, name);
                    }
                }
            }
            if (members.isEmpty()) continue;
            if (!members.contains(leader)) {
                leader = members.get(0);
            }
            state.parties.add(new SavedParty(id, leader, members, names, ff, xp));
        }
        return state;
    }
}
