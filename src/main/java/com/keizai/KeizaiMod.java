package com.keizai;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.mojang.logging.LogUtils;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.storage.LevelResource;
import net.minecraftforge.common.MinecraftForge;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.living.LivingDeathEvent;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.level.LevelEvent;
import net.minecraftforge.event.server.ServerStartingEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.common.Mod;
import org.slf4j.Logger;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.Random;

@Mod("keizai")
public class KeizaiMod {
    private static final Logger LOG = LogUtils.getLogger();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final int PERIOD_TICKS = 20 * 60 * 5; // 5分ごとに相場が動く
    private final Random random = new Random();
    private int ticks;

    static Economy economy = new Economy();
    private static Path file;

    public KeizaiMod() {
        MinecraftForge.EVENT_BUS.addListener((RegisterCommandsEvent e) -> Commands.register(e.getDispatcher()));
        MinecraftForge.EVENT_BUS.addListener(this::onStart);
        MinecraftForge.EVENT_BUS.addListener((ServerStoppingEvent e) -> { save(); });
        MinecraftForge.EVENT_BUS.addListener((LevelEvent.Save e) -> save());
        MinecraftForge.EVENT_BUS.addListener(this::onTick);
        MinecraftForge.EVENT_BUS.addListener(this::onLogin);
        MinecraftForge.EVENT_BUS.addListener(this::onDeath);
    }

    private void onStart(ServerStartingEvent e) {
        file = e.getServer().getWorldPath(LevelResource.ROOT).resolve("keizai.json");
        economy = new Economy();
        ticks = 0;
        if (!Files.exists(file)) return;
        try {
            Economy loaded = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), Economy.class);
            if (loaded == null) throw new IOException("empty file");
            economy = loaded;
        } catch (Exception ex) {
            // 壊れたデータを上書きしないように起動を止める
            throw new IllegalStateException("keizai.json を読み込めません: " + file, ex);
        }
    }

    static void save() {
        if (file == null) return;
        try {
            Path tmp = file.resolveSibling("keizai.json.tmp");
            Files.writeString(tmp, GSON.toJson(economy), StandardCharsets.UTF_8);
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        } catch (IOException ex) {
            LOG.error("経済データの保存に失敗しました", ex);
        }
    }

    private void onTick(TickEvent.ServerTickEvent e) {
        if (e.phase != TickEvent.Phase.END || ++ticks < PERIOD_TICKS) return;
        ticks = 0;
        economy.tick(random);
    }

    private void onLogin(PlayerEvent.PlayerLoggedInEvent e) {
        economy.join(e.getEntity().getStringUUID());
    }

    private void onDeath(LivingDeathEvent e) {
        if (!(e.getEntity() instanceof ServerPlayer p)) return;
        MinecraftServer server = p.getServer();
        for (String news : economy.onDeath(p.getStringUUID(), System.currentTimeMillis())) {
            server.getPlayerList().broadcastSystemMessage(
                    Component.literal("§c[経済速報] " + p.getGameProfile().getName() + " の死亡で " + news), false);
        }
    }
}
