package com.caeta.oharapokedex.listeners;

import com.caeta.oharapokedex.Config;
import com.caeta.oharapokedex.OharaPokedex;
import com.caeta.oharapokedex.broker.EventEnvelope;
import com.caeta.oharapokedex.broker.RabbitMQService;
import com.cobblemon.mod.common.api.Priority;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.events.entity.SpawnEvent;
import com.cobblemon.mod.common.api.events.pokemon.PokemonCapturedEvent;
import com.cobblemon.mod.common.api.spawning.position.SpawnablePosition;
import com.cobblemon.mod.common.entity.pokemon.PokemonEntity;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Registra os ouvintes de eventos do Cobblemon/NeoForge e encaminha para o broker.
 */
public final class CobblemonListeners {
    private static final String EVENT_POKEMON_CAPTURED = "pokemon.captured";
    private static final String EVENT_LEGENDARY_SPAWNED = "pokemon.legendary_spawned";
    private static final String NBT_LEGENDARY_NOTIFIED = "ohara_legendary_notified";
    private static final double NEARBY_PLAYER_SEARCH_RADIUS = 128.0;
    private static final long PENDING_CONTEXT_TTL_MS = 30_000L;
    private static final int MAX_TRACKED_NOTIFIED_UUIDS = 1024;

    private static final Map<UUID, PendingSpawnContext> PENDING_SPAWN_CONTEXT = new ConcurrentHashMap<>();
    private static final Set<UUID> NOTIFIED_POKEMON_UUIDS = Collections.newSetFromMap(
            Collections.synchronizedMap(new LinkedHashMap<>(128, 0.75f, true) {
                @Override
                protected boolean removeEldestEntry(Map.Entry<UUID, Boolean> eldest) {
                    return size() > MAX_TRACKED_NOTIFIED_UUIDS;
                }
            })
    );

    private record PendingSpawnContext(String playerUuid, String playerName, ResourceLocation biomeId, long createdAtMs) {
    }

    private CobblemonListeners() {
    }

    public static void register(RabbitMQService rabbitMQService) {
        CobblemonEvents.POKEMON_CAPTURED.subscribe(
                Priority.NORMAL,
                (Consumer<PokemonCapturedEvent>) event -> onPokemonCaptured(event, rabbitMQService)
        );
        CobblemonEvents.POKEMON_ENTITY_SPAWN.subscribe(
                Priority.LOWEST,
                (Consumer<SpawnEvent<PokemonEntity>>) CobblemonListeners::onCobblemonSpawnerSpawn
        );
        NeoForge.EVENT_BUS.addListener(
                EventPriority.LOWEST,
                EntityJoinLevelEvent.class,
                event -> onEntityJoinLevel(event, rabbitMQService)
        );
    }

    private static void onPokemonCaptured(PokemonCapturedEvent event, RabbitMQService rabbitMQService) {
        Pokemon pokemon = event.getPokemon();
        String playerUuid = event.getPlayer().getUUID().toString();
        String pokemonName = pokemon.getSpecies().getName();
        int pokemonLevel = pokemon.getLevel();
        String pokebolaFull = pokemon.getCaughtBall().item().toString();
        int colonIndex = pokebolaFull.indexOf(':');
        String pokebola = colonIndex >= 0 ? pokebolaFull.substring(colonIndex + 1) : pokebolaFull;
        String raridade = getRaridade(pokemon);

        OharaPokedex.LOGGER.info(
                "{} capturou um {} {} level {} com a pokebola {}!",
                playerUuid, pokemonName, raridade, pokemonLevel, pokebola
        );

        JsonObject payload = new JsonObject();
        payload.addProperty("pokemon", pokemonName);
        payload.addProperty("level", pokemonLevel);
        payload.addProperty("pokebola", pokebola);
        payload.addProperty("raridade", raridade);
        payload.add("tipo", extractTypes(pokemon));

        EventEnvelope envelope = EventEnvelope.of(
                EVENT_POKEMON_CAPTURED,
                Config.SERVER_ID.get(),
                playerUuid,
                payload
        );

        rabbitMQService.publish(EVENT_POKEMON_CAPTURED, envelope);
    }

