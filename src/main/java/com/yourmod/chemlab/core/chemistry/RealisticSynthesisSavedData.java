package com.yourmod.chemlab.core.chemistry;

import com.yourmod.chemlab.network.ModNetwork;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.StringTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.saveddata.SavedData;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 世界级「真实合成」存档数据：持久化开关状态与已解锁/半表征分子集合。
 * 新建存档与老存档首次升级默认 enabled = true。
 */
public class RealisticSynthesisSavedData extends SavedData {
    public static final String DATA_NAME = "chemlab_realistic_synthesis";

    private final RealisticSynthesisManager.ProgressState state = new RealisticSynthesisManager.ProgressState();

    public RealisticSynthesisSavedData() {
        this.state.setEnabled(true);
    }

    public static RealisticSynthesisSavedData get(ServerLevel level) {
        return get(level.getServer());
    }

    public static RealisticSynthesisSavedData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(
                RealisticSynthesisSavedData::load,
                RealisticSynthesisSavedData::new,
                DATA_NAME
        );
    }

    public RealisticSynthesisManager.ProgressState getState() {
        return state;
    }

    public boolean isEnabled() {
        return state.isEnabled();
    }

    public void setEnabled(boolean enabled) {
        state.setEnabled(enabled);
        setDirty();
    }

    public boolean unlockKey(String key) {
        boolean changed = state.unlockKey(key);
        if (changed) setDirty();
        return changed;
    }

    public void resetProgress() {
        state.resetProgress();
        setDirty();
    }

    public static RealisticSynthesisSavedData load(CompoundTag tag) {
        RealisticSynthesisSavedData data = new RealisticSynthesisSavedData();
        boolean enabled = !tag.contains("Enabled", Tag.TAG_BYTE) || tag.getBoolean("Enabled");
        Set<String> nmr = readStringSet(tag, "NmrScanned");
        Set<String> ir = readStringSet(tag, "IrScanned");
        Set<String> unlocked = readStringSet(tag, "Unlocked");
        data.state.loadSnapshot(enabled, nmr, ir, unlocked);
        return data;
    }

    @Override
    public CompoundTag save(CompoundTag tag) {
        tag.putBoolean("Enabled", state.isEnabled());
        writeStringSet(tag, "NmrScanned", state.getNmrScannedCopy());
        writeStringSet(tag, "IrScanned", state.getIrScannedCopy());
        writeStringSet(tag, "Unlocked", state.getUnlockedCopy());
        return tag;
    }

    private static Set<String> readStringSet(CompoundTag tag, String key) {
        Set<String> set = new LinkedHashSet<>();
        if (!tag.contains(key, Tag.TAG_LIST)) return set;
        ListTag list = tag.getList(key, Tag.TAG_STRING);
        for (int i = 0; i < list.size(); i++) {
            String s = list.getString(i);
            if (!s.isBlank()) set.add(s);
        }
        return set;
    }

    private static void writeStringSet(CompoundTag tag, String key, Set<String> values) {
        ListTag list = new ListTag();
        for (String s : values) {
            if (s != null && !s.isBlank()) {
                list.add(StringTag.valueOf(s));
            }
        }
        tag.put(key, list);
    }

    public static void syncToPlayer(ServerPlayer player) {
        if (player == null || player.getServer() == null) return;
        RealisticSynthesisSavedData data = get(player.getServer());
        ModNetwork.sendToPlayer(player, RealisticSynthesisManager.buildPacket(data.state));
    }

    public static void syncToAll(MinecraftServer server) {
        if (server == null) return;
        RealisticSynthesisSavedData data = get(server);
        ModNetwork.sendToAll(RealisticSynthesisManager.buildPacket(data.state));
    }
}
