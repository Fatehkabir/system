package com.examworkspace.screenshare;

import java.io.DataOutputStream;
import java.io.IOException;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.logging.Logger;

/**
 * Lightweight TCP server embedded in the teacher's application.
 * Accepts connections from student clients and broadcasts JPEG frame bytes to all of them.
 *
 * <p>Frame protocol:
 * <pre>
 *   [4-byte int: frame length N][N bytes: JPEG data]
 * </pre>
 * Each client has a dedicated non-blocking latest-frame sender thread so a slow or
 * disconnected client drops stale frames and never stalls the broadcast for other clients.
 */
public final class ScreenShareServer {

    private static final Logger LOG = Logger.getLogger(ScreenShareServer.class.getName());
    static final int DEFAULT_PORT = 8766;

    private final int port;
    private volatile ServerSocket serverSocket;
    private volatile boolean running;

    private final CopyOnWriteArrayList<ClientSession> clients = new CopyOnWriteArrayList<>();
    private final AtomicInteger clientThreadSeq = new AtomicInteger(1);
    private final ExecutorService acceptPool = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "screenshare-accept");
        t.setDaemon(true);
        return t;
    });

    public ScreenShareServer() {
        this(DEFAULT_PORT);
    }

    public ScreenShareServer(int port) {
        this.port = port;
    }

    /**
     * Starts the server and begins accepting client connections.
     *
     * @throws IOException if the port cannot be bound
     */
    public void start() throws IOException {
        serverSocket = new ServerSocket(port);
        running = true;
        acceptPool.submit(this::acceptLoop);
        LOG.info("[ScreenShareServer] Listening on port " + getPort());
    }

    private void acceptLoop() {
        while (running) {
            try {
                Socket client = serverSocket.accept();
                if (!running) {
                    try { client.close(); } catch (IOException ignored) {}
                    break;
                }
                client.setTcpNoDelay(true);
                // Large send buffer to absorb bursts smoothly
                client.setSendBufferSize(512 * 1024);
                ClientSession session = new ClientSession(client, clientThreadSeq.getAndIncrement());
                clients.add(session);
                session.start();
                LOG.info("[ScreenShareServer] Client connected: " + client.getRemoteSocketAddress()
                        + "  (total=" + clients.size() + ")");
            } catch (IOException e) {
                if (running) {
                    LOG.warning("[ScreenShareServer] Accept error: " + e.getMessage());
                }
            }
        }
    }

    /**
     * Broadcasts a single JPEG frame to every connected client without blocking.
     * Each client receives the latest frame asynchronously; stale unsent frames for slow
     * clients are replaced automatically, and disconnected clients are removed cleanly.
     *
     * @param jpegBytes compressed JPEG frame data
     */
    public void broadcast(byte[] jpegBytes) {
        if (!running || jpegBytes == null || clients.isEmpty()) {
            return;
        }
        for (ClientSession session : clients) {
            session.enqueue(jpegBytes);
        }
    }

    /** Returns the number of currently connected student clients. */
    public int clientCount() {
        return clients.size();
    }

    /** Returns the TCP port this server is bound to. */
    public int getPort() {
        ServerSocket ss = serverSocket;
        return ss != null ? ss.getLocalPort() : port;
    }

    /** Stops the server and disconnects all clients. */
    public void stop() {
        running = false;
        try {
            if (serverSocket != null) {
                serverSocket.close();
            }
        } catch (IOException ignored) {
        }
        for (ClientSession session : clients) {
            session.close();
        }
        clients.clear();
        acceptPool.shutdownNow();
        LOG.info("[ScreenShareServer] Stopped.");
    }

    /**
     * Per-client asynchronous sender with a single-slot latest-frame buffer.
     * Ensures a slow student network connection never stalls broadcasts to other students.
     */
    private final class ClientSession {
        private final Socket socket;
        private final DataOutputStream out;
        private final Object lock = new Object();
        private final Thread senderThread;
        private byte[] pendingFrame;
        private volatile boolean closed;

        ClientSession(Socket socket, int id) throws IOException {
            this.socket = socket;
            this.out = new DataOutputStream(socket.getOutputStream());
            this.senderThread = new Thread(this::runSender, "screenshare-client-" + id);
            this.senderThread.setDaemon(true);
        }

        void start() {
            senderThread.start();
        }

        void enqueue(byte[] frame) {
            if (closed) {
                return;
            }
            synchronized (lock) {
                pendingFrame = frame;
                lock.notify();
            }
        }

        private void runSender() {
            try {
                while (running && !closed) {
                    byte[] frame;
                    synchronized (lock) {
                        while (running && !closed && pendingFrame == null) {
                            lock.wait();
                        }
                        if (!running || closed) {
                            break;
                        }
                        frame = pendingFrame;
                        pendingFrame = null;
                    }
                    out.writeInt(frame.length);
                    out.write(frame);
                    out.flush();
                }
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (IOException e) {
                // Client disconnected or write failed — drop silently
            } finally {
                close();
                clients.remove(this);
            }
        }

        void close() {
            if (closed) {
                return;
            }
            closed = true;
            synchronized (lock) {
                pendingFrame = null;
                lock.notifyAll();
            }
            try {
                socket.close();
            } catch (IOException ignored) {
            }
        }
    }
}
