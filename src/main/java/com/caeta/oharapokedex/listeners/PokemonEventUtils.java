package com.caeta.oharapokedex.listeners;

import com.cobblemon.mod.common.pokemon.Pokemon;
import com.google.gson.JsonArray;

/**
 * Utilitários compartilhados para extração de metadados de Pokémon em listeners.
 */
final class PokemonEventUtils {
    private PokemonEventUtils() {
    }

    static JsonArray extractTypes(Pokemon pokemon) {
        JsonArray jsonTypes = new JsonArray();
        for (var tipo : pokemon.getForm().getTypes()) {
            jsonTypes.add(tipo.getName());
        }
        return jsonTypes;
    }

    static String getRaridade(Pokemon pokemon) {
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
}
