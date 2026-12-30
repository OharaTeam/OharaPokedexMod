package com.caeta.oharapokedex.listeners;

import com.caeta.oharapokedex.Config;
import com.caeta.oharapokedex.OharaPokedex;
import com.caeta.oharapokedex.broker.EventEnvelope;
import com.caeta.oharapokedex.broker.RabbitMQService;
import com.cobblemon.mod.common.api.Priority;
import com.cobblemon.mod.common.api.battles.model.actor.ActorType;
import com.cobblemon.mod.common.api.battles.model.actor.BattleActor;
import com.cobblemon.mod.common.api.events.CobblemonEvents;
import com.cobblemon.mod.common.api.events.battles.BattleEndedEvent;
import com.cobblemon.mod.common.api.events.battles.BattleFledEvent;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;

/**
 * Registra os eventos de batalha e publica um resumo organizado no RabbitMQ.
 * <p>O resultado, participantes e itens vêm da API estruturada do Cobblemon.
 * O log da batalha é usado somente para enriquecer nocautes com golpe e turno.</p>
 */
public final class BatalhaListeners {
    private static final String EVENT_BATTLE_ENDED = "battle.ended";

    /** Guarda quem fugiu até o evento de encerramento da mesma batalha acontecer. */
    private static final Map<UUID, UUID> JOGADOR_QUE_FUGIU_POR_BATALHA = new HashMap<>();

    private BatalhaListeners() {
    }

    public static void register(RabbitMQService rabbitMQService) {
        CobblemonEvents.BATTLE_FLED.subscribe(
                Priority.NORMAL,
                (Consumer<BattleFledEvent>) BatalhaListeners::registrarFuga
        );

        CobblemonEvents.BATTLE_ENDED.subscribe(
                Priority.NORMAL,
                (Consumer<BattleEndedEvent>) event -> onBattleEnded(event, rabbitMQService)
        );
    }

    private static void registrarFuga(BattleFledEvent event) {
        JOGADOR_QUE_FUGIU_POR_BATALHA.put(
                event.getBattle().getBattleId(),
                event.getPlayer().getUuid()
        );
    }

    private static void onBattleEnded(BattleEndedEvent event, RabbitMQService rabbitMQService) {
        var battle = event.getBattle();
        UUID jogadorQueFugiu = JOGADOR_QUE_FUGIU_POR_BATALHA.remove(battle.getBattleId());

        List<BattleActor> atores = new ArrayList<>();
        battle.getActors().forEach(atores::add);

        List<String> jogadoresParticipantes = atores.stream()
                .filter(ator -> ator.getType() == ActorType.PLAYER)
                .map(ator -> ator.getUuid().toString())
                .toList();

        // Não há uma pessoa a quem atribuir uma batalha só de NPCs/selvagens.
        if (jogadoresParticipantes.isEmpty()) {
            return;
        }

        JsonObject payload = new JsonObject();
        payload.addProperty("id_batalha", battle.getBattleId().toString());
        payload.addProperty("tipo_batalha", obterTipoBatalha(event));
        payload.addProperty("resultado", event.getResult().name().toLowerCase(Locale.ROOT));
        payload.addProperty("duracao_segundos", battle.getTime());
        payload.addProperty("turnos", battle.getTurn());

        // NOVA ESTRUTURA: Organizar por equipes
        payload.add("equipes", criarEstruturaEquipes(atores, battle.getWinners(), battle.getLosers()));

        // Manter informações legadas para compatibilidade (opcional, pode remover depois)
        payload.add("jogadores_participantes", paraJsonArray(jogadoresParticipantes));
        payload.add("vencedores", jogadoresDosAtores(battle.getWinners()));
        payload.add("perdedores", jogadoresDosAtores(battle.getLosers()));

        // Informações adicionais
        payload.add("itens_usados", criarItensUsados(atores));
        payload.add("nocautes", extrairNocautes(battle.getBattleLog()));

        if (event.getForfeitedBy() != null) {
            payload.add("desistente", criarResumoAtor(event.getForfeitedBy()));
        }

        if (jogadorQueFugiu != null) {
            payload.addProperty("jogador_que_fugiu_uuid", jogadorQueFugiu.toString());
        }

        // O envelope tem um UUID singular por compatibilidade com os demais eventos.
        EventEnvelope envelope = EventEnvelope.of(
                EVENT_BATTLE_ENDED,
                Config.SERVER_ID.get(),
                jogadoresParticipantes.getFirst(),
                payload
        );

        rabbitMQService.publish(EVENT_BATTLE_ENDED, envelope);

        OharaPokedex.LOGGER.info(
                "Batalha {} encerrada: {} jogador(es), resultado {}, {} turno(s).",
                battle.getBattleId(), jogadoresParticipantes.size(), event.getResult(), battle.getTurn()
        );
    }

