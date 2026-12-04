package com.examworkspace.screenshare;

import static org.junit.jupiter.api.Assertions.*;

import java.io.DataInputStream;
import java.io.IOException;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import org.junit.jupiter.api.Test;

class ScreenShareServerTest {

    @Test
    void broadcastsExactFramesToMultipleClientsAndCleansUpDisconnected() throws Exception {
        ScreenShareServer server = new ScreenShareServer(0);
        server.start();
        try (Socket c1 = new Socket("127.0.0.1", server.getPort());
             Socket c2 = new Socket("127.0.0.1", server.getPort())) {

            c1.setSoTimeout(3000);
            c2.setSoTimeout(3000);
            waitForClientCount(server, 2);

            byte[] frame1 = "FRAME-ONE-PAYLOAD".getBytes(StandardCharsets.UTF_8);
            server.broadcast(frame1);

            DataInputStream in1 = new DataInputStream(c1.getInputStream());
            DataInputStream in2 = new DataInputStream(c2.getInputStream());

            assertArrayEquals(frame1, readFrame(in1));
            assertArrayEquals(frame1, readFrame(in2));

            // Disconnect c2 and verify broadcast continues cleanly to c1
            c2.close();
            byte[] frame2 = "FRAME-TWO-PAYLOAD".getBytes(StandardCharsets.UTF_8);
            server.broadcast(frame2);
            assertArrayEquals(frame2, readFrame(in1));

            // Trigger another frame so c2's closed socket is detected and removed
            for (int i = 0; i < 5 && server.clientCount() > 1; i++) {
                server.broadcast(frame2);
                readFrame(in1);
                Thread.sleep(30);
            }
            assertEquals(1, server.clientCount());
        } finally {
            server.stop();
        }
        assertEquals(0, server.clientCount());
    }

    @Test
    void broadcastNeverBlocksWhenOneClientIsSlowOrStalled() throws Exception {
        ScreenShareServer server = new ScreenShareServer(0);
        server.start();
        try (Socket stalledClient = new Socket("127.0.0.1", server.getPort());
             Socket fastClient = new Socket("127.0.0.1", server.getPort())) {

            fastClient.setSoTimeout(3000);
            waitForClientCount(server, 2);

            // Burst 20 frames of 16KB while stalledClient never reads
            byte[] payload = new byte[16 * 1024];
            for (int i = 0; i < payload.length; i++) {
                payload[i] = (byte) (i & 0xFF);
            }

            long startNs = System.nanoTime();
            for (int i = 0; i < 20; i++) {
                server.broadcast(payload);
            }
            long elapsedMs = (System.nanoTime() - startNs) / 1_000_000L;
            assertTrue(elapsedMs < 500, "broadcast() should be non-blocking, took " + elapsedMs + "ms");

            // Fast client still receives a valid intact frame immediately
            DataInputStream fastIn = new DataInputStream(fastClient.getInputStream());
            assertArrayEquals(payload, readFrame(fastIn));
        } finally {
            server.stop();
        }
    }

    private static byte[] readFrame(DataInputStream in) throws IOException {
        int len = in.readInt();
        byte[] data = new byte[len];
        in.readFully(data);
        return data;
    }

    private static void waitForClientCount(ScreenShareServer server, int expected) throws InterruptedException {
        long deadline = System.currentTimeMillis() + 3000;
        while (server.clientCount() < expected && System.currentTimeMillis() < deadline) {
            Thread.sleep(20);
        }
        assertEquals(expected, server.clientCount());
    }
}
