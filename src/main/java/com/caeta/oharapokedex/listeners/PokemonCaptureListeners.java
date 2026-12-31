package com.caeta.oharapokedex.listeners;

import com.caeta.oharapokedex.Config;
import com.caeta.oharapokedex.OharaPokedex;
import com.caeta.oharapokedex.broker.EventEnvelope;
import com.caeta.oharapokedex.broker.RabbitMQService;
import com.cobblemon.mod.common.api.Priority;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.events.pokemon.PokemonCapturedEvent;
import com.cobblemon.mod.common.pokemon.Pokemon;
import com.google.gson.JsonObject;

import java.util.function.Consumer;

/**
 * Registra o ouvinte de eventos de captura do Cobblemon e encaminha para o broker.
 */
public final class PokemonCaptureListeners {
    private static final String EVENT_POKEMON_CAPTURED = "pokemon.captured";

    private PokemonCaptureListeners() {
    }

    public static void register(RabbitMQService rabbitMQService) {
        CobblemonEvents.POKEMON_CAPTURED.subscribe(
                Priority.NORMAL,
                (Consumer<PokemonCapturedEvent>) event -> onPokemonCaptured(event, rabbitMQService)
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
        String raridade = PokemonEventUtils.getRaridade(pokemon);

        OharaPokedex.LOGGER.info(
                "{} capturou um {} {} level {} com a pokebola {}!",
                playerUuid, pokemonName, raridade, pokemonLevel, pokebola
        );

        JsonObject payload = new JsonObject();
        payload.addProperty("pokemon", pokemonName);
        payload.addProperty("level", pokemonLevel);
        payload.addProperty("pokebola", pokebola);
        payload.addProperty("raridade", raridade);
        payload.add("tipo", PokemonEventUtils.extractTypes(pokemon));

        EventEnvelope envelope = EventEnvelope.of(
                EVENT_POKEMON_CAPTURED,
                Config.SERVER_ID.get(),
                playerUuid,
                payload
        );

        rabbitMQService.publish(EVENT_POKEMON_CAPTURED, envelope);
    }
}