    /**
     * Cria a estrutura organizada por equipes (jogador vs oponente)
     */
    private static JsonObject criarEstruturaEquipes(
            List<BattleActor> atores,
            Iterable<BattleActor> vencedores,
            Iterable<BattleActor> perdedores
    ) {
        JsonObject equipes = new JsonObject();

        // Separar atores por tipo
        List<BattleActor> atoresJogador = new ArrayList<>();
        List<BattleActor> atoresOponente = new ArrayList<>();

        for (BattleActor ator : atores) {
            if (ator.getType() == ActorType.PLAYER) {
                atoresJogador.add(ator);
            } else {
                atoresOponente.add(ator);
            }
        }

        // Equipe do jogador
        JsonObject equipeJogador = new JsonObject();
        if (!atoresJogador.isEmpty()) {
            BattleActor jogadorAtor = atoresJogador.getFirst();
            equipeJogador.addProperty("uuid", jogadorAtor.getUuid().toString());
            equipeJogador.addProperty("tipo", "jogador");
            equipeJogador.add("pokemons", criarPokemonsDetalhados(jogadorAtor, 1));
        }
        equipes.add("jogador", equipeJogador);

        // Equipe do oponente (pode ser selvagem, NPC ou outro jogador em PvP)
        JsonObject equipeOponente = new JsonObject();
        if (!atoresOponente.isEmpty()) {
            BattleActor oponenteAtor = atoresOponente.getFirst();
            String tipoOponente = traduzirTipoAtor(oponenteAtor.getType());

            if (oponenteAtor.getType() == ActorType.PLAYER) {
                // PvP
                equipeOponente.addProperty("uuid", oponenteAtor.getUuid().toString());
                equipeOponente.addProperty("tipo", "jogador");
            } else {
                equipeOponente.addProperty("tipo", tipoOponente);
            }

            equipeOponente.add("pokemons", criarPokemonsDetalhados(oponenteAtor, 2));
        }
        equipes.add("oponente", equipeOponente);

        return equipes;
    }

    /**
     * Cria array de pokémons com informações detalhadas
     */
    private static JsonArray criarPokemonsDetalhados(BattleActor ator, int ladoEquipe) {
        JsonArray pokemons = new JsonArray();
        int posicao = 1;

        for (var pokemonBatalha : ator.getPokemonList()) {
            var pokemon = pokemonBatalha.getEffectedPokemon();

            JsonObject resumo = new JsonObject();
            resumo.addProperty("uuid", pokemonBatalha.getUuid().toString());
            resumo.addProperty("especie", pokemon.getSpecies().getName());
            resumo.addProperty("nivel", pokemon.getLevel());
            resumo.addProperty("posicao", posicao++);
            resumo.addProperty("derrotado", pokemonBatalha.getFaintedAt() != null);

            // Adicionar lado da equipe (1 = jogador, 2 = oponente)
            resumo.addProperty("lado_equipe", ladoEquipe);

            pokemons.add(resumo);
        }

        return pokemons;
    }

