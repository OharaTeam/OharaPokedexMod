package com.caeta.oharapokedex.listeners;

import com.caeta.oharapokedex.Config;
import com.caeta.oharapokedex.OharaPokedex;
import com.caeta.oharapokedex.broker.EventEnvelope;
import com.caeta.oharapokedex.broker.RabbitMQService;
import com.cobblemon.mod.common.api.Priority;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.events.pokemon.PokemonCapturedEvent;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.function.Consumer;

/**
 * Registra os ouvintes de eventos do Cobblemon e encaminha para o broker.
 */
public final class CobblemonListeners {
    private static final String EVENT_POKEMON_CAPTURED = "pokemon.captured";

    private CobblemonListeners() {
    }

    public static void register(RabbitMQService rabbitMQService) {
        CobblemonEvents.POKEMON_CAPTURED.subscribe(
                Priority.NORMAL,
                (Consumer<PokemonCapturedEvent>) event -> onPokemonCaptured(event, rabbitMQService)
        );
    }

    private static void onPokemonCaptured(PokemonCapturedEvent event, RabbitMQService rabbitMQService) {
        String playerUuid = event.getPlayer().getUUID().toString();
        String pokemonName = event.getPokemon().getSpecies().getName();
        int pokemonLevel = event.getPokemon().getLevel();
        String pokebolaFull = event.getPokemon().getCaughtBall().item().toString();
        int colonIndex = pokebolaFull.indexOf(':');
        String pokebola = colonIndex >= 0 ? pokebolaFull.substring(colonIndex + 1) : pokebolaFull;
        String raridade = getRaridade(event);

        OharaPokedex.LOGGER.info(
                "{} capturou um {} {} level {} com a pokebola {}!",
                playerUuid, pokemonName, raridade, pokemonLevel, pokebola
        );

        JsonArray jsonTipos = new JsonArray();
        for (var tipo : event.getPokemon().getForm().getTypes()) {
            jsonTipos.add(tipo.getName());
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("pokemon", pokemonName);
        payload.addProperty("level", pokemonLevel);
        payload.addProperty("pokebola", pokebola);
        payload.addProperty("raridade", raridade);
        payload.add("tipo", jsonTipos);

        EventEnvelope envelope = EventEnvelope.of(
                EVENT_POKEMON_CAPTURED,
                Config.SERVER_ID.get(),
                playerUuid,
                payload
        );

        rabbitMQService.publish(EVENT_POKEMON_CAPTURED, envelope);
    }

    private static String getRaridade(PokemonCapturedEvent event) {
        boolean isShiny = event.getPokemon().getShiny();
        boolean isLegendary = event.getPokemon().isLegendary();
        boolean isMythical = event.getPokemon().isMythical();
        StringBuilder raridade = new StringBuilder();

        if (isShiny) {
            raridade.append("Shiny");
        }
        if (isLegendary) {
            raridade.append("Lendário");
        }
        if (isMythical) {
            raridade.append("Mítico");
        }

        if (raridade.isEmpty()) {
            return "selvagem";
        }
        return raridade.toString().trim();
    }
}
