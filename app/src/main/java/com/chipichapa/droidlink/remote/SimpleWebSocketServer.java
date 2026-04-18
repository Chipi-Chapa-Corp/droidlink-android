package com.chipichapa.droidlink.remote;

import android.util.Log;

import com.chipichapa.droidlink.DroidLinkLog;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Base64;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.CopyOnWriteArraySet;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.atomic.AtomicInteger;

final class SimpleWebSocketServer {
    interface OnClientConnectedListener {
        void onClientConnected(WebSocketClient client);
    }

    interface OnClientCountChangedListener {
        void onClientCountChanged(int clientCount);
    }

    private static final String WEBSOCKET_GUID = "258EAFA5-E914-47DA-95CA-C5AB0DC85B11";
    private static final int OPCODE_CLOSE = 0x8;
    private static final int OPCODE_PING = 0x9;
    private static final int OPCODE_PONG = 0xA;
    private static final int OPCODE_TEXT = 0x1;
    private static final int MAX_HANDSHAKE_BYTES = 8192;
    private static final int MAX_IGNORED_PAYLOAD_BYTES = 64 * 1024;

    private final OnClientConnectedListener onClientConnectedListener;
    private final OnClientCountChangedListener onClientCountChangedListener;
    private final Set<WebSocketClient> clients = new CopyOnWriteArraySet<>();
    private final ExecutorService clientExecutor = Executors.newCachedThreadPool(
            new NamedThreadFactory("DroidLinkWsClient")
    );

    private ServerSocket serverSocket;
    private Thread acceptThread;
    private volatile boolean running;

    SimpleWebSocketServer(
            OnClientConnectedListener onClientConnectedListener,
            OnClientCountChangedListener onClientCountChangedListener
    ) {
        this.onClientConnectedListener = onClientConnectedListener;
        this.onClientCountChangedListener = onClientCountChangedListener;
    }

    int start() throws IOException {
        if (running) {
            return getPort();
        }

        Log.i(DroidLinkLog.TAG, "Starting WebSocket server");
        ServerSocket socket = new ServerSocket();
        socket.setReuseAddress(true);
        socket.bind(new InetSocketAddress(0));

        serverSocket = socket;
        running = true;
        acceptThread = new Thread(this::acceptLoop, "DroidLinkWsAccept");
        acceptThread.start();
        Log.i(DroidLinkLog.TAG, "WebSocket server listening on port " + getPort());
        return getPort();
    }