    /**
     * Captura o contexto rico do spawner do Cobblemon (player causador e bioma) antes de a entidade entrar no mundo.
     */
    private static void onCobblemonSpawnerSpawn(SpawnEvent<PokemonEntity> event) {
        if (event.isCanceled() || !Config.NOTIFY_LEGENDARY_SPAWN.get()) {
            return;
        }

        Pokemon pokemon = event.getEntity().getPokemon();
        if (!isEligibleLegendarySpawn(pokemon)) {
            return;
        }

        SpawnablePosition spawnPosition = event.getSpawnablePosition();
        String nearbyPlayerUuid = null;
        String nearbyPlayerName = null;
        if (spawnPosition.getCause().getEntity() instanceof ServerPlayer player) {
            nearbyPlayerUuid = player.getUUID().toString();
            nearbyPlayerName = player.getGameProfile().getName();
        }

        cleanupExpiredContexts();
        PENDING_SPAWN_CONTEXT.put(
                pokemon.getUuid(),
                new PendingSpawnContext(nearbyPlayerUuid, nearbyPlayerName, spawnPosition.getBiomeName(), System.currentTimeMillis())
        );
    }

    /**
     * Escuta a entrada efetiva de qualquer PokemonEntity no ServerLevel.
     * Garante compatibilidade com o spawner nativo, datapacks, /pokespawn e mods de terceiros.
     */
    private static void onEntityJoinLevel(EntityJoinLevelEvent event, RabbitMQService rabbitMQService) {
        if (event.isCanceled() || event.loadedFromDisk()) {
            return;
        }
        if (!(event.getLevel() instanceof ServerLevel serverLevel)) {
            return;
        }
        if (!(event.getEntity() instanceof PokemonEntity pokemonEntity)) {
            return;
        }
        if (!Config.NOTIFY_LEGENDARY_SPAWN.get()) {
            return;
        }

        Pokemon pokemon = pokemonEntity.getPokemon();
        if (!isEligibleWildEntity(pokemonEntity, pokemon) || !isEligibleLegendarySpawn(pokemon)) {
            return;
        }

        CompoundTag persistentData = pokemon.getPersistentData();
        if (persistentData.getBoolean(NBT_LEGENDARY_NOTIFIED) || !NOTIFIED_POKEMON_UUIDS.add(pokemon.getUuid())) {
            PENDING_SPAWN_CONTEXT.remove(pokemon.getUuid());
            return;
        }
        persistentData.putBoolean(NBT_LEGENDARY_NOTIFIED, true);

        PendingSpawnContext context = PENDING_SPAWN_CONTEXT.remove(pokemon.getUuid());
        BlockPos pos = pokemonEntity.blockPosition();
        ResourceLocation dimensionId = serverLevel.dimension().location();
        ResourceLocation biomeId = resolveBiomeId(serverLevel, pos, context);

        String nearbyPlayerUuid = context != null ? context.playerUuid() : null;
        String nearbyPlayerName = context != null ? context.playerName() : null;
        if (nearbyPlayerUuid == null) {
            Player nearestPlayer = serverLevel.getNearestPlayer(pokemonEntity, NEARBY_PLAYER_SEARCH_RADIUS);
            if (nearestPlayer instanceof ServerPlayer serverPlayer) {
                nearbyPlayerUuid = serverPlayer.getUUID().toString();
                nearbyPlayerName = serverPlayer.getGameProfile().getName();
            }
        }

        String displayName = pokemon.getSpecies().getTranslatedName().getString();
        String raridade = getRaridade(pokemon);
        String dimensionName = formatDimensionName(dimensionId);
        String biomeName = formatResourceName(biomeId.getPath());
        String coordinates = String.format("X: %d, Y: %d, Z: %d", pos.getX(), pos.getY(), pos.getZ());

        OharaPokedex.LOGGER.info(
                "{} ({}) spawnou em {} [{}] ({})!",
                displayName, raridade, dimensionName, biomeName, coordinates
        );

        JsonObject location = new JsonObject();
        location.addProperty("dimension", dimensionId.toString());
        location.addProperty("dimensionName", dimensionName);
        location.addProperty("biome", biomeId.toString());
        location.addProperty("biomeName", biomeName);
        location.addProperty("x", pos.getX());
        location.addProperty("y", pos.getY());
        location.addProperty("z", pos.getZ());
        location.addProperty("coordinates", coordinates);

        JsonObject payload = new JsonObject();
        payload.addProperty("pokemon", pokemon.getSpecies().getName());
        payload.addProperty("displayName", displayName);
        payload.addProperty("speciesId", pokemon.getSpecies().getResourceIdentifier().toString());
        payload.addProperty("form", pokemon.getForm().getName());
        payload.addProperty("level", pokemon.getLevel());
        payload.addProperty("shiny", pokemon.getShiny());
        payload.addProperty("legendary", pokemon.isLegendary());
        payload.addProperty("mythical", pokemon.isMythical());
        payload.addProperty("rarity", raridade);
        payload.add("types", extractTypes(pokemon));
        payload.add("location", location);
        if (nearbyPlayerName != null) {
            payload.addProperty("nearbyPlayer", nearbyPlayerName);
        }

        EventEnvelope envelope = EventEnvelope.of(
                EVENT_LEGENDARY_SPAWNED,
                Config.SERVER_ID.get(),
                nearbyPlayerUuid,
                payload
        );

        rabbitMQService.publish(Config.LEGENDARY_SPAWN_ROUTING_KEY.get(), envelope);
    }

