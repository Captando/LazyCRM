package com.lazycrm;

import com.google.gson.Gson;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.google.gson.JsonSyntaxException;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;

import javax.swing.BorderFactory;
import javax.swing.JButton;
import javax.swing.JComboBox;
import javax.swing.JComponent;
import javax.swing.JFrame;
import javax.swing.JLabel;
import javax.swing.JList;
import javax.swing.JOptionPane;
import javax.swing.JPanel;
import javax.swing.JScrollPane;
import javax.swing.JSplitPane;
import javax.swing.JTextArea;
import javax.swing.JTextField;
import javax.swing.ListSelectionModel;
import javax.swing.SwingUtilities;
import javax.swing.WindowConstants;
import javax.swing.event.DocumentEvent;
import javax.swing.event.DocumentListener;
import java.awt.BorderLayout;
import java.awt.Dimension;
import java.awt.GridBagConstraints;
import java.awt.GridBagLayout;
import java.awt.Insets;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URI;
import java.net.URLDecoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.charset.StandardCharsets;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public final class LazyCrm {
    private static final String APP_NAME = "Lazy CRM";
    private static final String[] STATUSES = {"Novo", "Em contato", "Cliente", "Inativo"};
    private static final DateTimeFormatter SQLITE_DATE_TIME = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss");
    private static final DateTimeFormatter DISPLAY_DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");
    private static final int DEFAULT_API_PORT = 8787;

    private LazyCrm() {
    }

    public static void main(String[] args) throws Exception {
        System.setProperty("apple.awt.application.name", APP_NAME);
        System.setProperty("apple.laf.useScreenMenuBar", "true");
        if (args.length == 1 && "--self-test".equals(args[0])) {
            selfTest();
            return;
        }
        if (args.length > 0) {
            System.err.println("Uso: java -jar target/lazy-crm.jar [--self-test]");
            System.exit(2);
        }
        SwingUtilities.invokeLater(LazyCrm::openApp);
    }

    private static void openApp() {
        try {
            Database db = Database.open(defaultDbPath());
            CrmFrame frame = new CrmFrame(db);
            LocalApi api = LocalApi.start(db, apiPort(), apiToken(), () -> SwingUtilities.invokeLater(frame::reloadFromApi));
            frame.setApi(api);
            frame.setTitle(APP_NAME + " - API " + api.url());
            frame.setVisible(true);
            frame.setState(JFrame.NORMAL);
            frame.toFront();
            frame.requestFocus();
        } catch (Exception e) {
            showError(null, e);
            System.exit(1);
        }
    }

    private static Path defaultDbPath() {
        return Path.of(System.getProperty("user.home"), ".lazy-crm", "crm.sqlite");
    }

    private static int apiPort() {
        String value = clean(System.getenv("LAZY_CRM_PORT"));
        if (value.isBlank()) {
            return DEFAULT_API_PORT;
        }
        try {
            int port = Integer.parseInt(value);
            if (port < 1 || port > 65_535) {
                throw new IllegalArgumentException("LAZY_CRM_PORT deve ficar entre 1 e 65535.");
            }
            return port;
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException("LAZY_CRM_PORT precisa ser um numero.", e);
        }
    }

    private static String apiToken() {
        return clean(System.getenv("LAZY_CRM_TOKEN"));
    }

    private static void selfTest() throws Exception {
        Path dir = Files.createTempDirectory("lazy-crm-");
        Path dbFile = dir.resolve("crm.sqlite");
        try (Database db = Database.open(dbFile)) {
            Customer ana = db.saveCustomer(new Customer(0, "Ana", "ACME", "11999999999",
                    "ana@example.com", "Novo", "", ""));
            check(ana.id() > 0, "cliente nao foi criado");

            db.addNote(ana.id(), "Ligou hoje");
            check(db.notesFor(ana.id()).size() == 1, "nota nao foi criada");
            check(db.searchCustomers("ana").size() == 1, "busca por nome falhou");

            Customer updated = db.saveCustomer(new Customer(ana.id(), "Ana Lima", "ACME",
                    "11999999999", "ana@example.com", "Cliente", ana.createdAt(), ana.updatedAt()));
            check("Cliente".equals(updated.status()), "status nao foi atualizado");
            check(db.searchCustomers("lima").size() == 1, "busca depois da atualizacao falhou");
            check("17/06/2026".equals(displayDate("2026-06-17 10:11:12")), "formato de data falhou");

            db.deleteCustomer(updated.id());
            check(db.searchCustomers("lima").isEmpty(), "cliente nao foi excluido");
            check(db.notesFor(updated.id()).isEmpty(), "notas nao foram removidas em cascata");

            try (LocalApi api = LocalApi.start(db, 0, "test-token", () -> {
            })) {
                HttpClient client = HttpClient.newHttpClient();
                String base = api.url();
                HttpResponse<String> created = apiRequest(client, "POST", base + "/api/clientes",
                        "test-token", """
                                {"nome":"Bia","empresa":"Beta","telefone":"11988888888","email":"bia@example.com"}
                                """);
                check(created.statusCode() == 201, "api nao criou cliente: " + created.body());
                long id = JsonParser.parseString(created.body()).getAsJsonObject().get("id").getAsLong();

                HttpResponse<String> updatedByApi = apiRequest(client, "PUT", base + "/api/clientes/" + id,
                        "test-token", """
                                {"situacao":"Cliente","telefone":"11977777777"}
                                """);
                check(updatedByApi.statusCode() == 200, "api nao atualizou cliente: " + updatedByApi.body());

                HttpResponse<String> note = apiRequest(client, "POST", base + "/api/clientes/" + id + "/notas",
                        "test-token", """
                                {"texto":"Veio do n8n"}
                                """);
                check(note.statusCode() == 201, "api nao criou nota: " + note.body());

                HttpResponse<String> list = apiRequest(client, "GET", base + "/api/clientes?busca=bia",
                        "test-token", "");
                check(list.statusCode() == 200 && list.body().contains("Bia"), "api nao buscou cliente");
            }
        } finally {
            Files.deleteIfExists(dbFile);
            Files.deleteIfExists(dir);
        }
        System.out.println("self-test ok");
    }

    private static HttpResponse<String> apiRequest(HttpClient client, String method, String url,
                                                   String token, String body) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(url))
                .header("Authorization", "Bearer " + token)
                .header("Content-Type", "application/json");
        if ("GET".equals(method)) {
            builder.GET();
        } else {
            builder.method(method, HttpRequest.BodyPublishers.ofString(body));
        }
        return client.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }

    private static String clean(String value) {
        return value == null ? "" : value.trim();
    }

    private static String displayDate(String value) {
        String date = clean(value);
        if (date.isBlank()) {
            return "";
        }
        try {
            return LocalDateTime.parse(date, SQLITE_DATE_TIME).format(DISPLAY_DATE);
        } catch (DateTimeParseException ignored) {
            if (date.length() >= 10) {
                try {
                    return LocalDate.parse(date.substring(0, 10)).format(DISPLAY_DATE);
                } catch (DateTimeParseException ignoredAgain) {
                    // ponytail: bad stored date; show the original instead of hiding data.
                }
            }
            return date;
        }
    }

    private static void showError(java.awt.Component parent, Exception e) {
        e.printStackTrace();
        String message = clean(e.getMessage());
        JOptionPane.showMessageDialog(parent, message.isBlank() ? e.toString() : message,
                "Nao foi possivel continuar", JOptionPane.ERROR_MESSAGE);
    }

    private record Customer(long id, String name, String company, String phone, String email,
                            String status, String createdAt, String updatedAt) {
        Customer {
            name = clean(name);
            company = clean(company);
            phone = clean(phone);
            email = clean(email);
            status = clean(status).isBlank() ? STATUSES[0] : clean(status);
            createdAt = clean(createdAt);
            updatedAt = clean(updatedAt);
        }

        @Override
        public String toString() {
            return company.isBlank() ? name : name + " - " + company;
        }
    }

    private record Note(long id, long customerId, String body, String createdAt) {
        Note {
            body = clean(body);
            createdAt = clean(createdAt);
        }
    }

    private static final class Database implements AutoCloseable {
        private final Connection connection;

        private Database(Connection connection) {
            this.connection = connection;
        }

        static Database open(Path file) throws SQLException, IOException {
            Path parent = file.toAbsolutePath().getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Connection connection = DriverManager.getConnection("jdbc:sqlite:" + file.toAbsolutePath());
            Database db = new Database(connection);
            db.init();
            return db;
        }

        private void init() throws SQLException {
            try (Statement statement = connection.createStatement()) {
                statement.execute("PRAGMA foreign_keys = ON");
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS customers (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            name TEXT NOT NULL CHECK (trim(name) <> ''),
                            company TEXT NOT NULL DEFAULT '',
                            phone TEXT NOT NULL DEFAULT '',
                            email TEXT NOT NULL DEFAULT '',
                            status TEXT NOT NULL DEFAULT 'Novo',
                            created_at TEXT NOT NULL DEFAULT (datetime('now')),
                            updated_at TEXT NOT NULL DEFAULT (datetime('now'))
                        )
                        """);
                statement.execute("""
                        CREATE TABLE IF NOT EXISTS notes (
                            id INTEGER PRIMARY KEY AUTOINCREMENT,
                            customer_id INTEGER NOT NULL REFERENCES customers(id) ON DELETE CASCADE,
                            body TEXT NOT NULL CHECK (trim(body) <> ''),
                            created_at TEXT NOT NULL DEFAULT (datetime('now'))
                        )
                        """);
                statement.execute("CREATE INDEX IF NOT EXISTS idx_notes_customer ON notes(customer_id)");
            }
        }

        synchronized List<Customer> searchCustomers(String query) throws SQLException {
            String q = clean(query).toLowerCase();
            if (q.isBlank()) {
                try (PreparedStatement statement = connection.prepareStatement("""
                        SELECT id, name, company, phone, email, status, created_at, updated_at
                        FROM customers
                        ORDER BY updated_at DESC, lower(name)
                        """)) {
                    return customers(statement);
                }
            }

            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT id, name, company, phone, email, status, created_at, updated_at
                    FROM customers
                    WHERE lower(name) LIKE ?
                       OR lower(company) LIKE ?
                       OR lower(email) LIKE ?
                       OR lower(phone) LIKE ?
                    ORDER BY updated_at DESC, lower(name)
                    """)) {
                String like = "%" + q + "%";
                for (int i = 1; i <= 4; i++) {
                    statement.setString(i, like);
                }
                return customers(statement);
            }
        }

        synchronized Customer saveCustomer(Customer customer) throws SQLException {
            String name = clean(customer.name());
            if (name.isBlank()) {
                throw new IllegalArgumentException("Nome e obrigatorio.");
            }

            if (customer.id() == 0) {
                try (PreparedStatement statement = connection.prepareStatement("""
                        INSERT INTO customers (name, company, phone, email, status, created_at, updated_at)
                        VALUES (?, ?, ?, ?, ?, datetime('now'), datetime('now'))
                        """, Statement.RETURN_GENERATED_KEYS)) {
                    fillCustomer(statement, customer);
                    statement.executeUpdate();
                    return customerById(generatedId(statement));
                }
            }

            try (PreparedStatement statement = connection.prepareStatement("""
                    UPDATE customers
                    SET name = ?, company = ?, phone = ?, email = ?, status = ?, updated_at = datetime('now')
                    WHERE id = ?
                    """)) {
                fillCustomer(statement, customer);
                statement.setLong(6, customer.id());
                if (statement.executeUpdate() == 0) {
                    throw new SQLException("Cliente nao encontrado.");
                }
                return customerById(customer.id());
            }
        }

        synchronized void deleteCustomer(long id) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement("DELETE FROM customers WHERE id = ?")) {
                statement.setLong(1, id);
                statement.executeUpdate();
            }
        }

        synchronized List<Note> notesFor(long customerId) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT id, customer_id, body, created_at
                    FROM notes
                    WHERE customer_id = ?
                    ORDER BY created_at DESC, id DESC
                    """)) {
                statement.setLong(1, customerId);
                List<Note> notes = new ArrayList<>();
                try (ResultSet result = statement.executeQuery()) {
                    while (result.next()) {
                        notes.add(new Note(result.getLong("id"), result.getLong("customer_id"),
                                result.getString("body"), result.getString("created_at")));
                    }
                }
                return notes;
            }
        }

        synchronized Note addNote(long customerId, String body) throws SQLException {
            String note = clean(body);
            if (note.isBlank()) {
                throw new IllegalArgumentException("A anotacao nao pode ficar vazia.");
            }
            try (PreparedStatement statement = connection.prepareStatement("""
                    INSERT INTO notes (customer_id, body, created_at)
                    VALUES (?, ?, datetime('now'))
                    """, Statement.RETURN_GENERATED_KEYS)) {
                statement.setLong(1, customerId);
                statement.setString(2, note);
                statement.executeUpdate();
                return noteById(generatedId(statement));
            }
        }

        private static void fillCustomer(PreparedStatement statement, Customer customer) throws SQLException {
            statement.setString(1, clean(customer.name()));
            statement.setString(2, clean(customer.company()));
            statement.setString(3, clean(customer.phone()));
            statement.setString(4, clean(customer.email()));
            statement.setString(5, clean(customer.status()).isBlank() ? STATUSES[0] : clean(customer.status()));
        }

        synchronized Customer customerById(long id) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT id, name, company, phone, email, status, created_at, updated_at
                    FROM customers
                    WHERE id = ?
                    """)) {
                statement.setLong(1, id);
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) {
                        return mapCustomer(result);
                    }
                }
            }
            throw new SQLException("Cliente nao encontrado.");
        }

        private Note noteById(long id) throws SQLException {
            try (PreparedStatement statement = connection.prepareStatement("""
                    SELECT id, customer_id, body, created_at
                    FROM notes
                    WHERE id = ?
                    """)) {
                statement.setLong(1, id);
                try (ResultSet result = statement.executeQuery()) {
                    if (result.next()) {
                        return new Note(result.getLong("id"), result.getLong("customer_id"),
                                result.getString("body"), result.getString("created_at"));
                    }
                }
            }
            throw new SQLException("Nota nao encontrada.");
        }

        private static List<Customer> customers(PreparedStatement statement) throws SQLException {
            List<Customer> customers = new ArrayList<>();
            try (ResultSet result = statement.executeQuery()) {
                while (result.next()) {
                    customers.add(mapCustomer(result));
                }
            }
            return customers;
        }

        private static Customer mapCustomer(ResultSet result) throws SQLException {
            return new Customer(result.getLong("id"), result.getString("name"),
                    result.getString("company"), result.getString("phone"), result.getString("email"),
                    result.getString("status"), result.getString("created_at"), result.getString("updated_at"));
        }

        private long generatedId(PreparedStatement statement) throws SQLException {
            try (ResultSet keys = statement.getGeneratedKeys()) {
                if (keys.next()) {
                    return keys.getLong(1);
                }
            }
            try (Statement fallback = connection.createStatement();
                 ResultSet result = fallback.executeQuery("SELECT last_insert_rowid()")) {
                if (result.next()) {
                    return result.getLong(1);
                }
            }
            throw new SQLException("Nao foi possivel ler o id gerado.");
        }

        @Override
        public void close() throws SQLException {
            connection.close();
        }
    }

    private static final class LocalApi implements AutoCloseable {
        private static final int MAX_BODY_BYTES = 64 * 1024;
        private static final Gson GSON = new Gson();

        private final Database db;
        private final HttpServer server;
        private final String token;
        private final Runnable onChange;

        private LocalApi(Database db, HttpServer server, String token, Runnable onChange) {
            this.db = db;
            this.server = server;
            this.token = clean(token);
            this.onChange = onChange;
        }

        static LocalApi start(Database db, int port, String token, Runnable onChange) throws IOException {
            HttpServer server = HttpServer.create(new InetSocketAddress("127.0.0.1", port), 0);
            LocalApi api = new LocalApi(db, server, token, onChange);
            server.createContext("/api", api::handle);
            server.start();
            return api;
        }

        String url() {
            return "http://127.0.0.1:" + server.getAddress().getPort();
        }

        private void handle(HttpExchange exchange) throws IOException {
            try {
                if (!authorized(exchange)) {
                    send(exchange, 401, Map.of("erro", "Token invalido ou ausente."));
                    return;
                }
                route(exchange);
            } catch (IllegalArgumentException e) {
                send(exchange, 400, Map.of("erro", e.getMessage()));
            } catch (SQLException e) {
                send(exchange, 500, Map.of("erro", "Erro ao acessar o banco de dados."));
            } catch (Exception e) {
                send(exchange, 500, Map.of("erro", "Erro inesperado."));
            } finally {
                exchange.close();
            }
        }

        private boolean authorized(HttpExchange exchange) {
            if (token.isBlank()) {
                return true;
            }
            String auth = clean(exchange.getRequestHeaders().getFirst("Authorization"));
            String headerToken = clean(exchange.getRequestHeaders().getFirst("X-Lazy-CRM-Token"));
            return auth.equals("Bearer " + token) || headerToken.equals(token);
        }

        private void route(HttpExchange exchange) throws Exception {
            String method = exchange.getRequestMethod();
            List<String> parts = pathParts(exchange.getRequestURI().getPath());

            if (parts.size() == 1 && "health".equals(parts.getFirst()) && "GET".equals(method)) {
                send(exchange, 200, Map.of("ok", true, "app", APP_NAME));
                return;
            }
            if (parts.isEmpty() || !"clientes".equals(parts.getFirst())) {
                send(exchange, 404, Map.of("erro", "Rota nao encontrada."));
                return;
            }
            if (parts.size() == 1) {
                if ("GET".equals(method)) {
                    listCustomers(exchange);
                    return;
                }
                if ("POST".equals(method)) {
                    createCustomer(exchange);
                    return;
                }
            }
            if (parts.size() == 2 && "PUT".equals(method)) {
                updateCustomer(exchange, id(parts.get(1)));
                return;
            }
            if (parts.size() == 3 && "notas".equals(parts.get(2))) {
                if ("GET".equals(method)) {
                    listNotes(exchange, id(parts.get(1)));
                    return;
                }
                if ("POST".equals(method)) {
                    createNote(exchange, id(parts.get(1)));
                    return;
                }
            }
            send(exchange, 405, Map.of("erro", "Metodo nao permitido para esta rota."));
        }

        private void listCustomers(HttpExchange exchange) throws IOException, SQLException {
            String query = queryParam(exchange.getRequestURI(), "busca");
            List<Map<String, Object>> result = new ArrayList<>();
            for (Customer customer : db.searchCustomers(query)) {
                result.add(customerJson(customer));
            }
            send(exchange, 200, result);
        }

        private void createCustomer(HttpExchange exchange) throws IOException, SQLException {
            Customer saved = db.saveCustomer(customerFromJson(readJson(exchange), null));
            changed();
            send(exchange, 201, customerJson(saved));
        }

        private void updateCustomer(HttpExchange exchange, long id) throws IOException, SQLException {
            Customer current = db.customerById(id);
            Customer saved = db.saveCustomer(customerFromJson(readJson(exchange), current));
            changed();
            send(exchange, 200, customerJson(saved));
        }

        private void listNotes(HttpExchange exchange, long customerId) throws IOException, SQLException {
            db.customerById(customerId);
            List<Map<String, Object>> result = new ArrayList<>();
            for (Note note : db.notesFor(customerId)) {
                result.add(noteJson(note));
            }
            send(exchange, 200, result);
        }

        private void createNote(HttpExchange exchange, long customerId) throws IOException, SQLException {
            db.customerById(customerId);
            JsonObject json = readJson(exchange);
            String body = firstText(json, "", "texto", "nota", "note", "body");
            if (body.isBlank()) {
                throw new IllegalArgumentException("Informe o texto da anotacao.");
            }
            Note note = db.addNote(customerId, body);
            changed();
            send(exchange, 201, noteJson(note));
        }

        private Customer customerFromJson(JsonObject json, Customer current) {
            String name = firstText(json, current == null ? "" : current.name(), "nome", "name");
            if (name.isBlank()) {
                throw new IllegalArgumentException("Informe o nome do cliente.");
            }
            return new Customer(current == null ? 0 : current.id(),
                    name,
                    firstText(json, current == null ? "" : current.company(), "empresa", "company"),
                    firstText(json, current == null ? "" : current.phone(), "telefone", "phone"),
                    firstText(json, current == null ? "" : current.email(), "email"),
                    status(firstText(json, current == null ? STATUSES[0] : current.status(), "situacao", "status")),
                    current == null ? "" : current.createdAt(),
                    current == null ? "" : current.updatedAt());
        }

        private static String status(String value) {
            String status = clean(value);
            for (String allowed : STATUSES) {
                if (allowed.equalsIgnoreCase(status)) {
                    return allowed;
                }
            }
            throw new IllegalArgumentException("Situacao deve ser: " + String.join(", ", STATUSES) + ".");
        }

        private static String firstText(JsonObject json, String fallback, String... names) {
            for (String name : names) {
                if (!json.has(name) || json.get(name).isJsonNull()) {
                    continue;
                }
                JsonElement value = json.get(name);
                if (!value.isJsonPrimitive()) {
                    throw new IllegalArgumentException("Campo '" + name + "' precisa ser texto.");
                }
                return clean(value.getAsString());
            }
            return fallback;
        }

        private static JsonObject readJson(HttpExchange exchange) throws IOException {
            byte[] bytes = exchange.getRequestBody().readNBytes(MAX_BODY_BYTES + 1);
            if (bytes.length > MAX_BODY_BYTES) {
                throw new IllegalArgumentException("JSON muito grande.");
            }
            String body = new String(bytes, StandardCharsets.UTF_8);
            try {
                JsonElement json = JsonParser.parseString(body);
                if (!json.isJsonObject()) {
                    throw new IllegalArgumentException("Envie um objeto JSON.");
                }
                return json.getAsJsonObject();
            } catch (JsonSyntaxException e) {
                throw new IllegalArgumentException("JSON invalido.");
            }
        }

        private static List<String> pathParts(String path) {
            String rest = path.startsWith("/api") ? path.substring(4) : path;
            List<String> parts = new ArrayList<>();
            for (String part : rest.split("/")) {
                if (!part.isBlank()) {
                    parts.add(part);
                }
            }
            return parts;
        }

        private static long id(String raw) {
            try {
                long id = Long.parseLong(raw);
                if (id < 1) {
                    throw new NumberFormatException();
                }
                return id;
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("ID invalido.");
            }
        }

        private static String queryParam(URI uri, String name) {
            String query = clean(uri.getRawQuery());
            if (query.isBlank()) {
                return "";
            }
            for (String pair : query.split("&")) {
                String[] parts = pair.split("=", 2);
                String key = URLDecoder.decode(parts[0], StandardCharsets.UTF_8);
                if (name.equals(key)) {
                    return parts.length == 2 ? URLDecoder.decode(parts[1], StandardCharsets.UTF_8) : "";
                }
            }
            return "";
        }

        private static Map<String, Object> customerJson(Customer customer) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", customer.id());
            json.put("nome", customer.name());
            json.put("empresa", customer.company());
            json.put("telefone", customer.phone());
            json.put("email", customer.email());
            json.put("situacao", customer.status());
            json.put("criadoEm", displayDate(customer.createdAt()));
            json.put("atualizadoEm", displayDate(customer.updatedAt()));
            return json;
        }

        private static Map<String, Object> noteJson(Note note) {
            Map<String, Object> json = new LinkedHashMap<>();
            json.put("id", note.id());
            json.put("clienteId", note.customerId());
            json.put("texto", note.body());
            json.put("criadoEm", displayDate(note.createdAt()));
            return json;
        }

        private static void send(HttpExchange exchange, int status, Object value) throws IOException {
            byte[] bytes = GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
            exchange.sendResponseHeaders(status, bytes.length);
            try (OutputStream output = exchange.getResponseBody()) {
                output.write(bytes);
            }
        }

        private void changed() {
            if (onChange != null) {
                onChange.run();
            }
        }

        @Override
        public void close() {
            server.stop(0);
        }
    }

    private static final class CrmFrame extends JFrame {
        private final Database db;
        private final javax.swing.DefaultListModel<Customer> customers = new javax.swing.DefaultListModel<>();
        private final JList<Customer> customerList = new JList<>(customers);
        private final JTextField search = new JTextField();
        private final JTextField name = new JTextField();
        private final JTextField company = new JTextField();
        private final JTextField phone = new JTextField();
        private final JTextField email = new JTextField();
        private final JComboBox<String> status = new JComboBox<>(STATUSES);
        private final JTextArea noteHistory = new JTextArea();
        private final JTextArea noteBody = new JTextArea(3, 20);
        private final JButton saveButton = new JButton("Salvar cliente");
        private final JButton deleteButton = new JButton("Excluir cliente");
        private final JButton addNoteButton = new JButton("Salvar nota");
        private LocalApi api;
        private boolean loadingCustomers;
        private Customer selected;

        CrmFrame(Database db) throws SQLException {
            super(APP_NAME);
            this.db = db;
            setDefaultCloseOperation(WindowConstants.EXIT_ON_CLOSE);
            setMinimumSize(new Dimension(900, 560));
            setLocationByPlatform(true);
            setContentPane(content());
            wireEvents();
            loadCustomers(0);
            pack();
            setSize(980, 620);
        }

        void setApi(LocalApi api) {
            this.api = api;
        }

        void reloadFromApi() {
            loadCustomers(selected == null ? 0 : selected.id());
        }

        private JComponent content() {
            JPanel left = new JPanel(new BorderLayout(8, 8));
            left.setBorder(BorderFactory.createTitledBorder("Clientes cadastrados"));
            left.add(searchPanel(), BorderLayout.NORTH);
            customerList.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
            left.add(new JScrollPane(customerList), BorderLayout.CENTER);
            JButton newButton = new JButton("Novo cliente");
            newButton.setToolTipText("Limpa o formulario para cadastrar outro cliente.");
            newButton.addActionListener(event -> clearEditor());
            left.add(newButton, BorderLayout.SOUTH);

            JPanel right = new JPanel(new BorderLayout(8, 8));
            right.setBorder(BorderFactory.createTitledBorder("Dados do cliente"));
            right.add(formPanel(), BorderLayout.NORTH);
            right.add(notesPanel(), BorderLayout.CENTER);

            JSplitPane split = new JSplitPane(JSplitPane.HORIZONTAL_SPLIT, left, right);
            split.setResizeWeight(0.28);
            split.setBorder(BorderFactory.createEmptyBorder(8, 8, 8, 8));
            return split;
        }

        private JPanel searchPanel() {
            JPanel panel = new JPanel(new BorderLayout(4, 4));
            JLabel label = new JLabel("Buscar por nome, empresa, telefone ou email");
            label.setLabelFor(search);
            search.setToolTipText("Digite qualquer parte do nome, empresa, telefone ou email.");
            panel.add(label, BorderLayout.NORTH);
            panel.add(search, BorderLayout.CENTER);
            return panel;
        }

        private JPanel formPanel() {
            JPanel form = new JPanel(new GridBagLayout());
            name.setToolTipText("Campo obrigatorio.");
            company.setToolTipText("Opcional.");
            phone.setToolTipText("Opcional.");
            email.setToolTipText("Opcional.");
            status.setToolTipText("Situacao atual do relacionamento com o cliente.");
            saveButton.setToolTipText("Salva o cadastro deste cliente.");
            deleteButton.setToolTipText("Exclui o cliente selecionado e todas as notas dele.");

            addRow(form, 0, "Nome do cliente *", name);
            addRow(form, 1, "Empresa", company);
            addRow(form, 2, "Telefone", phone);
            addRow(form, 3, "Email", email);
            addRow(form, 4, "Situacao", status);

            JPanel buttons = new JPanel(new BorderLayout(8, 0));
            buttons.add(saveButton, BorderLayout.CENTER);
            buttons.add(deleteButton, BorderLayout.EAST);

            GridBagConstraints constraints = constraints(1, 5, 1);
            constraints.insets = new Insets(8, 4, 4, 4);
            form.add(buttons, constraints);
            return form;
        }

        private JPanel notesPanel() {
            noteHistory.setEditable(false);
            noteHistory.setLineWrap(true);
            noteHistory.setWrapStyleWord(true);
            noteHistory.setText("Cadastre ou selecione um cliente para ver o historico de contato.");
            noteBody.setLineWrap(true);
            noteBody.setWrapStyleWord(true);
            noteBody.setToolTipText("Escreva aqui o que aconteceu no contato com o cliente.");
            addNoteButton.setToolTipText("Salva esta anotacao no historico do cliente.");

            JPanel input = new JPanel(new BorderLayout(4, 4));
            JLabel label = new JLabel("Nova anotacao de contato");
            label.setLabelFor(noteBody);
            input.add(label, BorderLayout.NORTH);
            input.add(new JScrollPane(noteBody), BorderLayout.CENTER);
            input.add(addNoteButton, BorderLayout.EAST);

            JPanel panel = new JPanel(new BorderLayout(8, 8));
            panel.setBorder(BorderFactory.createTitledBorder("Historico de contato"));
            panel.add(new JScrollPane(noteHistory), BorderLayout.CENTER);
            panel.add(input, BorderLayout.SOUTH);
            return panel;
        }

        private static void addRow(JPanel panel, int row, String labelText, JComponent input) {
            JLabel label = new JLabel(labelText);
            label.setLabelFor(input);
            panel.add(label, constraints(0, row, 0));
            panel.add(input, constraints(1, row, 1));
        }

        private static GridBagConstraints constraints(int column, int row, double weightX) {
            GridBagConstraints constraints = new GridBagConstraints();
            constraints.gridx = column;
            constraints.gridy = row;
            constraints.weightx = weightX;
            constraints.fill = GridBagConstraints.HORIZONTAL;
            constraints.insets = new Insets(4, 4, 4, 4);
            return constraints;
        }

        private void wireEvents() {
            addWindowListener(new WindowAdapter() {
                @Override
                public void windowClosing(WindowEvent event) {
                    try {
                        if (api != null) {
                            api.close();
                        }
                        db.close();
                    } catch (SQLException ignored) {
                        // ponytail: closing on app exit; nothing useful for the user to do here.
                    }
                }
            });
            customerList.addListSelectionListener(event -> {
                if (!event.getValueIsAdjusting() && !loadingCustomers) {
                    Customer customer = customerList.getSelectedValue();
                    if (customer != null) {
                        showCustomer(customer);
                    }
                }
            });
            search.getDocument().addDocumentListener(new DocumentListener() {
                @Override
                public void insertUpdate(DocumentEvent event) {
                    reloadAfterSearch();
                }

                @Override
                public void removeUpdate(DocumentEvent event) {
                    reloadAfterSearch();
                }

                @Override
                public void changedUpdate(DocumentEvent event) {
                    reloadAfterSearch();
                }
            });
            saveButton.addActionListener(event -> saveCustomer());
            deleteButton.addActionListener(event -> deleteCustomer());
            addNoteButton.addActionListener(event -> addNote());
        }

        private void reloadAfterSearch() {
            loadCustomers(selected == null ? 0 : selected.id());
        }

        private void loadCustomers(long selectId) {
            try {
                List<Customer> found = db.searchCustomers(search.getText());
                Customer toSelect = null;
                loadingCustomers = true;
                customers.clear();
                for (Customer customer : found) {
                    customers.addElement(customer);
                    if (customer.id() == selectId) {
                        toSelect = customer;
                    }
                }
                loadingCustomers = false;

                if (toSelect != null) {
                    customerList.setSelectedValue(toSelect, true);
                } else if (!found.isEmpty()) {
                    customerList.setSelectedIndex(0);
                } else {
                    clearEditor();
                }
            } catch (SQLException e) {
                loadingCustomers = false;
                showError(this, e);
            }
        }

        private void showCustomer(Customer customer) {
            try {
                selected = customer;
                name.setText(customer.name());
                company.setText(customer.company());
                phone.setText(customer.phone());
                email.setText(customer.email());
                status.setSelectedItem(customer.status());
                renderNotes(db.notesFor(customer.id()));
                deleteButton.setEnabled(true);
                noteBody.setEnabled(true);
                addNoteButton.setEnabled(true);
            } catch (SQLException e) {
                showError(this, e);
            }
        }

        private void clearEditor() {
            selected = null;
            customerList.clearSelection();
            name.setText("");
            company.setText("");
            phone.setText("");
            email.setText("");
            status.setSelectedIndex(0);
            noteHistory.setText("Salve o cliente antes de cadastrar anotacoes.");
            noteBody.setText("");
            noteBody.setEnabled(false);
            deleteButton.setEnabled(false);
            addNoteButton.setEnabled(false);
            name.requestFocusInWindow();
        }

        private void renderNotes(List<Note> notes) {
            if (notes.isEmpty()) {
                noteHistory.setText("Nenhuma anotacao cadastrada para este cliente.");
                noteBody.setText("");
                return;
            }
            StringBuilder text = new StringBuilder();
            for (Note note : notes) {
                text.append(displayDate(note.createdAt())).append('\n')
                        .append(note.body()).append("\n\n");
            }
            noteHistory.setText(text.toString().trim());
            noteHistory.setCaretPosition(0);
            noteBody.setText("");
        }

        private void saveCustomer() {
            try {
                String customerName = clean(name.getText());
                if (customerName.isBlank()) {
                    JOptionPane.showMessageDialog(this, "Informe o nome do cliente para salvar.", "Falta o nome",
                            JOptionPane.WARNING_MESSAGE);
                    name.requestFocusInWindow();
                    return;
                }
                Customer saved = db.saveCustomer(new Customer(selected == null ? 0 : selected.id(),
                        customerName, company.getText(), phone.getText(), email.getText(),
                        String.valueOf(status.getSelectedItem()), "", ""));
                selected = saved;
                loadCustomers(saved.id());
            } catch (SQLException e) {
                showError(this, e);
            }
        }

        private void deleteCustomer() {
            if (selected == null) {
                return;
            }
            int answer = JOptionPane.showConfirmDialog(this,
                    "Excluir " + selected.name() + " e todas as anotacoes dele?",
                    "Confirmar exclusao",
                    JOptionPane.YES_NO_OPTION, JOptionPane.WARNING_MESSAGE);
            if (answer != JOptionPane.YES_OPTION) {
                return;
            }
            try {
                db.deleteCustomer(selected.id());
                clearEditor();
                loadCustomers(0);
            } catch (SQLException e) {
                showError(this, e);
            }
        }

        private void addNote() {
            if (selected == null) {
                JOptionPane.showMessageDialog(this, "Salve o cliente antes de adicionar notas.",
                        "Validacao", JOptionPane.WARNING_MESSAGE);
                return;
            }
            String body = clean(noteBody.getText());
            if (body.isBlank()) {
                JOptionPane.showMessageDialog(this, "Escreva uma anotacao antes de salvar.",
                        "Anotacao vazia", JOptionPane.WARNING_MESSAGE);
                noteBody.requestFocusInWindow();
                return;
            }
            try {
                db.addNote(selected.id(), body);
                renderNotes(db.notesFor(selected.id()));
            } catch (SQLException e) {
                showError(this, e);
            }
        }
    }
}
