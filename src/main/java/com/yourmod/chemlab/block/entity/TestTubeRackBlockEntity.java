package com.yourmod.chemlab.block.entity;

import com.yourmod.chemlab.core.db.ChemDatabase;
import com.yourmod.chemlab.core.model.ChemModels.CompoundInfo;
import com.yourmod.chemlab.core.model.Mixture;
import com.yourmod.chemlab.item.TestTubeItem;
import com.yourmod.chemlab.registry.ModBlockEntities;
import net.minecraft.core.BlockPos;
import net.minecraft.world.phys.AABB;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientGamePacketListener;
import net.minecraft.network.protocol.game.ClientboundBlockEntityDataPacket;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;

import javax.annotation.Nullable;

/**
 * 6 孔实验试管架 BlockEntity：
 * 可插放最多 6 支试管或离心管，并实时渲染每支管内液体的颜色与液面高度，便于平行小试比色。
 */
public class TestTubeRackBlockEntity extends BlockEntity {
    public static final int SLOT_COUNT = 6;
    private final ItemStack[] tubes = new ItemStack[SLOT_COUNT];

    public TestTubeRackBlockEntity(BlockPos pos, BlockState state) {
        super(ModBlockEntities.TEST_TUBE_RACK.get(), pos, state);
        for (int i = 0; i < SLOT_COUNT; i++) tubes[i] = ItemStack.EMPTY;
    }

    public ItemStack getTube(int slot) {
        if (slot < 0 || slot >= SLOT_COUNT) return ItemStack.EMPTY;
        return tubes[slot];
    }

    public boolean insertTube(ItemStack held) {
        for (int i = 0; i < SLOT_COUNT; i++) {
            if (tubes[i].isEmpty()) {
                ItemStack single = held.copy();
                single.setCount(1);
                tubes[i] = single;
                sync();
                return true;
            }
        }
        return false;
    }

    public ItemStack removeLastTube() {
        for (int i = SLOT_COUNT - 1; i >= 0; i--) {
            if (!tubes[i].isEmpty()) {
                ItemStack out = tubes[i].copy();
                tubes[i] = ItemStack.EMPTY;
                sync();
                return out;
            }
        }
        return ItemStack.EMPTY;
    }

    public int getTubeCount() {
        int c = 0;
        for (ItemStack s : tubes) if (!s.isEmpty()) c++;
        return c;
    }

    public int getTubeLiquidColor(int slot) {
        ItemStack s = getTube(slot);
        if (s.isEmpty()) return 0xFFFFFF;
        Mixture mix = TestTubeItem.getMixture(s);
        if (mix.isEmpty()) return 0xFFFFFF;
        return mix.computeBlendedColor(smi -> ChemDatabase.getInstance().getCompound(smi)
                .map(CompoundInfo::colorRgb).orElse(0x9CC6DE));
    }

    public double getTubeMoles(int slot) {
        ItemStack s = getTube(slot);
        if (s.isEmpty()) return 0.0;
        return TestTubeItem.getMixture(s).getTotalMoles();
    }

    private void sync() {
        setChanged();
        if (level != null && !level.isClientSide) {
            level.sendBlockUpdated(worldPosition, getBlockState(), getBlockState(), Block.UPDATE_ALL);
        }
    }

    @Override
    protected void saveAdditional(CompoundTag tag) {
        super.saveAdditional(tag);
        ListTag list = new ListTag();
        for (int i = 0; i < SLOT_COUNT; i++) {
            CompoundTag entry = new CompoundTag();
            entry.putInt("Slot", i);
            if (!tubes[i].isEmpty()) {
                tubes[i].save(entry);
            }
            list.add(entry);
        }
        tag.put("Tubes", list);
    }

    @Override
    public void load(CompoundTag tag) {
        super.load(tag);
        for (int i = 0; i < SLOT_COUNT; i++) tubes[i] = ItemStack.EMPTY;
        if (tag.contains("Tubes", Tag.TAG_LIST)) {
            ListTag list = tag.getList("Tubes", Tag.TAG_COMPOUND);
            for (int i = 0; i < list.size(); i++) {
                CompoundTag entry = list.getCompound(i);
                int slot = entry.getInt("Slot");
                if (slot >= 0 && slot < SLOT_COUNT && entry.contains("id")) {
                    tubes[slot] = ItemStack.of(entry);
                }
            }
        }
    }

    @Override
    public CompoundTag getUpdateTag() {
        return saveWithoutMetadata();
    }

    @Override
    public AABB getRenderBoundingBox() {
        return new AABB(worldPosition.offset(-1, -1, -1), worldPosition.offset(2, 2, 2));
    }

    @Nullable
    @Override
    public Packet<ClientGamePacketListener> getUpdatePacket() {
        return ClientboundBlockEntityDataPacket.create(this);
    }
}
