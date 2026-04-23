import com.sun.net.httpserver.Headers;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

public class Main {
    private static final int PORT = 8080;
    private static final Path PUBLIC_DIR = Path.of("public");

    private static final AtomicInteger ID_GENERATOR = new AtomicInteger(1);
    private static final CopyOnWriteArrayList<ScoreEntry> SCORES = new CopyOnWriteArrayList<>();

    public static void main(String[] args) throws IOException {
        seedData();

        HttpServer server = HttpServer.create(new InetSocketAddress(PORT), 0);
        server.createContext("/", new StaticFileHandler());
        server.createContext("/api/scores", new ScoreApiHandler());
        server.setExecutor(Executors.newCachedThreadPool());
        server.start();

        System.out.println("Game leaderboard running at: http://localhost:" + PORT);
    }

    private static void seedData() {
        SCORES.add(new ScoreEntry(ID_GENERATOR.getAndIncrement(), "Alice", "Tetris", 1200));
        SCORES.add(new ScoreEntry(ID_GENERATOR.getAndIncrement(), "Bob", "Snake", 890));
        SCORES.add(new ScoreEntry(ID_GENERATOR.getAndIncrement(), "Chris", "Pacman", 1560));
    }

    static class StaticFileHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String path = exchange.getRequestURI().getPath();
            if ("/".equals(path)) {
                path = "/index.html";
            }

            Path filePath = PUBLIC_DIR.resolve(path.substring(1)).normalize();
            if (!filePath.startsWith(PUBLIC_DIR) || !Files.exists(filePath) || Files.isDirectory(filePath)) {
                sendText(exchange, 404, "Not Found");
                return;
            }

