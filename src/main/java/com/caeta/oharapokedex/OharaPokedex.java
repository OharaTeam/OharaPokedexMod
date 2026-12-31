package com.caeta.oharapokedex;

import com.caeta.oharapokedex.block.ModBlocks;
import com.caeta.oharapokedex.broker.RabbitMQService;
import com.caeta.oharapokedex.item.ModItems;
import com.caeta.oharapokedex.listeners.BatalhaListeners;
import com.caeta.oharapokedex.listeners.PokemonCaptureListeners;
import com.caeta.oharapokedex.listeners.PokemonSpawnListeners;
import com.mojang.logging.LogUtils;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.server.ServerStartingEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import org.slf4j.Logger;

@Mod(OharaPokedex.MODID)
public class OharaPokedex {
    public static final String MODID = "oharapokedex";
    public static final Logger LOGGER = LogUtils.getLogger();

    private final RabbitMQService rabbitMQService = new RabbitMQService();

    public OharaPokedex(IEventBus modEventBus, ModContainer modContainer) {
        ModBlocks.register(modEventBus);
        ModItems.register(modEventBus);

        NeoForge.EVENT_BUS.register(this);
        modContainer.registerConfig(ModConfig.Type.COMMON, Config.SPEC);

        BatalhaListeners.register(rabbitMQService);
        PokemonCaptureListeners.register(rabbitMQService);
        PokemonSpawnListeners.register(rabbitMQService);
    }

    @SubscribeEvent
    public void onServerStarting(ServerStartingEvent event) {
        rabbitMQService.connect();
    }

    @SubscribeEvent
    public void onServerStopping(ServerStoppingEvent event) {
        rabbitMQService.close();
    }
}
