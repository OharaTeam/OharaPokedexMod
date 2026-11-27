package com.caeta.oharapokedex.broker;

import com.caeta.oharapokedex.Config;
import com.caeta.oharapokedex.OharaPokedex;
import com.rabbitmq.client.AMQP;
import com.rabbitmq.client.BuiltinExchangeType;
import com.rabbitmq.client.Channel;
import com.rabbitmq.client.Connection;
import com.rabbitmq.client.ConnectionFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Gerencia a conexão persistente com o RabbitMQ e publica eventos de forma assíncrona.
 */
public class RabbitMQService {
    private static final int CONNECTION_TIMEOUT_MS = 5000;
    private static final int RECOVERY_INTERVAL_MS = 5000;

    private ExecutorService publisherExecutor;
    private Connection connection;
    private Channel channel;
    private String exchangeName;

    public synchronized void connect() {
        if (!Config.RABBITMQ_ENABLED.get()) {
            OharaPokedex.LOGGER.info("Integração com RabbitMQ está desabilitada na configuração.");
            return;
        }

        if (publisherExecutor == null || publisherExecutor.isShutdown()) {
            publisherExecutor = Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "OharaPokedex-RabbitMQ");
                thread.setDaemon(true);
                return thread;
            });
        }

        openConnection();
    }

    private synchronized boolean openConnection() {
        if (channel != null && channel.isOpen() && connection != null && connection.isOpen()) {
            return true;
        }

        closeQuietly();

        String host = Config.RABBITMQ_HOST.get();
        int port = Config.RABBITMQ_PORT.get();
        String virtualHost = Config.RABBITMQ_VIRTUAL_HOST.get();
        this.exchangeName = Config.RABBITMQ_EXCHANGE.get();

        ConnectionFactory factory = new ConnectionFactory();
        factory.setHost(host);
        factory.setPort(port);
        factory.setUsername(Config.RABBITMQ_USERNAME.get());
        factory.setPassword(Config.RABBITMQ_PASSWORD.get());
        factory.setVirtualHost(virtualHost);
        factory.setConnectionTimeout(CONNECTION_TIMEOUT_MS);
        factory.setAutomaticRecoveryEnabled(true);
        factory.setNetworkRecoveryInterval(RECOVERY_INTERVAL_MS);

        try {
            connection = factory.newConnection("OharaPokedex");
            channel = connection.createChannel();
            channel.exchangeDeclare(exchangeName, BuiltinExchangeType.TOPIC, true);
            OharaPokedex.LOGGER.info(
                    "Conectado ao RabbitMQ em {}:{} (vhost: '{}', exchange: '{}').",
                    host, port, virtualHost, exchangeName
            );
            return true;
        } catch (IOException | TimeoutException e) {
            OharaPokedex.LOGGER.error(
                    "Falha ao conectar no RabbitMQ em {}:{} (vhost: '{}'): {}",
                    host, port, virtualHost, e.getMessage()
            );
            closeQuietly();
            return false;
        }
    }

    public void publish(String routingKey, EventEnvelope envelope) {
        if (!Config.RABBITMQ_ENABLED.get()) {
            return;
        }

        ExecutorService executor = this.publisherExecutor;
        if (executor == null || executor.isShutdown()) {
            OharaPokedex.LOGGER.warn(
                    "Serviço RabbitMQ não inicializado; evento '{}' descartado.",
                    routingKey
            );
            return;
        }

        String jsonBody = envelope.toJsonString();
        executor.execute(() -> sendMessage(routingKey, jsonBody));
    }

    private synchronized void sendMessage(String routingKey, String jsonBody) {
        if ((channel == null || !channel.isOpen()) && !openConnection()) {
            OharaPokedex.LOGGER.warn(
                    "Sem conexão ativa com o RabbitMQ; evento '{}' não foi publicado.",
                    routingKey
            );
            return;
        }

        try {
            AMQP.BasicProperties props = new AMQP.BasicProperties.Builder()
                    .contentType("application/json")
                    .contentEncoding(StandardCharsets.UTF_8.name())
                    .deliveryMode(2)
                    .build();

            channel.basicPublish(exchangeName, routingKey, props, jsonBody.getBytes(StandardCharsets.UTF_8));
            OharaPokedex.LOGGER.debug("Evento '{}' publicado na exchange '{}': {}", routingKey, exchangeName, jsonBody);
        } catch (IOException e) {
            OharaPokedex.LOGGER.error(
                    "Erro ao publicar evento '{}' no RabbitMQ: {}",
                    routingKey, e.getMessage()
            );
        }
    }

    public synchronized void close() {
        if (publisherExecutor != null && !publisherExecutor.isShutdown()) {
            publisherExecutor.shutdown();
            try {
                if (!publisherExecutor.awaitTermination(3, TimeUnit.SECONDS)) {
                    publisherExecutor.shutdownNow();
                }
            } catch (InterruptedException e) {
                publisherExecutor.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }

        closeQuietly();
        OharaPokedex.LOGGER.info("Conexão com RabbitMQ encerrada.");
    }

    private void closeQuietly() {
        if (channel != null) {
            try {
                if (channel.isOpen()) {
                    channel.close();
                }
            } catch (IOException | TimeoutException e) {
                OharaPokedex.LOGGER.warn("Erro ao fechar canal do RabbitMQ: {}", e.getMessage());
            } finally {
                channel = null;
            }
        }

        if (connection != null) {
            try {
                if (connection.isOpen()) {
                    connection.close();
                }
            } catch (IOException e) {
                OharaPokedex.LOGGER.warn("Erro ao fechar conexão do RabbitMQ: {}", e.getMessage());
            } finally {
                connection = null;
            }
        }
    }
}
