package com.caeta.oharapokedex;

import net.neoforged.neoforge.common.ModConfigSpec;

public class Config {
    private static final ModConfigSpec.Builder BUILDER = new ModConfigSpec.Builder();

    static {
        BUILDER.push("rabbitmq");
    }

    public static final ModConfigSpec.BooleanValue RABBITMQ_ENABLED = BUILDER
            .comment("Habilita ou desabilita a integracao com o RabbitMQ")
            .define("enabled", true);

    public static final ModConfigSpec.ConfigValue<String> RABBITMQ_HOST = BUILDER
            .comment("Host do servidor RabbitMQ")
            .define("host", "localhost");

    public static final ModConfigSpec.IntValue RABBITMQ_PORT = BUILDER
            .comment("Porta AMQP do servidor RabbitMQ")
            .defineInRange("port", 5672, 1, 65535);

    public static final ModConfigSpec.ConfigValue<String> RABBITMQ_USERNAME = BUILDER
            .comment("Usuario de autenticacao do RabbitMQ")
            .define("username", "guest");

    public static final ModConfigSpec.ConfigValue<String> RABBITMQ_PASSWORD = BUILDER
            .comment("Senha de autenticacao do RabbitMQ")
            .define("password", "guest");

    public static final ModConfigSpec.ConfigValue<String> RABBITMQ_VIRTUAL_HOST = BUILDER
            .comment("Virtual host do RabbitMQ")
            .define("virtualHost", "/");

    public static final ModConfigSpec.ConfigValue<String> RABBITMQ_EXCHANGE = BUILDER
            .comment("Nome da exchange (tipo topic) para publicacao dos eventos")
            .define("exchangeName", "ohara.events");

    static {
        BUILDER.pop();
        BUILDER.push("server");
    }

    public static final ModConfigSpec.ConfigValue<String> SERVER_ID = BUILDER
            .comment("Identificador unico deste servidor Minecraft nos eventos publicados")
            .define("serverId", "ohara-main");

    static {
        BUILDER.pop();
        BUILDER.push("events");
    }

    public static final ModConfigSpec.BooleanValue NOTIFY_LEGENDARY_SPAWN = BUILDER
            .comment("Publica evento no RabbitMQ quando um Pokemon lendario spawnar no mundo")
            .define("notifyLegendarySpawn", true);

    public static final ModConfigSpec.BooleanValue INCLUDE_MYTHICAL_SPAWNS = BUILDER
            .comment("Inclui Pokemon miticos nos eventos de spawn lendario")
            .define("includeMythicalInLegendarySpawn", true);

    public static final ModConfigSpec.ConfigValue<String> LEGENDARY_SPAWN_ROUTING_KEY = BUILDER
            .comment("Routing key usada no RabbitMQ para eventos de spawn lendario")
            .define("legendarySpawnRoutingKey", "spawn.notify");

    static {
        BUILDER.pop();
    }

    public static final ModConfigSpec SPEC = BUILDER.build();
}