    private static boolean isEligibleWildEntity(PokemonEntity pokemonEntity, Pokemon pokemon) {
        return pokemon.isWild()
                && !pokemon.isPlayerOwned()
                && !pokemon.isNPCOwned()
                && !pokemon.isBattleClone()
                && pokemonEntity.getOwnerUUID() == null
                && !pokemonEntity.isBattling();
    }

    private static boolean isEligibleLegendarySpawn(Pokemon pokemon) {
        return pokemon.isLegendary() || (Config.INCLUDE_MYTHICAL_SPAWNS.get() && pokemon.isMythical());
    }

    private static ResourceLocation resolveBiomeId(
            ServerLevel serverLevel,
            BlockPos pos,
            PendingSpawnContext context
    ) {
        if (context != null && context.biomeId() != null) {
            return context.biomeId();
        }
        return serverLevel.getBiome(pos)
                .unwrapKey()
                .map(ResourceKey::location)
                .orElseGet(() -> ResourceLocation.withDefaultNamespace("unknown"));
    }

    private static void cleanupExpiredContexts() {
        long now = System.currentTimeMillis();
        PENDING_SPAWN_CONTEXT.entrySet().removeIf(entry -> now - entry.getValue().createdAtMs() > PENDING_CONTEXT_TTL_MS);
    }

    private static JsonArray extractTypes(Pokemon pokemon) {
        JsonArray jsonTypes = new JsonArray();
        for (var tipo : pokemon.getForm().getTypes()) {
            jsonTypes.add(tipo.getName());
        }
        return jsonTypes;
    }

    private static String getRaridade(Pokemon pokemon) {
        boolean isShiny = pokemon.getShiny();
        boolean isLegendary = pokemon.isLegendary();
        boolean isMythical = pokemon.isMythical();
        StringBuilder raridade = new StringBuilder();

        if (isShiny) {
            raridade.append("Shiny ");
        }
        if (isLegendary) {
            raridade.append("Lendário ");
        }
        if (isMythical) {
            raridade.append("Mítico ");
        }

        if (raridade.isEmpty()) {
            return "selvagem";
        }
        return raridade.toString().trim();
    }

    private static String formatDimensionName(ResourceLocation dimensionId) {
        return switch (dimensionId.toString()) {
            case "minecraft:overworld" -> "Overworld";
            case "minecraft:the_nether" -> "Nether";
            case "minecraft:the_end" -> "The End";
            default -> formatResourceName(dimensionId.getPath());
        };
    }

    private static String formatResourceName(String path) {
        String normalized = path.replace('/', ' ').replace('_', ' ').replace('-', ' ').trim();
        if (normalized.isEmpty()) {
            return path;
        }
        String[] words = normalized.split("\\s+");
        StringBuilder result = new StringBuilder();
        for (String word : words) {
            if (word.isEmpty()) {
                continue;
            }
            if (!result.isEmpty()) {
                result.append(' ');
            }
            result.append(Character.toUpperCase(word.charAt(0)));
            if (word.length() > 1) {
                result.append(word.substring(1).toLowerCase(Locale.ROOT));
            }
        }
        return result.toString();
    }
}
