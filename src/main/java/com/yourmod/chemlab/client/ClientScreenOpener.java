package com.yourmod.chemlab.client;

import com.yourmod.chemlab.client.screen.LabHazardSignScreen;
import com.yourmod.chemlab.client.screen.LabInfoBoardScreen;
import com.yourmod.chemlab.client.screen.RetrosynthesisScreen;
import net.minecraft.client.Minecraft;
import net.minecraft.core.BlockPos;

import javax.annotation.Nullable;

/**
 * 客户端界面打开辅助类（供 DistExecutor 在客户端安全调用，避免服务端加载 Screen 类）
 */
public final class ClientScreenOpener {
    private ClientScreenOpener() {}

    public static void openHazardSignScreen(BlockPos pos) {
        Minecraft.getInstance().setScreen(new LabHazardSignScreen(pos));
    }

    public static void openInfoBoardScreen(BlockPos pos) {
        Minecraft.getInstance().setScreen(new LabInfoBoardScreen(pos));
    }

    public static void openRetrosynthesisScreen(@Nullable String preloadSmiles) {
        RetrosynthesisScreen.open(preloadSmiles);
    }

    public static void handleRetrosynthesisResponse(int requestId, int action, String jsonPayload) {
        RetrosynthesisScreen.handleServerResponse(requestId, action, jsonPayload);
    }
}