            byte[] content = Files.readAllBytes(filePath);
            Headers headers = exchange.getResponseHeaders();
            headers.set("Content-Type", contentType(filePath.getFileName().toString()));
            exchange.sendResponseHeaders(200, content.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(content);
            }
        }

        private String contentType(String fileName) {
            if (fileName.endsWith(".html")) return "text/html; charset=utf-8";
            if (fileName.endsWith(".css")) return "text/css; charset=utf-8";
            if (fileName.endsWith(".js")) return "application/javascript; charset=utf-8";
            return "application/octet-stream";
        }
    }

    static class ScoreApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            addCorsHeaders(exchange);

            String method = exchange.getRequestMethod();
            if ("OPTIONS".equalsIgnoreCase(method)) {
                exchange.sendResponseHeaders(204, -1);
                return;
            }

            try {
                if ("GET".equalsIgnoreCase(method)) {
                    handleGet(exchange);
                    return;
                }
                if ("POST".equalsIgnoreCase(method)) {
                    handlePost(exchange);
                    return;
                }
                if ("PUT".equalsIgnoreCase(method)) {
                    handlePut(exchange);
                    return;
                }
                if ("DELETE".equalsIgnoreCase(method)) {
                    handleDelete(exchange);
                    return;
                }
                sendJson(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
            } catch (IllegalArgumentException e) {
                sendJson(exchange, 400, "{\"error\":\"" + escapeJson(e.getMessage()) + "\"}");
            } catch (Exception e) {
                sendJson(exchange, 500, "{\"error\":\"Server Error\"}");
            }
        }

        private void handleGet(HttpExchange exchange) throws IOException {
            Map<String, String> query = parseQuery(exchange.getRequestURI());

            String gameNameFilter = query.get("gameName");
            String playerKeyword = query.get("playerKeyword");
            String pageRaw = query.get("page");
            String pageSizeRaw = query.get("pageSize");

            if (gameNameFilter != null) {
                gameNameFilter = URLDecoder.decode(gameNameFilter, StandardCharsets.UTF_8);
            }
            if (playerKeyword != null) {
                playerKeyword = URLDecoder.decode(playerKeyword, StandardCharsets.UTF_8);
            }

            int page = 1;
            int pageSize = 10;

            if (pageRaw != null && !pageRaw.isBlank()) {
                try {
                    page = Integer.parseInt(pageRaw);
                    if (page < 1) page = 1;
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid page number");
                }
            }

            if (pageSizeRaw != null && !pageSizeRaw.isBlank()) {
                try {
                    pageSize = Integer.parseInt(pageSizeRaw);
                    if (pageSize < 1) pageSize = 10;
                    if (pageSize > 100) pageSize = 100;
                } catch (NumberFormatException e) {
                    throw new IllegalArgumentException("Invalid page size");
                }
            }

            List<ScoreEntry> snapshot = new ArrayList<>(SCORES);

            if (gameNameFilter != null && !gameNameFilter.isBlank()) {
                final String finalGameNameFilter = gameNameFilter;
                snapshot.removeIf(entry -> !entry.gameName().equalsIgnoreCase(finalGameNameFilter));
            }

            if (playerKeyword != null && !playerKeyword.isBlank()) {
                final String finalPlayerKeyword = playerKeyword.toLowerCase();
                snapshot.removeIf(entry -> !entry.playerName().toLowerCase().contains(finalPlayerKeyword));
            }

            snapshot.sort(Comparator.comparingInt(ScoreEntry::score).reversed());

            int total = snapshot.size();
            int totalPages = total == 0 ? 1 : (total + pageSize - 1) / pageSize;

            int fromIndex = (page - 1) * pageSize;
            int toIndex = Math.min(fromIndex + pageSize, total);

            List<ScoreEntry> pageData;
            if (fromIndex >= total) {
                pageData = new ArrayList<>();
            } else {
                pageData = snapshot.subList(fromIndex, toIndex);
            }

            String result = "{"
                    + "\"data\":" + toJsonArray(pageData) + ","
                    + "\"total\":" + total + ","
                    + "\"page\":" + page + ","
                    + "\"pageSize\":" + pageSize + ","
                    + "\"totalPages\":" + totalPages
                    + "}";

            sendJson(exchange, 200, result);
        }

        private void handlePost(HttpExchange exchange) throws IOException {
            String body = readBody(exchange);
            ScoreEntry incoming = parseNewEntry(body);
            ScoreEntry created = new ScoreEntry(ID_GENERATOR.getAndIncrement(), incoming.playerName(), incoming.gameName(), incoming.score());
            SCORES.add(created);
            sendJson(exchange, 201, toJson(created));
        }

        private void handlePut(HttpExchange exchange) throws IOException {
            Map<String, String> query = parseQuery(exchange.getRequestURI());
            int id = parseId(query.get("id"));
            String body = readBody(exchange);
            ScoreEntry incoming = parseNewEntry(body);

            for (int i = 0; i < SCORES.size(); i++) {
                ScoreEntry old = SCORES.get(i);
                if (old.id() == id) {
                    ScoreEntry updated = new ScoreEntry(id, incoming.playerName(), incoming.gameName(), incoming.score());
                    SCORES.set(i, updated);
                    sendJson(exchange, 200, toJson(updated));
                    return;
                }
            }
            sendJson(exchange, 404, "{\"error\":\"Score not found\"}");
        }

        private void handleDelete(HttpExchange exchange) throws IOException {
            Map<String, String> query = parseQuery(exchange.getRequestURI());
            int id = parseId(query.get("id"));

            boolean removed = SCORES.removeIf(item -> item.id() == id);
            if (!removed) {
                sendJson(exchange, 404, "{\"error\":\"Score not found\"}");
                return;
            }
            sendJson(exchange, 200, "{\"message\":\"Deleted\"}");
        }

        private int parseId(String idRaw) {
            if (idRaw == null || idRaw.isBlank()) {
                throw new IllegalArgumentException("Missing id");
            }
            try {
                return Integer.parseInt(idRaw);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("Invalid id");
            }
        }
    }

    record ScoreEntry(int id, String playerName, String gameName, int score) {
    }

    private static void addCorsHeaders(HttpExchange exchange) {
        Headers headers = exchange.getResponseHeaders();
        headers.set("Access-Control-Allow-Origin", "*");
        headers.set("Access-Control-Allow-Methods", "GET, POST, PUT, DELETE, OPTIONS");
        headers.set("Access-Control-Allow-Headers", "Content-Type");
    }

    private static String readBody(HttpExchange exchange) throws IOException {
        try (InputStream input = exchange.getRequestBody()) {
            return new String(input.readAllBytes(), StandardCharsets.UTF_8);
        }
    }

    private static ScoreEntry parseNewEntry(String body) {
        String playerName = extractJsonString(body, "playerName");
        String gameName = extractJsonString(body, "gameName");
        String scoreRaw = extractJsonNumber(body, "score");

        if (playerName == null || playerName.isBlank()) {
            throw new IllegalArgumentException("playerName is required");
        }
        if (gameName == null || gameName.isBlank()) {
            throw new IllegalArgumentException("gameName is required");
        }

        int score;
        try {
            score = Integer.parseInt(scoreRaw);
        } catch (Exception e) {
            throw new IllegalArgumentException("score must be an integer");
        }
        if (score < 0) {
            throw new IllegalArgumentException("score must be >= 0");
        }
        return new ScoreEntry(0, playerName, gameName, score);
    }

    private static String extractJsonString(String json, String key) {
        String pattern = "\"" + key + "\"";
        int keyPos = json.indexOf(pattern);
        if (keyPos < 0) return null;
        int colonPos = json.indexOf(":", keyPos);
        int firstQuote = json.indexOf("\"", colonPos + 1);
        int secondQuote = json.indexOf("\"", firstQuote + 1);
        if (firstQuote < 0 || secondQuote < 0) return null;
        return json.substring(firstQuote + 1, secondQuote);
    }

    private static String extractJsonNumber(String json, String key) {
        String pattern = "\"" + key + "\"";
        int keyPos = json.indexOf(pattern);
        if (keyPos < 0) return null;
        int colonPos = json.indexOf(":", keyPos);
        if (colonPos < 0) return null;
        int start = colonPos + 1;
        while (start < json.length() && Character.isWhitespace(json.charAt(start))) {
            start++;
        }
        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) {
            end++;
        }
        if (start == end) return null;
        return json.substring(start, end);
    }

    private static Map<String, String> parseQuery(URI uri) {
        Map<String, String> map = new HashMap<>();
        String query = uri.getRawQuery();
        if (query == null || query.isBlank()) return map;
        String[] pairs = query.split("&");
        for (String pair : pairs) {
            String[] kv = pair.split("=", 2);
            String k = kv[0];
            String v = kv.length > 1 ? kv[1] : "";
            map.put(k, v);
        }
        return map;
    }

    private static String toJsonArray(List<ScoreEntry> list) {
        StringBuilder sb = new StringBuilder("[");
        for (int i = 0; i < list.size(); i++) {
            if (i > 0) sb.append(",");
            sb.append(toJson(list.get(i)));
        }
        sb.append("]");
        return sb.toString();
    }

    private static String toJson(ScoreEntry entry) {
        return "{"
                + "\"id\":" + entry.id() + ","
                + "\"playerName\":\"" + escapeJson(entry.playerName()) + "\","
                + "\"gameName\":\"" + escapeJson(entry.gameName()) + "\","
                + "\"score\":" + entry.score()
                + "}";
    }

    private static String escapeJson(String raw) {
        return raw.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static void sendJson(HttpExchange exchange, int status, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", "application/json; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    private static void sendText(HttpExchange exchange, int status, String text) throws IOException {
        byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
        Headers headers = exchange.getResponseHeaders();
        headers.set("Content-Type", "text/plain; charset=utf-8");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }
}
