package com.gatemarshal.claude;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.Map;

import com.sun.net.httpserver.HttpServer;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** A local stand-in for POST /v1/messages that streams queued replies and records each request. */
class FakeClaudeApi implements AutoCloseable {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    private final HttpServer server;
    private final Deque<String[]> replies = new ArrayDeque<>();
    final List<JsonNode> requests = new ArrayList<>();
    final List<Map<String, List<String>>> headers = new ArrayList<>();

    FakeClaudeApi() throws IOException {
        server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
        server.createContext("/v1/messages", exchange -> {
            byte[] body = exchange.getRequestBody().readAllBytes();
            synchronized (this) {
                requests.add(JSON.readTree(body));
                headers.add(Map.copyOf(exchange.getRequestHeaders()));
            }
            String[] reply = replies.isEmpty() ? new String[] {"end_turn", "{}"} : replies.poll();
            if (reply[0].startsWith("http:")) {
                byte[] error = ("{\"type\":\"error\",\"error\":{\"type\":\"invalid_request_error\",\"message\":\"" + reply[1] + "\"}}")
                        .getBytes(StandardCharsets.UTF_8);
                exchange.getResponseHeaders().add("Content-Type", "application/json");
                exchange.sendResponseHeaders(Integer.parseInt(reply[0].substring(5)), error.length);
                exchange.getResponseBody().write(error);
                exchange.close();
                return;
            }
            exchange.getResponseHeaders().add("Content-Type", "text/event-stream");
            exchange.sendResponseHeaders(200, 0);
            try (OutputStream out = exchange.getResponseBody()) {
                out.write(stream(reply[0], reply[1]).getBytes(StandardCharsets.UTF_8));
            }
        });
        server.start();
    }

    String baseUrl() {
        return "http://127.0.0.1:" + server.getAddress().getPort();
    }

    /** Queue a streamed reply with this stop reason and text. */
    FakeClaudeApi reply(String stopReason, String text) {
        replies.add(new String[] {stopReason, text});
        return this;
    }

    FakeClaudeApi error(int status, String message) {
        replies.add(new String[] {"http:" + status, message});
        return this;
    }

    private static String stream(String stopReason, String text) {
        String quoted = JSON.writeValueAsString(text);
        return event("message_start", "{\"type\":\"message_start\",\"message\":{\"id\":\"msg_test\",\"type\":\"message\","
                + "\"role\":\"assistant\",\"model\":\"claude-opus-5-6\",\"content\":[],\"stop_reason\":null,\"stop_sequence\":null,"
                + "\"usage\":{\"input_tokens\":1200,\"output_tokens\":1,\"cache_read_input_tokens\":3000,\"cache_creation_input_tokens\":0}}}")
                + event("content_block_start", "{\"type\":\"content_block_start\",\"index\":0,\"content_block\":{\"type\":\"thinking\",\"thinking\":\"\",\"signature\":\"\"}}")
                + event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":0}")
                + event("content_block_start", "{\"type\":\"content_block_start\",\"index\":1,\"content_block\":{\"type\":\"text\",\"text\":\"\"}}")
                + event("content_block_delta", "{\"type\":\"content_block_delta\",\"index\":1,\"delta\":{\"type\":\"text_delta\",\"text\":" + quoted + "}}")
                + event("content_block_stop", "{\"type\":\"content_block_stop\",\"index\":1}")
                + event("message_delta", "{\"type\":\"message_delta\",\"delta\":{\"stop_reason\":\"" + stopReason
                        + "\",\"stop_sequence\":null},\"usage\":{\"output_tokens\":850}}")
                + event("message_stop", "{\"type\":\"message_stop\"}");
    }

    private static String event(String name, String data) {
        return "event: " + name + "\ndata: " + data + "\n\n";
    }

    @Override
    public void close() {
        server.stop(0);
    }
}