    private static String obterTipoBatalha(BattleEndedEvent event) {
        if (event.isPvP()) return "jogador_vs_jogador";
        if (event.isPvW()) return "jogador_vs_selvagem";
        if (event.isPvN()) return "jogador_vs_npc";
        return "outro";
    }

    private static JsonObject criarResumoAtor(BattleActor ator) {
        JsonObject resumo = new JsonObject();
        resumo.addProperty("tipo", traduzirTipoAtor(ator.getType()));
        resumo.addProperty("ator_uuid", ator.getUuid().toString());

        if (ator.getType() == ActorType.PLAYER) {
            resumo.addProperty("jogador_uuid", ator.getUuid().toString());
        }

        return resumo;
    }

    private static JsonArray criarItensUsados(List<BattleActor> atores) {
        JsonArray itensUsados = new JsonArray();

        for (BattleActor ator : atores) {
            for (var item : ator.getItemsUsed()) {
                JsonObject resumo = new JsonObject();
                resumo.addProperty("item", item.getItemName());
                resumo.addProperty("ator_uuid", ator.getUuid().toString());

                if (ator.getType() == ActorType.PLAYER) {
                    resumo.addProperty("jogador_uuid", ator.getUuid().toString());
                }

                itensUsados.add(resumo);
            }
        }

        return itensUsados;
    }

    /**
     * Lê apenas as linhas do protocolo necessárias para associar um faint ao último golpe.
     */
    private static JsonArray extrairNocautes(List<String> logDaBatalha) {
        JsonArray nocautes = new JsonArray();
        String ultimoPokemonAtacante = null;
        String ultimoGolpe = null;
        int turnoAtual = 0;

        for (String entrada : logDaBatalha) {
            for (String linha : entrada.split("\\R")) {
                if (linha.startsWith("|turn|")) {
                    turnoAtual = inteiroOuZero(linha.substring("|turn|".length()));
                } else if (linha.startsWith("|move|")) {
                    String[] partes = linha.split("\\|", -1);
                    if (partes.length >= 4) {
                        ultimoPokemonAtacante = extrairUuidDoIdentificador(partes[2]);
                        ultimoGolpe = partes[3];
                    }
                } else if (linha.startsWith("|faint|")) {
                    JsonObject nocaute = new JsonObject();
                    nocaute.addProperty("pokemon_derrotado_uuid", extrairUuidDoIdentificador(linha.substring("|faint|".length())));
                    nocaute.addProperty("turno", turnoAtual);

                    if (ultimoPokemonAtacante != null) {
                        nocaute.addProperty("pokemon_atacante_uuid", ultimoPokemonAtacante);
                    }

                    if (ultimoGolpe != null) {
                        nocaute.addProperty("golpe", ultimoGolpe);
                    }

                    nocautes.add(nocaute);
                }
            }
        }

        return nocautes;
    }

    private static String extrairUuidDoIdentificador(String identificador) {
        int separador = identificador.indexOf(":");
        return separador >= 0 ? identificador.substring(separador + 1).trim() : identificador;
    }

    private static int inteiroOuZero(String valor) {
        try {
            return Integer.parseInt(valor.trim());
        } catch (NumberFormatException ignored) {
            return 0;
        }
    }

    private static JsonArray jogadoresDosAtores(Iterable<BattleActor> atores) {
        JsonArray jogadores = new JsonArray();

        for (BattleActor ator : atores) {
            if (ator.getType() == ActorType.PLAYER) {
                jogadores.add(ator.getUuid().toString());
            }
        }

        return jogadores;
    }

    private static JsonArray paraJsonArray(List<String> valores) {
        JsonArray json = new JsonArray();
        valores.forEach(json::add);
        return json;
    }

    private static String traduzirTipoAtor(ActorType tipo) {
        return switch (tipo) {
            case PLAYER -> "jogador";
            case WILD -> "pokemon_selvagem";
            case NPC -> "npc";
        };
    }
}