    void stop() {
        running = false;

        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException exception) {
                Log.w(DroidLinkLog.TAG, "Failed to close server socket", exception);
            }
            serverSocket = null;
        }

        for (WebSocketClient client : clients) {
            client.close();
        }
        clients.clear();
        notifyClientCountChanged();
        clientExecutor.shutdownNow();
    }

    int getPort() {
        if (serverSocket == null) {
            return -1;
        }
        return serverSocket.getLocalPort();
    }

    boolean hasClients() {
        return !clients.isEmpty();
    }

    void sendToAll(String text) {
        for (WebSocketClient client : clients) {
            client.sendText(text);
        }
    }

    private void acceptLoop() {
        while (running && serverSocket != null && !serverSocket.isClosed()) {
            Socket socket = null;
            try {
                socket = serverSocket.accept();
                if (!running) {
                    closeQuietly(socket);
                    continue;
                }
                Socket acceptedSocket = socket;
                clientExecutor.execute(() -> handleSocket(acceptedSocket));
            } catch (RejectedExecutionException exception) {
                if (socket != null) {
                    closeQuietly(socket);
                }
                if (running) {
                    Log.e(DroidLinkLog.TAG, "WebSocket client executor rejected connection",
                            exception);
                }
            } catch (IOException exception) {
                if (running) {
                    Log.e(DroidLinkLog.TAG, "Failed to accept WebSocket connection", exception);
                }
            }
        }
    }

    private void handleSocket(Socket socket) {
        WebSocketClient client = null;
        try {
            socket.setTcpNoDelay(true);
            BufferedInputStream input = new BufferedInputStream(socket.getInputStream());
            OutputStream output = socket.getOutputStream();
            if (!performHandshake(input, output)) {
                socket.close();
                return;
            }
            if (!running) {
                socket.close();
                return;
            }

            client = new WebSocketClient(socket, input, output);
            clients.add(client);
            Log.i(DroidLinkLog.TAG, "WebSocket client connected from "
                    + socket.getRemoteSocketAddress());
            notifyClientCountChanged();
            onClientConnectedListener.onClientConnected(client);
            client.readLoop();
        } catch (IOException | RuntimeException exception) {
            Log.w(DroidLinkLog.TAG, "WebSocket client disconnected during setup", exception);
            if (client == null) {
                closeQuietly(socket);
            } else {
                client.close();
                remove(client);
            }
        }
    }

    private boolean performHandshake(InputStream input, OutputStream output) throws IOException {
        String request = readHttpRequest(input);
        if (request.isEmpty()) {
            return false;
        }

        String[] lines = request.split("\\r?\\n");
        if (lines.length == 0 || !lines[0].toUpperCase(Locale.US).startsWith("GET ")) {
            return false;
        }

        Map<String, String> headers = parseHeaders(lines);
        String webSocketKey = headers.get("sec-websocket-key");
        if (webSocketKey == null || webSocketKey.isEmpty()) {
            return false;
        }

        String response = "HTTP/1.1 101 Switching Protocols\r\n"
                + "Upgrade: websocket\r\n"
                + "Connection: Upgrade\r\n"
                + "Sec-WebSocket-Accept: " + acceptKey(webSocketKey) + "\r\n"
                + "\r\n";
        output.write(response.getBytes(StandardCharsets.US_ASCII));
        output.flush();
        return true;
    }

    private String readHttpRequest(InputStream input) throws IOException {
        ByteArrayOutputStream request = new ByteArrayOutputStream();
        int previous = -1;
        int current;
        int trailingNewlines = 0;

        while ((current = input.read()) != -1) {
            request.write(current);
            if (current == '\n' && previous == '\r') {
                trailingNewlines++;
                if (trailingNewlines == 2) {
                    break;
                }
            } else if (current != '\r') {
                trailingNewlines = 0;
            }
            previous = current;

            if (request.size() > MAX_HANDSHAKE_BYTES) {
                throw new IOException("WebSocket handshake was too large");
            }
        }

        return request.toString(StandardCharsets.US_ASCII.name());
    }

    private Map<String, String> parseHeaders(String[] lines) {
        Map<String, String> headers = new TreeMap<>();
        for (int index = 1; index < lines.length; index++) {
            String line = lines[index];
            int separator = line.indexOf(':');
            if (separator <= 0) {
                continue;
            }

            String name = line.substring(0, separator).trim().toLowerCase(Locale.US);
            String value = line.substring(separator + 1).trim();
            headers.put(name, value);
        }
        return headers;
    }

    private String acceptKey(String webSocketKey) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-1");
            byte[] hash = digest.digest(
                    (webSocketKey + WEBSOCKET_GUID).getBytes(StandardCharsets.US_ASCII)
            );
            return Base64.getEncoder().encodeToString(hash);
        } catch (NoSuchAlgorithmException exception) {
            throw new IOException("SHA-1 unavailable", exception);
        }
    }

    private void remove(WebSocketClient client) {
        if (clients.remove(client)) {
            Log.i(DroidLinkLog.TAG, "WebSocket client disconnected");
            notifyClientCountChanged();
        }
    }

    private void notifyClientCountChanged() {
        onClientCountChangedListener.onClientCountChanged(clients.size());
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException ignored) {
        }
    }

    final class WebSocketClient {
        private final Socket socket;
        private final InputStream input;
        private final OutputStream output;
        private final Object writeLock = new Object();
        private volatile boolean open = true;

        private WebSocketClient(Socket socket, InputStream input, OutputStream output) {
            this.socket = socket;
            this.input = input;
            this.output = output;
        }

        void sendText(String text) {
            sendFrame(OPCODE_TEXT, text.getBytes(StandardCharsets.UTF_8));
        }

        void close() {
            if (!open) {
                return;
            }

            sendFrame(OPCODE_CLOSE, new byte[0]);
            closeSocket();
        }

        private void readLoop() {
            try {
                while (open) {
                    Frame frame = readFrame();
                    if (frame == null) {
                        break;
                    }

                    if (frame.opcode == OPCODE_CLOSE) {
                        sendFrame(OPCODE_CLOSE, new byte[0]);
                        break;
                    } else if (frame.opcode == OPCODE_PING) {
                        sendFrame(OPCODE_PONG, frame.payload);
                    }
                }
            } catch (IOException exception) {
                if (open) {
                    Log.w(DroidLinkLog.TAG, "WebSocket client disconnected", exception);
                }
            } finally {
                closeSocket();
                remove(this);
            }
        }

        private Frame readFrame() throws IOException {
            int firstByte = input.read();
            if (firstByte == -1) {
                return null;
            }

            int secondByte = readRequiredByte();
            int opcode = firstByte & 0x0F;
            boolean masked = (secondByte & 0x80) != 0;
            long length = secondByte & 0x7F;

            if (length == 126) {
                length = readUnsignedShort();
            } else if (length == 127) {
                length = readUnsignedLong();
            }

            if (!masked) {
                throw new IOException("Client WebSocket frame was not masked");
            }

            if (length < 0 || length > MAX_IGNORED_PAYLOAD_BYTES) {
                throw new IOException("WebSocket frame is too large");
            }

            byte[] mask = readBytes(4);
            byte[] payload = readBytes((int) length);
            for (int index = 0; index < payload.length; index++) {
                payload[index] = (byte) (payload[index] ^ mask[index % 4]);
            }

            return new Frame(opcode, payload);
        }

        private int readRequiredByte() throws IOException {
            int value = input.read();
            if (value == -1) {
                throw new IOException("Unexpected end of WebSocket stream");
            }
            return value;
        }

        private int readUnsignedShort() throws IOException {
            return (readRequiredByte() << 8) | readRequiredByte();
        }

        private long readUnsignedLong() throws IOException {
            long value = 0;
            for (int index = 0; index < 8; index++) {
                value = (value << 8) | readRequiredByte();
            }
            return value;
        }

        private byte[] readBytes(int length) throws IOException {
            byte[] bytes = new byte[length];
            int offset = 0;
            while (offset < length) {
                int read = input.read(bytes, offset, length - offset);
                if (read == -1) {
                    throw new IOException("Unexpected end of WebSocket payload");
                }
                offset += read;
            }
            return bytes;
        }

        private void sendFrame(int opcode, byte[] payload) {
            if (!open) {
                return;
            }

            try {
                synchronized (writeLock) {
                    output.write(0x80 | opcode);
                    writeLength(payload.length);
                    output.write(payload);
                    output.flush();
                }
            } catch (IOException exception) {
                Log.w(DroidLinkLog.TAG, "Failed to write WebSocket frame", exception);
                closeSocket();
                remove(this);
            }
        }

        private void writeLength(int length) throws IOException {
            if (length <= 125) {
                output.write(length);
                return;
            }

            if (length <= 65535) {
                output.write(126);
                output.write((length >>> 8) & 0xFF);
                output.write(length & 0xFF);
                return;
            }

            output.write(127);
            long longLength = length & 0xFFFFFFFFL;
            for (int shift = 56; shift >= 0; shift -= 8) {
                output.write((int) ((longLength >>> shift) & 0xFF));
            }
        }

        private void closeSocket() {
            open = false;
            closeQuietly(socket);
        }
    }

    private static final class Frame {
        private final int opcode;
        private final byte[] payload;

        private Frame(int opcode, byte[] payload) {
            this.opcode = opcode;
            this.payload = payload;
        }
    }

    private static final class NamedThreadFactory implements ThreadFactory {
        private final String prefix;
        private final AtomicInteger counter = new AtomicInteger(1);

        private NamedThreadFactory(String prefix) {
            this.prefix = prefix;
        }

        @Override
        public Thread newThread(Runnable runnable) {
            return new Thread(runnable, prefix + "-" + counter.getAndIncrement());
        }
    }
}
