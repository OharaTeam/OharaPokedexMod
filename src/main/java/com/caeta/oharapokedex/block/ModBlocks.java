package com.caeta.oharapokedex.block;

import com.caeta.oharapokedex.OharaPokedex;
import net.minecraft.world.level.block.Block;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.registries.DeferredBlock;
import net.neoforged.neoforge.registries.DeferredRegister;

import java.util.function.Supplier;

public class ModBlocks {
    // Blocos do mod
    // Cria um Deferred para segurar blocos que vão ser nomeados com o identificador "oharapokedex"
    public static final DeferredRegister.Blocks BLOCKS = DeferredRegister.createBlocks(OharaPokedex.MODID);

    private static <T extends Block> void registerBlockItem(String name, DeferredBlock<T> block) {

    }

    public static void register(IEventBus eventBus) {
        BLOCKS.register(eventBus);
    }
}
