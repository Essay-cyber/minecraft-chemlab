package com.yourmod.chemlab.core.tubing;

import com.yourmod.chemlab.block.ExhaustDuctBlock;
import com.yourmod.chemlab.block.LabExhaustFanBlock;
import com.yourmod.chemlab.block.LargeFumeHoodPartBlock;
import com.yourmod.chemlab.block.LargeFumeHoodPartBlock.PartRole;
import com.yourmod.chemlab.block.entity.LabExhaustFanBlockEntity;
import com.yourmod.chemlab.block.entity.LargeFumeHoodBlockEntity;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;

import java.util.ArrayDeque;
import java.util.HashSet;
import java.util.Queue;
import java.util.Set;

/**
 * 实验室排风管道拓扑连通性搜索工具（轻量 BFS，最大搜索 64 格管道）：
 * - 判断大型通风橱排风口是否经由排气管连接到运行中的实验室排风风扇
 * - 当排风风扇开关或管道变动时，主动通知所有连通的通风橱即时刷新抽风状态
 */
public final class ExhaustNetworkHelper {
    public static final int MAX_DUCT_SEARCH = 64;

    private ExhaustNetworkHelper() {}

    public record ExhaustStatus(boolean connectedToFan, boolean fanRunning, int ductLength) {}

    /** 判断某位置方块是否为可对接排气管的节点（排气管 / 排风风扇 / 大型通风橱排风法兰口） */
    public static boolean isExhaustNode(Level level, BlockPos pos) {
        BlockState state = level.getBlockState(pos);
        if (state.getBlock() instanceof ExhaustDuctBlock) return true;
        if (state.getBlock() instanceof LabExhaustFanBlock) return true;
        return state.getBlock() instanceof LargeFumeHoodPartBlock
                && state.hasProperty(LargeFumeHoodPartBlock.ROLE)
                && state.getValue(LargeFumeHoodPartBlock.ROLE) == PartRole.EXHAUST_PORT;
    }

    /** 从通风橱顶部的排风法兰口出发，沿排气管搜索是否连接到排风风扇及其运行状态 */
    public static ExhaustStatus traceFromExhaustPort(Level level, BlockPos portPos) {
        Queue<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        visited.add(portPos);

        // 先检查排风口紧邻的排气管或直接坐落在排风口上的风扇
        boolean foundFan = false;
        boolean runningFan = false;
        int ductCount = 0;

        for (Direction dir : Direction.values()) {
            BlockPos next = portPos.relative(dir);
            if (!level.isLoaded(next)) continue;
            BlockState ns = level.getBlockState(next);
            if (ns.getBlock() instanceof LabExhaustFanBlock) {
                foundFan = true;
                if (isFanActive(level, next)) runningFan = true;
            } else if (ns.getBlock() instanceof ExhaustDuctBlock) {
                visited.add(next);
                queue.add(next);
            }
        }

        while (!queue.isEmpty() && ductCount < MAX_DUCT_SEARCH) {
            BlockPos curr = queue.poll();
            ductCount++;
            for (Direction dir : Direction.values()) {
                BlockPos next = curr.relative(dir);
                if (!visited.add(next) || !level.isLoaded(next)) continue;
                BlockState ns = level.getBlockState(next);
                if (ns.getBlock() instanceof LabExhaustFanBlock) {
                    foundFan = true;
                    if (isFanActive(level, next)) runningFan = true;
                } else if (ns.getBlock() instanceof ExhaustDuctBlock) {
                    queue.add(next);
                }
            }
        }

        return new ExhaustStatus(foundFan, runningFan, ductCount);
    }

    /** 从任意变动节点（风扇开关、排气管放置/拆除）出发，通知整条管道连通的全部大型通风橱立即刷新 */
    public static void notifyConnectedHoods(Level level, BlockPos originPos) {
        if (level == null || level.isClientSide) return;
        Queue<BlockPos> queue = new ArrayDeque<>();
        Set<BlockPos> visited = new HashSet<>();
        visited.add(originPos);
        queue.add(originPos);

        int steps = 0;
        while (!queue.isEmpty() && steps < MAX_DUCT_SEARCH + 8) {
            BlockPos curr = queue.poll();
            steps++;
            for (Direction dir : Direction.values()) {
                BlockPos next = curr.relative(dir);
                if (!visited.add(next) || !level.isLoaded(next)) continue;
                BlockState ns = level.getBlockState(next);
                if (ns.getBlock() instanceof ExhaustDuctBlock) {
                    queue.add(next);
                } else if (ns.getBlock() instanceof LargeFumeHoodPartBlock
                        && ns.hasProperty(LargeFumeHoodPartBlock.ROLE)
                        && ns.getValue(LargeFumeHoodPartBlock.ROLE) == PartRole.EXHAUST_PORT) {
                    LargeFumeHoodBlockEntity hood = LargeFumeHoodPartBlock.findMaster(level, next);
                    if (hood != null) {
                        hood.refreshExhaustStatus();
                    }
                }
            }
        }
    }

    private static boolean isFanActive(Level level, BlockPos fanPos) {
        if (level.getBlockEntity(fanPos) instanceof LabExhaustFanBlockEntity fan) {
            return fan.isRunning();
        }
        BlockState st = level.getBlockState(fanPos);
        return st.hasProperty(LabExhaustFanBlock.RUNNING) && st.getValue(LabExhaustFanBlock.RUNNING);
    }
}
